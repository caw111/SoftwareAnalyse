"""Resume an administrator's historical paper collection, one publication month at a time."""
import argparse
import calendar
from collections import Counter
import datetime as dt
from decimal import Decimal, InvalidOperation
from email.utils import parsedate_to_datetime
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import runpy
import sys
import time


# Use the same authenticated loopback client as the installed schedule command.
setup = runpy.run_path(str(Path(__file__).with_name('configure-paper-schedules.py')))
Api, HttpError, ROOT = (setup[name] for name in ('Api', 'HttpError', 'ROOT'))
COUNTS = ('received', 'inserted', 'updated', 'unchanged', 'excluded', 'conflicts')
TASKS = 'admin/crawl/tasks'
OPENALEX_PAGES = 20
OPENALEX_AUTO_RESUMES = 2
GIB = 1024 ** 3


class LowSpace(RuntimeError):
    pass


def free_bytes():
    usage = setup['compose']('exec', '-T', 'db', 'df', '-Pk', '/var/lib/postgresql/data')
    return int(usage.splitlines()[-1].split()[-3]) * 1024


def require_space(min_gib):
    available = free_bytes()
    if available < min_gib * GIB:
        raise LowSpace(f'数据库卷剩余 {available / GIB:.2f} GiB，低于设置的 {min_gib} GiB。')
    return available


def capacity_baseline(scope, required, reserve):
    # The initial whole-run estimate includes the continuous free-space reserve.
    digest = hashlib.sha256(json.dumps(scope, ensure_ascii=False).encode()).hexdigest()
    marker = ROOT / f'backfill-capacity-{digest}.json'
    if marker.exists():
        approved = json.loads(marker.read_bytes())
        if approved['requiredGiB'] >= required and approved['reserveGiB'] >= reserve:
            return
    available = require_space(required)
    setup['atomic_write'](marker, json.dumps(dict(scope=scope, requiredGiB=required,
                              reserveGiB=reserve, initialAvailableBytes=available)).encode(), 0o600)


def openalex_quota():
    token = setup['compose']('exec', '-T', 'api', 'printenv', 'OPENALEX_API_KEY').strip()
    if not re.fullmatch(r'[A-Za-z0-9._~+/=-]{1,2048}', token):
        raise RuntimeError('服务器 OpenAlex 凭据不可用。')
    for attempt in range(4):
        delay = 2 ** attempt
        connection = http.client.HTTPSConnection('api.openalex.org', timeout=15)
        try:
            connection.request('GET', '/rate-limit', headers={'Authorization': 'Bearer ' + token})
            result = connection.getresponse()
            if result.status == 200:
                data = json.loads(result.read(65537))
                return data['rate_limit']
            if result.status not in (429, 502, 503, 504) or attempt == 3:
                raise RuntimeError(f'查询 OpenAlex 免费额度时得到 HTTP {result.status}，补采已暂停。')
            retry_after = result.getheader('Retry-After')
            if retry_after:
                if retry_after.isdigit():
                    delay = int(retry_after)
                else:
                    delay = parsedate_to_datetime(retry_after).timestamp() - time.time()
        except (OSError, http.client.HTTPException):
            if attempt == 3:
                raise RuntimeError('连续四次无法读取 OpenAlex 免费额度，补采已暂停。') from None
        finally:
            connection.close()
        if delay > 86400:
            raise RuntimeError('OpenAlex 要求超过一天后再查免费额度，补采已暂停。')
        time.sleep(max(1, delay))


def free_allowance(quota, schedule_pages):
    try:
        def amount(raw):
            value = Decimal(str(raw))
            if not value.is_finite() or value < 0:
                raise ValueError
            return value
        budget = amount(quota['daily_budget_usd'])
        remaining = amount(quota['daily_remaining_usd'])
        prepaid = amount(quota['prepaid_balance_usd'])
        prepaid_left = amount(quota.get('prepaid_remaining_usd', prepaid))
        search = amount(quota['endpoint_costs_usd']['search'])
        reset = int(amount(quota['resets_in_seconds']))
        if not 0 < budget <= 1 or remaining > budget or prepaid or prepaid_left:
            raise RuntimeError('OpenAlex 账户未满足纯免费条件（日预算至多 1 美元且预付余额为零）。')
        if not search or reset > 86400:
            raise ValueError
    except (KeyError, TypeError, ValueError, InvalidOperation):
        raise RuntimeError('无法验证 OpenAlex 免费额度、价格或重置时间。') from None
    # Three provider retries per native task, including the normal daily schedule.
    needed = search * (OPENALEX_PAGES + 3 + (schedule_pages + 3 if schedule_pages else 0))
    if needed > budget:
        raise RuntimeError('一个有界任务和每日计划的预算合计超过整个免费日额度。')
    return remaining, needed, reset


