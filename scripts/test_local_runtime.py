import unittest
import os
from pathlib import Path
import tempfile
import zipfile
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


class ExecutableArtifactTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        (self.root / 'backend/src/main').mkdir(parents=True)
        pom = self.root / 'backend/pom.xml'
        pom.write_text('fixture', encoding='utf-8')
        os.utime(pom, (1, 1))
        self.jar = self.root / 'backend/app.jar'

    def archive(self, executable):
        with zipfile.ZipFile(self.jar, 'w') as jar:
            manifest = 'Manifest-Version: 1.0\n'
            if executable:
                manifest += ('Main-Class: org.springframework.boot.loader.launch.JarLauncher\n'
                             'Start-Class: com.pulsepass.PulsePassApplication\n')
                jar.writestr('BOOT-INF/classes/com/pulsepass/PulsePassApplication.class', b'fixture')
            jar.writestr('META-INF/MANIFEST.MF', manifest)

    def test_newer_plain_jar_is_rebuilt_before_seed_can_use_it(self):
        self.archive(False)
        with patch.object(runtime, 'ROOT', self.root), patch.object(runtime, 'JAR', self.jar):
            with patch.object(runtime, 'run', side_effect=lambda *a, **k: self.archive(True)) as command:
                runtime.build({})
                command.assert_called_once()
                self.assertIn('verify', command.call_args.args[0])

    def test_valid_current_boot_jar_is_reused(self):
        self.archive(True)
        with patch.object(runtime, 'ROOT', self.root), patch.object(runtime, 'JAR', self.jar):
            with patch.object(runtime, 'run') as command:
                runtime.build({})
                command.assert_not_called()

    def test_corrupt_newer_jar_is_rebuilt(self):
        self.jar.write_bytes(b'interrupted package')
        with patch.object(runtime, 'ROOT', self.root), patch.object(runtime, 'JAR', self.jar):
            with patch.object(runtime, 'run', side_effect=lambda *a, **k: self.archive(True)) as command:
                runtime.build({})
                command.assert_called_once()

    def test_success_exit_without_executable_artifact_is_rejected(self):
        self.archive(False)
        with patch.object(runtime, 'ROOT', self.root), patch.object(runtime, 'JAR', self.jar):
            with patch.object(runtime, 'run'):
                with self.assertRaisesRegex(RuntimeError, 'executable'):
                    runtime.build({})


class LoadStatusConfigurationTest(unittest.TestCase):
    def test_local_backend_uses_repository_status_directory(self):
        env = runtime.backend_environment({'databasePort': 1234, 'databasePassword': 'synthetic'}, {})
        self.assertEqual(env.get('PULSEPASS_LOAD_STATUS_DIRECTORY'), str(runtime.ROOT / '.local/evidence/load-dashboard'))


if __name__ == '__main__':
    unittest.main()
