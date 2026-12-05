"""Offline checks for the one-shot server configuration command (Linux)."""
import copy
import importlib.util
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


script = Path(__file__).with_name('configure-paper-schedules.py')
spec = importlib.util.spec_from_file_location('setup_schedules', script)
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)


class Api:
    def __init__(self):
        self.writes = []
        initial = dict(configVersion=1, minIntervalMs=2000, schedulePageSize=20,
                       scheduleMaxPages=5, scheduleLookbackDays=2, enabled=True,
                       scheduleEnabled=False, scheduleEveryMinutes=60, nextScheduleAt=0,
                       scheduleIssn='', scheduleQuery='', supportsSchedule=True)
        self.data = {name: initial.copy() for name in setup.TARGETS}

    def sources(self):
        return copy.deepcopy(self.data)

    def call(self, path, body):
        name = path.split('/')[3]
        self.data[name].update(body, nextScheduleAt=1900000000000)
        self.writes.append(name)


class ScheduleSetupTest(unittest.TestCase):
    def test_repeat_keeps_schedule_and_next_run(self):
        api = Api()
        setup.configure(api)
        setup.configure(api)
        self.assertEqual(api.writes, ['crossref', 'openalex'])
        self.assertEqual(api.data['openalex']['scheduleQuery'], 'software engineering')
        self.assertEqual(api.data['crossref']['scheduleIssn'], '0098-5589')
        self.assertEqual(api.data['crossref']['scheduleLookbackDays'], 2)

    def test_old_api_changes_neither_plan(self):
        api = Api()
        api.data['openalex']['supportsSchedule'] = False
        with self.assertRaises(RuntimeError):
            setup.configure(api)
        self.assertEqual(api.writes, [])

    def test_api_restart_failure_restores_previous_files(self):
        with tempfile.TemporaryDirectory() as d, patch.object(setup, 'ROOT', Path(d)):
            config = Path(d) / 'compose.yml'
            stock = script.parents[1] / 'deploy/server/compose.yml'
            original = stock.read_text().replace('      OPENALEX_API_KEY: ${OPENALEX_API_KEY:-}\n', '').encode()
            config.write_bytes(original)
            secret = Path(d) / 'secrets.env'
            secret.write_bytes(b'ADMIN_PASSWORD=example\n')
            with patch.object(setup, 'compose', side_effect=['', RuntimeError('failed'), '']) as compose:
                with self.assertRaisesRegex(RuntimeError, 'failed'):
                    setup.wire_key(Api(), 'fixture-key')
            self.assertEqual(config.read_bytes(), original)
            self.assertEqual(secret.read_bytes(), b'ADMIN_PASSWORD=example\n')
            self.assertEqual(compose.call_count, 3)
            self.assertIn('--no-deps', compose.call_args.args)


if __name__ == '__main__':
    unittest.main()
