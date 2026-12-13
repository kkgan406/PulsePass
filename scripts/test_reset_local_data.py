import unittest
from contextlib import ExitStack
from types import SimpleNamespace
from unittest.mock import patch

from reset_local_data import validate_target
import reset_local_data as resetter


class ResetTargetTest(unittest.TestCase):
    def setUp(self):
        owner = 'a123456789abcdef'
        self.state = {'owner': owner, 'container': 'pulsepass-local-' + owner,
                      'volume': 'pulsepass-local-' + owner}
        self.info = {
            'Id': 'a' * 64, 'Name': '/' + self.state['container'],
            'State': {'Running': True},
            'Config': {'Image': 'mysql:8.4.7', 'Labels': {'pulsepass.local-owner': owner},
                       'Env': ['MYSQL_DATABASE=pulsepass', 'MYSQL_USER=pulsepass']},
            'Mounts': [{'Type': 'volume', 'Name': self.state['volume'], 'Destination': '/var/lib/mysql'}],
            'NetworkSettings': {'Ports': {'3306/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '40000'}]}},
        }

    def test_exact_owned_local_mysql_is_accepted(self):
        self.assertEqual(validate_target(self.state, self.info), 'a' * 64)

    def test_wrong_owner_label_is_rejected(self):
        self.info['Config']['Labels']['pulsepass.local-owner'] = 'different'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_arbitrary_container_name_is_rejected_even_with_matching_label(self):
        self.state['container'] = 'personal-mysql'
        self.info['Name'] = '/personal-mysql'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_other_data_volume_is_rejected(self):
        self.info['Mounts'][0]['Name'] = 'personal-data'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_external_network_binding_is_rejected(self):
        self.info['NetworkSettings']['Ports']['3306/tcp'][0]['HostIp'] = '0.0.0.0'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_other_database_is_rejected(self):
        self.info['Config']['Env'] = ['MYSQL_DATABASE=personal', 'MYSQL_USER=pulsepass']
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_unexpected_image_is_rejected(self):
        self.info['Config']['Image'] = 'other-image'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_stopped_container_is_not_started_by_reset(self):
        self.info['State']['Running'] = False
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)

    def test_bind_mount_is_rejected(self):
        self.info['Mounts'][0]['Type'] = 'bind'
        with self.assertRaisesRegex(RuntimeError, 'Refusing reset'): validate_target(self.state, self.info)


class ResetWorkflowTest(unittest.TestCase):
    setUp = ResetTargetTest.setUp

    def execute(self, **changes):
        args = SimpleNamespace(java_home=None, maven_repository='', preview=False, confirm=None)
        for key, value in changes.items(): setattr(args, key, value)
        with ExitStack() as stack:
            stack.enter_context(patch.object(resetter.runtime, 'load', return_value=self.state))
            stack.enter_context(patch.object(resetter.runtime, 'environment', return_value={}))
            stack.enter_context(patch.object(resetter.runtime, 'run', return_value=__import__('json').dumps([self.info])))
            stack.enter_context(patch.object(resetter.runtime, 'build'))
            stack.enter_context(patch('builtins.input', return_value='CANCEL'))
            stack.enter_context(patch('builtins.print'))
            idle = stack.enter_context(patch.object(resetter, 'ensure_idle', create=True))
            stack.enter_context(patch.object(resetter, 'table_counts', return_value={}, create=True))
            backup = stack.enter_context(patch.object(resetter, 'write_backup', create=True))
            clear = stack.enter_context(patch.object(resetter, 'clear_data', create=True))
            if changes.get('idle_failure'):
                idle.side_effect = RuntimeError('Refusing reset: application is running')
            if changes.get('backup_failure'):
                backup.side_effect = RuntimeError('Backup failed')
            if changes.get('expect_failure'):
                with self.assertRaisesRegex(RuntimeError, changes['expect_failure']): resetter.reset(args)
            else:
                self.assertFalse(resetter.reset(args))
            backup.assert_not_called() if not changes.get('backup_failure') else backup.assert_called_once()
            clear.assert_not_called()

    def test_preview_never_backs_up_or_deletes(self):
        self.execute(preview=True)

    def test_cancelled_interactive_confirmation_never_deletes(self):
        self.execute()

    def test_wrong_explicit_confirmation_never_deletes(self):
        self.execute(confirm='RESET another-container')

    def test_active_application_refuses_even_with_confirmation(self):
        self.execute(confirm='RESET ' + self.state['container'], idle_failure=True,
                     expect_failure='Refusing reset: application is running')

    def test_backup_failure_blocks_all_deletes(self):
        self.execute(confirm='RESET ' + self.state['container'], backup_failure=True,
                     expect_failure='Backup failed')


if __name__ == '__main__':
    unittest.main()