def check_allowance(row, wait, refresh=None):
    while True:
        schedule_pages = row['scheduleMaxPages'] if row['scheduleEnabled'] else 0
        remaining, needed, reset = free_allowance(openalex_quota(), schedule_pages)
        if not wait or remaining < needed:
            print(f'OpenAlex 日免费余额 {remaining} 美元，本轮含定时计划及重试保留 {needed} 美元，'
                  f'{reset} 秒后重置。', flush=True)
        if not wait or remaining >= needed:
            return
        time.sleep(max(5, reset + 2))
        if refresh:
            row = refresh()


def months(first, last, newest_first=False):
    windows = []
    while first <= last:
        end = min(last, first.replace(day=calendar.monthrange(first.year, first.month)[1]))
        windows.append((first.isoformat(), end.isoformat()))
        first = end + dt.timedelta(days=1)
    if newest_first:
        windows.reverse()
    return windows


def read(api, path):
    for attempt in range(4):
        try:
            return api.call(path)
        except HttpError as error:
            if error.status == 401 and attempt == 0:
                api.login()
                continue
            if attempt == 3 or error.status not in (502, 503, 504):
                raise
        except (OSError, http.client.HTTPException):
            if attempt == 3:
                raise
        time.sleep(2 ** attempt)


def key(task):
    return (task['sourceId'], task['fromDate'], task['untilDate'], task.get('issn') or '',
            task.get('queryText') or '', task['pageSize'], task['maxPages'], task['maxRecords'],
            task.get('parentTaskId') or '')


def history(api, source):
    index = {}
    page = 0
    while True:
        data = read(api, f'{TASKS}?page={page}&size=100')
        for task in data['items']:
            if task['sourceId'] == source and task['mode'] == 'BACKFILL':
                index.setdefault(key(task), task['id'])
        page += 1
        if page * 100 >= data['total']:
            return index


def active_source(api, source):
    rows = read(api, 'admin/crawl/sources')
    row = next(item for item in rows if item['id'] == source)
    if not row.get('supportsBackfill'):
        raise RuntimeError('后端尚未支持按出版日期历史补采，请确认已部署新版。')
    if not row['enabled'] or not row['available']:
        raise RuntimeError(f'{source} 已停用，请检查管理员来源设置。')
    if source == 'openalex' and not row['apiKeyConfigured']:
        raise RuntimeError('服务器尚未配置 OpenAlex API key。')
    return row


def yield_to_schedule(api, source):
    while True:
        row = active_source(api, source)
        if not row['scheduleEnabled'] or row['nextScheduleAt'] > int(time.time() * 1000) + 65_000:
            return row
        time.sleep(15)


def stop_at_checkpoint(api, path, task):
    while task['state'] in ('PENDING', 'RUNNING', 'RETRYING') and not task['stopRequested']:
        try:
            api.call(path + '/actions', {'version': task['version'], 'action': 'STOP'})
            return
        except HttpError as error:
            if error.status != 409:
                raise
            task = read(api, path)


def wait_task(api, task, source, prepare, monitor):
    path = f"{TASKS}/{task['id']}"
    if task['state'] == 'PENDING' and not task['runnable'] and not task['stopRequested']:
        yield_to_schedule(api, source)
        prepare()
        api.call(path + '/actions', {'version': task['version'], 'action': 'START'})
    next_check = 0
    while task['state'] in ('PENDING', 'RUNNING', 'RETRYING'):
        if monitor and time.monotonic() >= next_check:
            try:
                monitor()
            except LowSpace:
                stop_at_checkpoint(api, path, read(api, path))
                raise
            next_check = time.monotonic() + 60
        time.sleep(5)
        task = read(api, path)
    return task


def report(task):
    counts = {field: int(task[field]) for field in COUNTS}
    print(f"{task['fromDate']} 至 {task['untilDate']}  {task['id']}  "
          f"{task['state']} {task.get('completionReason') or task.get('errorCode') or ''}  "
          + ' '.join(f'{field}={value}' for field, value in counts.items()), flush=True)
    return counts


