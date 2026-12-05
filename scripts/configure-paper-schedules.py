"""Enable and verify the daily software engineering schedules on the installed server."""
import argparse
import datetime as dt
import getpass
import http.client
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import time


ROOT = Path('/opt/academic-platform')
TARGETS = {'crossref': ('scheduleIssn', '0098-5589'), 'openalex': ('scheduleQuery', 'software engineering')}
SETTINGS = ('minIntervalMs', 'schedulePageSize', 'scheduleMaxPages', 'scheduleLookbackDays')


class HttpError(Exception):
    def __init__(self, status, path):
        super().__init__(f'HTTP {status} /api/{path}')
        self.status = status


class ComposeError(RuntimeError):
    pass


class Api:
    token = None

    def call(self, path, body=None):
        connection = http.client.HTTPConnection('127.0.0.1', 18081, timeout=12)
        headers = {'Content-Type': 'application/json'}
        if self.token:
            headers['Authorization'] = 'Bearer ' + self.token
        try:
            connection.request('GET' if body is None else 'POST', '/api/' + path,
                               None if body is None else json.dumps(body).encode(), headers)
            response = connection.getresponse()
            if not 200 <= response.status < 300:
                raise HttpError(response.status, path)
            return json.loads(response.read())
        finally:
            connection.close()

    def login(self):
        password = compose('exec', '-T', 'api', 'printenv', 'ADMIN_PASSWORD').rstrip('\r\n')
        try:
            self.token = self.call('auth/login', {'username': 'admin', 'password': password})['token']
        except HttpError as e:
            if e.status != 401 or not sys.stdin.isatty():
                raise
            username = input('业务管理员用户名 [admin]：').strip() or 'admin'
            self.token = self.call('auth/login', {'username': username, 'password': getpass.getpass('业务管理员密码：')})['token']

    def sources(self):
        return {row['id']: row for row in self.call('admin/crawl/sources')}


def compose(*args):
    cmd = ['docker', 'compose', '--env-file', 'secrets.env', '--env-file', 'release.env', '-f', 'compose.yml', *args]
    result = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True,
                            env={k: v for k, v in os.environ.items() if k not in
                                 ('OPENALEX_API_KEY', 'ADMIN_PASSWORD', 'DB_PASSWORD', 'API_IMAGE', 'RELEASE_SHA')})
    if result.returncode:
        raise ComposeError('Docker Compose 执行失败，请在项目目录检查 API 容器状态。')
    return result.stdout


def atomic_write(path, data, mode):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            os.fchmod(f.fileno(), mode)
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
            tmp.replace(path)
        finally:
            tmp.unlink(missing_ok=True)


KEY_ENTRY = rb'(?m)^[ \t]*(?:export[ \t]+)?OPENALEX_API_KEY[ \t]*=[^\r\n]*'


def needs_key(contents):
    entries = re.findall(KEY_ENTRY, contents)
    if len(entries) > 1:
        raise RuntimeError('secrets.env 有多条 OPENALEX_API_KEY，请先合并。')
    return not entries or entries[0].split(b'=', 1)[1].strip() in (b'', b"''", b'""')


def read_key():
    keyfile = Path('/root/openalex-agent-key.json')
    if keyfile.exists():
        info = keyfile.lstat()
        if info.st_uid != 0 or not stat.S_ISREG(info.st_mode):
            raise RuntimeError('/root/openalex-agent-key.json 须为 root 所有的常规文件。')
        key = json.loads(keyfile.read_bytes())['api_key']
    else:
        if not sys.stdin.isatty():
            raise RuntimeError('请在交互式 root 终端输入 OpenAlex key，或先上传 /root/openalex-agent-key.json。')
        key = getpass.getpass('OpenAlex API key（输入隐藏）：').strip()
    if not isinstance(key, str) or not re.fullmatch(r'[A-Za-z0-9._~+/=-]{1,2048}', key):
        raise RuntimeError('OpenAlex key 格式无效。')
    return key


