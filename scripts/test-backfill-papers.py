"""Exercise window coverage and resumption without external services."""
import datetime as dt
from decimal import Decimal
from pathlib import Path
import runpy
import shlex
import sqlite3
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch


driver = runpy.run_path(str(Path(__file__).with_name('backfill-papers.py')))


class FakeApi:
    def __init__(self, outcomes):
        self.outcomes, self.tasks, self.starts = list(outcomes), {}, []

    def call(self, path, body=None):
        if path == 'admin/crawl/sources':
            return [dict(id=source, enabled=True, available=True, supportsBackfill=True,
                         apiKeyConfigured=True, scheduleEnabled=False) for source in ('crossref', 'openalex')]
        if 'tasks?' in path:
            return dict(items=list(reversed(self.tasks.values())), total=len(self.tasks))
        if path == 'admin/crawl/tasks':
            task = {**body, 'id': str(len(self.tasks) + 1), 'version': 0, 'state': 'PENDING',
                    'runnable': False, 'stopRequested': False, 'retryCount': 3,
                    'queryText': body.get('query'), 'completionReason': None, 'errorCode': None}
            task.update(dict.fromkeys(driver['COUNTS'], 0))
            self.tasks[task['id']] = task
            return task.copy()
        if path.endswith('/actions'):
            task = self.tasks[path.split('/')[-2]]
            assert body['action'] == 'START' and task['version'] == body['version']
            self.starts.append(task['id'])
            code, received = self.outcomes.pop(0)
            ok = code == 'SOURCE_EXHAUSTED'
            task.update(state='SUCCESS' if ok else 'FAILED', errorCode=None if ok else code,
                        completionReason=code if ok else None, received=received, inserted=received)
            return task.copy()
        return self.tasks[path.split('/')[-1].split('?')[0]].copy()


