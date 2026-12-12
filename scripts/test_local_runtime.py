import unittest
from unittest.mock import patch

import local_runtime as runtime


class OwnedProcessTest(unittest.TestCase):
    def test_unknown_creation_time_never_authorizes_termination(self):
        with patch.object(runtime, 'birth', return_value=None), patch.object(runtime, 'run') as command:
            runtime.stop_process({'pid': 123, 'birth': None})
            command.assert_not_called()

    def test_reused_pid_never_authorizes_termination(self):
        with patch.object(runtime, 'birth', return_value=222), patch.object(runtime, 'run') as command:
            runtime.stop_process({'pid': 123, 'birth': 111})
            command.assert_not_called()

    def test_matching_owned_process_uses_only_its_process_tree(self):
        with patch.object(runtime, 'birth', return_value=111), patch.object(runtime, 'run') as command:
            with patch.object(runtime.os, 'name', 'nt'):
                runtime.stop_process({'pid': 123, 'birth': 111})
            command.assert_called_once_with(['taskkill.exe', '/PID', '123', '/T', '/F'], timeout=30)


if __name__ == '__main__':
    unittest.main()