def wire_key(api, key):
    secret, config = ROOT / 'secrets.env', ROOT / 'compose.yml'
    original, yaml = secret.read_bytes(), config.read_bytes()
    configured = original
    if needs_key(original):
        if key is None:
            raise RuntimeError('服务器配置已变化，请重运行以提供 OpenAlex key。')
        line = b'OPENALEX_API_KEY=' + key.encode('ascii')
        if re.search(KEY_ENTRY, original):
            configured = re.sub(KEY_ENTRY, line, original)
        else:
            configured = original + (b'' if original.endswith(b'\n') else b'\n') + line + b'\n'

    before, divider, tail = yaml.partition(b'\n  api:\n')
    section, after, remaining = tail.partition(b'\n  gateway:\n')
    anchor = b'      CRAWL_CONTACT_EMAIL: ${CRAWL_CONTACT_EMAIL:-}'
    wired = yaml
    if not re.search(rb'(?m)^      OPENALEX_API_KEY:', section):
        lines = section.split(b'\n')
        if not divider or not after or lines.count(anchor) != 1:
            raise RuntimeError('无法识别本机 API 服务配置，请在 compose.yml 的 api.environment 接入 OPENALEX_API_KEY。')
        lines.insert(lines.index(anchor) + 1, b'      OPENALEX_API_KEY: ${OPENALEX_API_KEY:-}')
        wired = before + divider + b'\n'.join(lines) + after + remaining
    service = ('up', '-d', '--no-deps', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '180', 'api')
    mode = stat.S_IMODE(config.stat().st_mode)
    restarted = False
    try:
        if configured != original:
            atomic_write(secret, configured, 0o600)
        if wired != yaml:
            atomic_write(config, wired, mode)
        compose('config', '--quiet')
        restarted = True
        compose(*service)
        if not api.sources()['openalex']['apiKeyConfigured']:
            raise RuntimeError('API 未读到 OpenAlex key。')
    except BaseException:
        if wired != yaml:
            atomic_write(config, yaml, mode)
        if configured != original:
            atomic_write(secret, original, 0o600)
        if restarted:
            compose(*service)
        raise


def matches(source, field, target):
    return (source['enabled'] and source['scheduleEnabled'] and source[field] == target
            and source['scheduleEveryMinutes'] == 1440 and source['nextScheduleAt'] > 0)


def configure(api):
    sources = api.sources()
    if not all(sources[k].get('supportsSchedule') for k in TARGETS):
        raise RuntimeError('线上版本尚未支持两种论文计划，请在新版部署完成后重运行。')
    for source_id, (field, target) in TARGETS.items():
        source = sources[source_id]
        if not matches(source, field, target):
            body = {k: source[k] for k in SETTINGS}
            body.update(version=source['configVersion'], enabled=True, scheduleEnabled=True,
                        scheduleEveryMinutes=1440, scheduleIssn='', scheduleQuery='')
            body[field] = target
            api.call(f'admin/crawl/sources/{source_id}/settings', body)
    saved = api.sources()
    for name, (field, target) in TARGETS.items():
        if not matches(saved[name], field, target):
            raise RuntimeError(f'{name} 定时计划回读不一致，请在管理网页核对。')
        when = dt.datetime.fromtimestamp(saved[name]['nextScheduleAt'] / 1000, dt.timezone(dt.timedelta(hours=8)))
        print(f'{name}  {target}  每 24 小时一次  下次检查 {when:%Y-%m-%d %H:%M:%S}（北京时间）')


def main():
    import fcntl
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--wait', type=int, default=0, metavar='SECONDS', help='等待新版 API 就绪的最长秒数')
    args = parser.parse_args()
    if os.geteuid() != 0:
        raise RuntimeError('请在服务器 root 终端运行。')
    api = Api()
    deadline = time.monotonic() + args.wait
    while True:
        try:
            if not api.token:
                api.login()
            openalex = api.sources()['openalex']
            if openalex.get('supportsSchedule'):
                break
        except HttpError as exc:
            if exc.status not in (502, 503, 504) or time.monotonic() >= deadline:
                raise
        except (OSError, http.client.HTTPException, ComposeError) as exc:
            if time.monotonic() >= deadline:
                raise RuntimeError('无法连接本机 API，请检查 API 容器。') from exc
        if time.monotonic() >= deadline:
            raise RuntimeError('线上版本尚未支持 OpenAlex 定时计划，请在新版部署完成后重运行。')
        time.sleep(5)
    key = None
    if not openalex['apiKeyConfigured'] and needs_key((ROOT / 'secrets.env').read_bytes()):
        key = read_key()
    with (ROOT / 'deploy.lock').open('a') as lock:
        while True:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except BlockingIOError:
                if time.monotonic() >= deadline:
                    raise RuntimeError('服务器正在部署，请在部署结束后重运行。') from None
                time.sleep(5)
        openalex = api.sources()['openalex']
        if not openalex['supportsSchedule']:
            raise RuntimeError('部署版本已变化，请确认新版 API 已上线。')
        if not openalex['apiKeyConfigured']:
            wire_key(api, key)
        configure(api)


if __name__ == '__main__':
    try:
        main()
    except (OSError, HttpError, RuntimeError, KeyError, ValueError) as exc:
        sys.exit(str(exc))