class HistoricalCollectionTest(unittest.TestCase):
    def test_installed_service_removes_count_target_and_keeps_guards(self):
        unit = Path(__file__).resolve().parents[1] / 'deploy/server/academic-backfill-openalex-million.service'
        settings = dict(line.split('=', 1) for line in unit.read_text(encoding='utf-8').splitlines() if '=' in line)
        command = shlex.split(settings['ExecStart'])
        self.assertFalse(any(word.startswith('--target-real-papers') for word in command))
        self.assertIn('--guard-backups', command)
        self.assertIn('--prioritize-ai-software', command)
        self.assertEqual(command[command.index('--field-id') + 1], '17')
        reserve = int(command[command.index('--min-free-gib') + 1])
        self.assertGreaterEqual(reserve, 30)
        self.assertGreater(int(command[command.index('--required-free-gib') + 1]), reserve)
        self.assertEqual(settings['RestartPreventExitStatus'], '75')

    def test_backup_guard_tracks_growth_and_fails_closed(self):
        check = driver['check_storage']
        # Use one byte per GiB for the fixture.
        with TemporaryDirectory() as directory, patch.dict(check.__globals__, ROOT=Path(directory),
                GIB=1, free_bytes=Mock(return_value=60)), patch('shutil.disk_usage') as usage:
            backups = Path(directory) / 'backups'
            backups.mkdir()
            (backups / 'unmanaged.dump').write_bytes(b'x')
            with self.assertRaises(driver['LowSpace']):
                check(30, True)
            valid = backups / 'daily-20261216T190004Z.dump'
            valid.write_bytes(b'x')
            usage.return_value.free = 35
            check(30, True)
            valid.write_bytes(b'x' * 12)
            with self.assertRaisesRegex(driver['LowSpace'], '38.00'):
                check(30, True)
            usage.return_value.free = 38
            check(30, True)
            usage.side_effect = OSError('volume unavailable')
            with self.assertRaises(driver['LowSpace']):
                check(30, True)

    def test_low_database_space_or_measurement_error_blocks_start(self):
        check = driver['check_storage']
        for free in [Mock(return_value=30*driver['GIB']-1), Mock(side_effect=RuntimeError('df failed'))]:
            with patch.dict(check.__globals__, free_bytes=free), self.assertRaises(driver['LowSpace']):
                check(30, True)

    def test_inclusive_months_and_leap_day(self):
        days = list(driver['months'](dt.date(2024, 2, 2), dt.date(2024, 3, 1)))
        self.assertEqual(days, [('2024-02-02', '2024-02-29'), ('2024-03-01', '2024-03-01')])

    def test_newest_first_covers_the_same_windows_and_reuses_their_tasks(self):
        start, end = dt.date(2024, 1, 1), dt.date(2026, 12, 5)
        old = driver['months'](start, end)
        newest = driver['months'](start, end, newest_first=True)
        self.assertEqual(len(newest), 36)
        self.assertEqual(newest[0], ('2026-12-01', '2026-12-05'))
        self.assertEqual(newest[12], ('2025-12-01', '2025-12-31'))
        self.assertEqual(newest, old[::-1])
        api = FakeApi([('SOURCE_EXHAUSTED', 1)] * len(newest))
        with patch('time.sleep'), patch('builtins.print'):
            for order in (old, newest):
                index = driver['history'](api, 'openalex')
                for first, last in order:
                    self.assertEqual(driver['scan'](api, index, 'openalex', 'software engineering',
                                                   first, last, 100, lambda: None)['received'], 1)
        self.assertEqual(len(api.starts), 36)

    def scan(self, api, retry=False, source='crossref', last='2024-01-31'):
        target = '0098-5589' if source == 'crossref' else 'software engineering'
        with patch('time.sleep'), patch('builtins.print'):
            return driver['scan'](api, driver['history'](api, source), source, target,
                                  '2024-01-01', last, 20, lambda: None, retry)

    def test_resume_saturated_parent_without_duplicate_tasks(self):
        api = FakeApi([('LIMIT_REACHED', 2000), ('SOURCE_EXHAUSTED', 1)])
        self.assertEqual(self.scan(api)['received'], 2001)
        self.assertEqual(self.scan(api)['received'], 2001)
        self.assertEqual(api.starts, ['1', '2'])
        self.assertEqual(api.tasks['2']['parentTaskId'], '1')
        self.assertTrue(all(t['mode'] == 'BACKFILL' for t in api.tasks.values()))

    def test_oversized_response_reduces_page_size_and_never_replays_success(self):
        api = FakeApi([('RESPONSE_TOO_LARGE', 0), ('SOURCE_EXHAUSTED', 0)])
        self.scan(api)
        self.scan(api)
        self.assertEqual([t['pageSize'] for t in api.tasks.values()], [20, 10])

    def test_incomplete_window_requires_explicit_recovery(self):
        api = FakeApi([('RETRY_EXHAUSTED', 2), ('SOURCE_EXHAUSTED', 1)])
        with self.assertRaisesRegex(RuntimeError, 'resume-failed'):
            self.scan(api)
        self.assertEqual(self.scan(api, retry=True)['received'], 3)
        self.assertEqual(self.scan(api)['received'], 3)
        self.assertEqual(api.starts, ['1', '2'])

    def test_source_count_mismatch_requires_deliberate_reconciliation(self):
        api = FakeApi([('BACKFILL_COUNT_MISMATCH', 5), ('SOURCE_EXHAUSTED', 5)])
        with self.assertRaisesRegex(RuntimeError, 'resume-failed'):
            self.scan(api)
        self.assertEqual(self.scan(api, retry=True)['received'], 10)
        self.assertEqual(api.tasks['2']['parentTaskId'], '1')

    def test_openalex_splits_failed_month_into_disjoint_ranges_and_remembers_completion(self):
        results = [('BACKFILL_COUNT_MISMATCH', 4), ('SOURCE_QUERY_TIMED_OUT', 0),
                   ('SOURCE_EXHAUSTED', 2), ('SOURCE_EXHAUSTED', 3), ('SOURCE_EXHAUSTED', 4)]
        api = FakeApi(results)
        for _ in range(2):
            self.assertEqual(self.scan(api, source='openalex')['received'], 13)
        self.assertEqual([(task['fromDate'], task['untilDate']) for task in api.tasks.values()],
                         [('2024-01-01', '2024-01-31'), ('2024-01-01', '2024-01-16'),
                          ('2024-01-01', '2024-01-08'), ('2024-01-09', '2024-01-16'),
                          ('2024-01-17', '2024-01-31')])
        self.assertEqual(api.starts, ['1', '2', '3', '4', '5'])

    def test_openalex_prefers_existing_recovery_chain(self):
        api = FakeApi([('BACKFILL_COUNT_MISMATCH', 4), ('SOURCE_EXHAUSTED', 5)])
        # Simulate a month already resumed on the server before automatic splitting shipped.
        with patch.dict(driver['scan'].__globals__, OPENALEX_PAGES=1):
            body = dict(sourceId='openalex', mode='BACKFILL', fromDate='2024-01-01',
                        untilDate='2024-01-31', query='software engineering', pageSize=20,
                        maxPages=1, maxRecords=20)
            for extra in ({}, {'parentTaskId': '1'}):
                task = api.call('admin/crawl/tasks', {**body, **extra})
                api.call('admin/crawl/tasks/' + task['id'] + '/actions', {'action': 'START', 'version': 0})
            self.assertEqual(self.scan(api, source='openalex')['received'], 9)
        self.assertEqual(api.starts, ['1', '2'])

    def test_openalex_resumes_exhausted_requests_with_a_persisted_limit(self):
        api = FakeApi([('RETRY_EXHAUSTED', 0)] * 3 + [('SOURCE_EXHAUSTED', 1)])
        for _ in range(2):
            with self.assertRaisesRegex(RuntimeError, 'resume-failed'):
                self.scan(api, source='openalex')
        self.assertEqual(api.starts, ['1', '2', '3'])
        self.assertEqual(api.tasks['3']['parentTaskId'], '2')
        self.assertEqual(self.scan(api, True, 'openalex')['received'], 1)

    def test_openalex_single_day_mismatch_remains_incomplete(self):
        api = FakeApi([('BACKFILL_COUNT_MISMATCH', 2)])
        with self.assertRaisesRegex(RuntimeError, 'BACKFILL_COUNT_MISMATCH'):
            self.scan(api, source='openalex', last='2024-01-01')
        self.assertEqual(api.starts, ['1'])

    def test_quota_is_free_only_and_reserves_both_jobs(self):
        quota = dict(daily_budget_usd=1, daily_remaining_usd=0.048, prepaid_balance_usd=0,
                     prepaid_remaining_usd=0, endpoint_costs_usd={'search': 0.001}, resets_in_seconds=90)
        self.assertEqual(driver['free_allowance'](quota, 22), (Decimal('0.048'), Decimal('0.048'), 90))
        for change in [{'prepaid_balance_usd': 1}, {'prepaid_remaining_usd': 1}, {'daily_budget_usd': 20},
                       {'daily_remaining_usd': 'NaN'}, {'endpoint_costs_usd': {}}, {'resets_in_seconds': -1}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                driver['free_allowance']({**quota, **change}, 22)

    def test_field_list_budget_prices_scheduled_search_separately(self):
        quota = dict(daily_budget_usd=1, daily_remaining_usd=0.01, prepaid_balance_usd=0,
                     endpoint_costs_usd={'list': 0.0001, 'search': 0.001}, resets_in_seconds=90)
        self.assertEqual(driver['free_allowance'](quota, 2, 'list'),
                         (Decimal('0.01'), Decimal('0.0073'), 90))
        with self.assertRaises(RuntimeError):
            driver['free_allowance']({**quota, 'endpoint_costs_usd': {'search': 0.001}}, 2, 'list')

    def test_field_backfill_stops_after_counted_batch_and_preserves_cursor_on_resume(self):
        api = FakeApi([('LIMIT_REACHED', 2000), ('SOURCE_EXHAUSTED', 2)])
        scan = driver['scan']
        def run(check):
            return scan(api, driver['history'](api, 'openalex'), 'openalex', 17,
                        '2024-01-01', '2024-01-31', 100, lambda: None, after_batch=check)
        with patch('time.sleep'), patch('builtins.print'):
            with self.assertRaises(driver['TargetReached']):
                run(Mock(side_effect=driver['TargetReached']()))
            self.assertEqual(api.starts, ['1'])
            self.assertEqual(api.tasks['1']['openAlexFieldId'], 17)
            self.assertNotIn('query', api.tasks['1'])
            checked = Mock()
            self.assertEqual(run(checked)['received'], 2002)
            checked.assert_called_once_with()
        self.assertEqual(api.tasks['2']['parentTaskId'], '1')

    def test_target_counts_only_live_canonical_real_papers(self):
        count = driver['check_real_papers']
        with sqlite3.connect(':memory:') as db:
            db.executescript("""
                CREATE TABLE work (id TEXT, type TEXT, simulated BOOLEAN, lifecycle_state TEXT);
                INSERT INTO work VALUES ('a','PAPER',FALSE,'PUBLISHED'), ('b','PAPER',FALSE,'PUBLISHED'),
                    ('c','PAPER',FALSE,'DELETED'), ('d','PAPER',TRUE,'PUBLISHED'), ('e','PATENT',FALSE,'PUBLISHED');
                CREATE TABLE work_redirect_current (source_id TEXT);
                INSERT INTO work_redirect_current VALUES ('b');
            """)
            def execute(*args):
                return str(db.execute(args[-1]).fetchone()[0])
            with patch.dict(count.__globals__, setup={'compose': execute}), patch('builtins.print'):
                count(2)
                with self.assertRaises(driver['TargetReached']):
                    count(1)

    def test_priority_walks_disjoint_partitions_per_month_and_recovers_each_chain(self):
        api = FakeApi([('LIMIT_REACHED', 2000), ('SOURCE_EXHAUSTED', 100),
                       ('SOURCE_EXHAUSTED', 2), ('SOURCE_EXHAUSTED', 2), ('SOURCE_EXHAUSTED', 2)])
        with patch('time.sleep'), patch('builtins.print'):
            for _ in range(2):
                index = driver['history'](api, 'openalex')
                for first, last, partition in driver['segments'](
                        dt.date(2025, 1, 1), dt.date(2025, 2, 28), True, True):
                    driver['scan'](api, index, 'openalex', 17, first, last, 100, lambda: None, partition=partition)
        tasks = list(api.tasks.values())
        self.assertEqual([(t['fromDate'], t['openAlexPartition']) for t in tasks],
                         [('2025-02-01', 'AI_SOFTWARE'), ('2025-02-01', 'AI_SOFTWARE'),
                          ('2025-02-01', 'OTHER_CS'), ('2025-01-01', 'AI_SOFTWARE'),
                          ('2025-01-01', 'OTHER_CS')])
        self.assertEqual(tasks[1]['parentTaskId'], tasks[0]['id'])
        self.assertNotIn('parentTaskId', tasks[2])

    def test_quota_shortfall_waits_for_reset_without_searching(self):
        check = driver['check_allowance']
        quota = dict(daily_budget_usd=1, prepaid_balance_usd=0, endpoint_costs_usd={'search': 0.001},
                     resets_in_seconds=90)
        lookup = Mock(side_effect=[{**quota, 'daily_remaining_usd': 0.001}, {**quota, 'daily_remaining_usd': 1}])
        with patch.dict(check.__globals__, openalex_quota=lookup), patch('time.sleep') as sleep, patch('builtins.print'):
            check(dict(scheduleEnabled=True, scheduleMaxPages=5), wait=True)
        sleep.assert_called_once_with(92)

    def test_existing_draft_is_guarded_before_start(self):
        api = FakeApi([('SOURCE_EXHAUSTED', 1)])
        task = api.call('admin/crawl/tasks', dict(sourceId='crossref', fromDate='2024-01-01', untilDate='2024-01-31',
                        mode='BACKFILL', pageSize=20, maxPages=100, maxRecords=2000, issn='0098-5589'))
        def refused():
            raise RuntimeError('quota')
        with self.assertRaisesRegex(RuntimeError, 'quota'):
            driver['wait_task'](api, task, 'crossref', refused, None)
        self.assertFalse(api.starts)

    def test_capacity_and_quota_checked_after_yielding_to_daily_schedule(self):
        task = dict(id='1', state='PENDING', runnable=False, stopRequested=False, version=3)
        api = Mock()
        api.call.side_effect = [None, {**task, 'state': 'SUCCESS'}]
        order = []
        wait = driver['wait_task']
        with patch.dict(wait.__globals__, yield_to_schedule=lambda api, source: order.append('daily')), patch('time.sleep'):
            wait(api, task, 'openalex', lambda: order.append('preflight'), None)
        self.assertEqual(order, ['daily', 'preflight'])
        self.assertEqual(api.call.call_args_list[0].args[1], {'version': 3, 'action': 'START'})

    def test_native_rate_cooldown_polls_summary_and_still_checks_disk(self):
        task = dict(id='1', state='RETRYING', runnable=True, stopRequested=False, nextRunAt=700_000)
        api = Mock()
        api.call.return_value = {**task, 'state': 'SUCCESS'}
        monitor = Mock()
        with patch('time.sleep') as sleep, patch('time.time', return_value=100):
            driver['wait_task'](api, task, 'openalex', lambda: None, monitor)
        sleep.assert_called_once_with(60)
        api.call.assert_called_once_with('admin/crawl/tasks/1?summary=true')
        monitor.assert_called_once_with()

    def test_low_space_stops_running_task_at_native_boundary_even_after_version_race(self):
        task = dict(id='1', state='RUNNING', runnable=True, stopRequested=False, version=4)
        path = 'admin/crawl/tasks/1'
        conflict = driver['HttpError'](409, path)
        api = Mock()
        api.call.side_effect = [task, conflict, {**task, 'version': 5}, None]
        with self.assertRaises(driver['LowSpace']):
            driver['wait_task'](api, task, 'openalex', lambda: None, Mock(side_effect=driver['LowSpace']('low')))
        self.assertEqual([c.args[1] for c in api.call.call_args_list if len(c.args) == 2],
                         [{'version': 4, 'action': 'STOP'}, {'version': 5, 'action': 'STOP'}])

    def test_rate_lookup_transport_retries_are_bounded_and_never_dispatch(self):
        quota = driver['openalex_quota']
        connection = Mock()
        connection.request.side_effect = OSError('upstream unavailable')
        with patch.dict(quota.__globals__, setup={'compose': lambda *args: 'test-key'}), patch(
                'http.client.HTTPSConnection', return_value=connection), patch('time.sleep') as sleep:
            with self.assertRaisesRegex(RuntimeError, '连续四次'):
                quota()
        self.assertEqual([call.args for call in sleep.call_args_list], [(1,), (2,), (4,)])
        self.assertEqual(connection.request.call_count, 4)
        self.assertTrue(all(call.args == ('GET', '/rate-limit') for call in connection.request.call_args_list))

    def test_capacity_approval_retained_for_same_range(self):
        baseline = driver['capacity_baseline']
        checks = []
        def require(limit):
            checks.append(limit)
            return 120 * driver['GIB']
        with TemporaryDirectory() as directory, patch.dict(baseline.__globals__, ROOT=Path(directory),
                require_space=require, setup={'atomic_write': lambda path, data, mode: path.write_bytes(data)}):
            baseline(['openalex', 'query', '2024-01-01', '2026-12-05'], 100, 10)
            baseline(['openalex', 'query', '2024-01-01', '2026-12-05'], 100, 10)
            baseline(['openalex', 'other', '2024-01-01', '2026-12-05'], 100, 10)
        self.assertEqual(checks, [100, 100])

    def test_permanent_error_not_retried(self):
        api = FakeApi([('ROBOTS_DENIED', 0)])
        for retry in (False, True):
            with self.assertRaisesRegex(RuntimeError, 'ROBOTS_DENIED'):
                self.scan(api, retry)
        self.assertEqual(api.starts, ['1'])


if __name__ == '__main__':
    unittest.main()