def transient(code):
    return code in ('RATE_LIMITED', 'NETWORK_ERROR', 'LEASE_EXPIRED', 'HTTP_408', 'RETRY_EXHAUSTED',
                    'CURSOR_EXPIRED', 'BACKFILL_COUNT_MISMATCH', 'SOURCE_QUERY_TIMED_OUT',
                    'SOURCE_WAIT', 'INTERRUPTED') or code.startswith('HTTP_5')


def scan(api, index, source, target, first, last, page_size, prepare, resume_failed=False, monitor=None):
    parent = ''
    totals = Counter()
    exhausted = 0
    pages = OPENALEX_PAGES if source == 'openalex' else 100
    while True:
        body = dict(sourceId=source, fromDate=first, untilDate=last, mode='BACKFILL',
                    pageSize=page_size, maxPages=pages, maxRecords=page_size * pages)
        field = 'issn' if source == 'crossref' else 'query'
        body[field] = target
        if parent:
            body['parentTaskId'] = parent
        identity = key(dict(body, queryText=body.get('query')))
        task_id = index.get(identity)
        if task_id:
            task = read(api, f'{TASKS}/{task_id}')
        else:
            task = api.call(TASKS, body)
            index[identity] = task['id']
            print(f"{source} {first} 至 {last}  已创建 {task['id']}", flush=True)
        task = wait_task(api, task, source, prepare, monitor)
        error = task.get('errorCode') or ''
        if (task['state'] == 'FAILED' and transient(error) and task['retryCount'] < 3
                and error not in ('RETRY_EXHAUSTED', 'CURSOR_EXPIRED', 'BACKFILL_COUNT_MISMATCH',
                                  'SOURCE_QUERY_TIMED_OUT')):
            yield_to_schedule(api, source)
            prepare()
            api.call(f"{TASKS}/{task['id']}/actions", {'action': 'RETRY', 'version': task['version']})
            task = wait_task(api, read(api, f"{TASKS}/{task['id']}"), source, prepare, monitor)
        totals.update(report(task))
        if task['state'] == 'SUCCESS' and task['completionReason'] == 'SOURCE_EXHAUSTED':
            return totals
        error = task.get('errorCode') or task.get('completionReason')
        if error == 'LIMIT_REACHED' and task['received'] > 0:
            exhausted = 0
            parent = task['id']
        elif error == 'RESPONSE_TOO_LARGE':
            if page_size == 1:
                raise RuntimeError(f'{source} {first} 至 {last} 仍有单条记录超过来源响应上限，'
                                   f'该窗口未完成，请检查任务 {task["id"]}。')
            page_size = max(1, page_size // 2)
            parent = task['id']
            print(f'单页响应过大，缩至每页 {page_size} 条，从已提交断点继续。', flush=True)
        elif (task['state'] == 'FAILED' and transient(error or '')) or task['state'] == 'STOPPED':
            child = (*identity[:-1], task['id'])
            if source == 'openalex' and error == 'RETRY_EXHAUSTED':
                exhausted += 1
                if child not in index and exhausted <= OPENALEX_AUTO_RESUMES:
                    print(f'OpenAlex 请求重试耗尽，60 秒后从已提交页接续（{exhausted}/{OPENALEX_AUTO_RESUMES}）。',
                          flush=True)
                    time.sleep(60)
                    parent = task['id']
                    continue
            if (source == 'openalex' and error in ('CURSOR_EXPIRED', 'BACKFILL_COUNT_MISMATCH',
                                                   'SOURCE_QUERY_TIMED_OUT')
                    and child not in index and first < last):
                start, end = dt.date.fromisoformat(first), dt.date.fromisoformat(last)
                middle = start + (end - start) // 2
                print(f'OpenAlex {first} 至 {last} 遇到 {error}，拆为两个连续出版日期区间重新核对。', flush=True)
                for lower, upper in ((first, middle.isoformat()), ((middle + dt.timedelta(days=1)).isoformat(), last)):
                    totals.update(scan(api, index, source, target, lower, upper, page_size,
                                       prepare, resume_failed, monitor))
                return totals
            if child not in index and not resume_failed:
                raise RuntimeError(f"{source} {first} 至 {last} 暂停。排查任务 {task['id']} 的 {error} 后，"
                                   '使用相同命令附加 --resume-failed 可接续一次。')
            if child not in index:
                resume_failed = False
            parent = task['id']
        else:
            raise RuntimeError(f"{source} {first} 至 {last} 尚未完成。任务 {task['id']}：{error or task['state']}。"
                               '请在来源采集中检查任务记录，已提交的页面保留。')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', choices=('crossref', 'openalex'), default='crossref')
    parser.add_argument('--from-date', type=dt.date.fromisoformat, default=dt.date(2024, 1, 1))
    parser.add_argument('--until-date', type=dt.date.fromisoformat, required=True)
    parser.add_argument('--newest-first', action='store_true', help='优先扫描最新出版月份')
    parser.add_argument('--issn', default='0098-5589')
    parser.add_argument('--query', default='software engineering')
    parser.add_argument('--resume-failed', action='store_true', help='从已排查的临时故障每窗口额外接续一次')
    parser.add_argument('--preflight-only', action='store_true', help='仅读取生产空间、来源状态及 OpenAlex 免费额度')
    parser.add_argument('--required-free-gib', type=int, metavar='GIB',
                        help='首次开工需有的空间（按全量估算并包含保留空间），同范围记录初次核验')
    parser.add_argument('--min-free-gib', type=int, metavar='GIB', help='数据库卷低于该可用空间时暂停新任务')
    args = parser.parse_args()
    if not hasattr(os, 'geteuid') or os.geteuid() != 0:
        parser.error('请在生产服务器 root 终端运行。')
    import fcntl
    if not args.from_date <= args.until_date <= dt.datetime.now(dt.timezone.utc).date():
        parser.error('请选择开始日期至 UTC 今日之间的出版日期。')
    if args.min_free_gib is not None and args.min_free_gib < 1:
        parser.error('--min-free-gib 应至少为 1。')
    if args.required_free_gib is not None and args.required_free_gib < (args.min_free_gib or 1):
        parser.error('--required-free-gib 应包含保留空间。')
    if (args.source == 'openalex' and not args.preflight_only
            and (not args.min_free_gib or not args.required_free_gib
                 or args.required_free_gib <= args.min_free_gib)):
        parser.error('OpenAlex 请先用 --preflight-only 核对数据库卷。启动时指定 --min-free-gib '
                     '及大于该值的 --required-free-gib（预计数据增长空间加保留空间）。')

    api = Api()
    api.login()
    target = args.issn.strip().upper() if args.source == 'crossref' else args.query.strip()
    order = '由近到远' if args.newest_first else '由远到近'
    print(f'{args.source}  {target}  出版日期 {args.from_date} 至 {args.until_date}  {order}', flush=True)
    if args.preflight_only:
        size = int(setup['compose']('exec', '-T', 'db', 'psql', '-XAt', '-U', 'academic', '-d', 'academic',
                                   '-c', 'SELECT pg_database_size(current_database())'))
        print(f'数据库实际大小 {size / GIB:.3f} GiB，PostgreSQL 数据卷可用 {free_bytes() / GIB:.2f} GiB。', flush=True)
        row = active_source(api, args.source)
        print(f'{args.source} 支持历史补采，日常计划{"已启用" if row["scheduleEnabled"] else "未启用"}。', flush=True)
        if args.source == 'openalex':
            check_allowance(row, wait=False)
        return

    def preflight():
        if args.min_free_gib is not None:
            require_space(args.min_free_gib)
        if args.source == 'openalex':
            check_allowance(active_source(api, args.source), wait=True,
                            refresh=lambda: yield_to_schedule(api, args.source))
            require_space(args.min_free_gib)

    with (ROOT / f'backfill-{args.source}.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError(f'{args.source} 的历史补采已在运行。') from None
        active_source(api, args.source)
        if args.required_free_gib:
            scope = [args.source, target, args.from_date.isoformat(), args.until_date.isoformat()]
            capacity_baseline(scope, args.required_free_gib, args.min_free_gib or 0)
        index = history(api, args.source)
        total = Counter()
        count = 0
        for first, last in months(args.from_date, args.until_date, args.newest_first):
            total.update(scan(api, index, args.source, target, first, last,
                              20 if args.source == 'crossref' else 100,
                              preflight, args.resume_failed,
                              (lambda: require_space(args.min_free_gib)) if args.min_free_gib else None))
            count += 1
            print(f'{args.source} {first} 至 {last} 已完成核对。', flush=True)
        print(f'{count} 个窗口均已遍历至来源末页。累计处理次数（含重扫）：'
              + ' '.join(f'{field}={total[field]}' for field in COUNTS), flush=True)


if __name__ == '__main__':
    try:
        main()
    except (OSError, http.client.HTTPException, HttpError, RuntimeError, ValueError) as exc:
        sys.exit(str(exc))
