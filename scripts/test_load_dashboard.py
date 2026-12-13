import unittest
import tempfile
import json
from pathlib import Path
from unittest.mock import patch
import load_dashboard

from load_dashboard import project_status


class DashboardStatusTest(unittest.TestCase):
    def test_running_archive_is_not_reported_as_failure(self):
        result = project_status('', None, {'status': 'FAILED', 'phases': {}})
        self.assertEqual(result['status'], 'RUNNING')
        self.assertIsNone(result['failureCode'])

    def test_success_requires_maven_and_persistent_report(self):
        self.assertEqual(project_status('', 0, {'status': 'PASS'})['status'], 'PASS')

    def test_maven_failure_overrides_a_pass_report(self):
        result = project_status('', 1, {'status': 'PASS'})
        self.assertEqual(result['status'], 'FAIL')
        self.assertEqual(result['failureCode'], 'MAVEN_FAILED')

    def test_missing_final_evidence_is_failure(self):
        result = project_status('BUILD SUCCESS', 0, None)
        self.assertEqual(result['status'], 'FAIL')
        self.assertEqual(result['failureCode'], 'EVIDENCE_MISSING')

    def test_failed_load_gate_cannot_become_success(self):
        self.assertEqual(project_status('', 0, {'status': 'FAILED'})['failureCode'], 'LOAD_FAILED')

    def test_counts_use_actual_completed_purchase_log_events_only(self):
        log = ('password=not-for-browser\noutcome=NEW_ORDER\n'
               'event=purchase_completed requestId=a outcome=NEW_ORDER httpStatus=201\n'
               'event=purchase_completed requestId=b outcome=REPLAY httpStatus=200\n'
               'event=purchase_completed requestId=c outcome=BUSINESS_REJECTION httpStatus=409\n')
        result = project_status(log, None, None)
        self.assertEqual(result['counts']['NEW_ORDER'], 1)
        self.assertEqual(result['counts']['REPLAY'], 1)
        self.assertEqual(result['counts']['BUSINESS_REJECTION'], 1)
        self.assertNotIn('password', str(result))

    def test_no_snapshot_leaves_measured_latency_unknown(self):
        result = project_status('', None, None)
        self.assertIsNone(result['measured'])
        self.assertEqual(result['stage'], 'BUILD_OR_DATABASE_START')

    def test_warmup_snapshot_marks_measurement_or_validation(self):
        result = project_status('', None, {'phases': {'WARMUP': {}}})
        self.assertEqual(result['stage'], 'MEASUREMENT_OR_VALIDATION')
        self.assertIsNone(result['measured'])

    def test_measured_summary_comes_from_measured_phase_without_warmup(self):
        result = project_status('', 0, {'status': 'PASS', 'phases': {
            'WARMUP': {'summary': {'uniqueNewOrders': 100}},
            'MEASURED': {'summary': {'uniqueNewOrders': 5, 'totalRequests': 5, 'p95Millis': 12.5,
                                     'newOrdersPerSecond': 2.5, 'measurementComplete': True}}}})
        self.assertEqual(result['measured']['uniqueNewOrders'], 5)
        self.assertEqual(result['measured']['p95Millis'], 12.5)
        self.assertIsNone(result['measured']['p99Millis'])
        self.assertEqual(result['stage'], 'FINISHED')


class WorkspaceIsolationTest(unittest.TestCase):
    def test_load_build_uses_source_copy_and_never_live_target_or_secrets(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            (root/'backend/src/main').mkdir(parents=True)
            (root/'backend/target').mkdir()
            (root/'backend/pom.xml').write_text('pom')
            (root/'backend/src/main/source.txt').write_text('source')
            (root/'backend/target/live.jar').write_text('locked live package')
            (root/'backend/.env').write_text('synthetic private config')
            with patch.object(load_dashboard,'ROOT',root):
                copied=load_dashboard.prepare_workspace(root/'run')
            self.assertEqual(copied,root/'run/workspace/backend')
            self.assertEqual((copied/'pom.xml').read_text(),'pom')
            self.assertTrue((copied/'src/main/source.txt').exists())
            self.assertFalse((copied/'target').exists())
            self.assertFalse((copied/'.env').exists())
            self.assertEqual((root/'backend/target/live.jar').read_text(),'locked live package')


class PublishStatusTest(unittest.TestCase):
    def test_publish_replaces_only_public_snapshot_atomically(self):
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / 'admin-state.json'
            target.write_text('{"status":"RUNNING"}', encoding='utf-8')
            value = {'status': 'PASS', 'counts': {'NEW_ORDER': 7}}
            with patch.object(load_dashboard, 'OUTPUT', Path(directory)):
                load_dashboard.publish_status(value)
            self.assertEqual(json.loads(target.read_text(encoding='utf-8')), value)
            self.assertEqual(list(Path(directory).glob('*.tmp')), [])


if __name__ == '__main__':
    unittest.main()
