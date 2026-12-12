"""Reproduce documented local startup from a clean source copy and a private empty MySQL."""
import argparse
import hashlib
import json
import os
import re
import secrets
import shutil
import subprocess
import time
import urllib.error
import urllib.request
import uuid
import zipfile
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--maven-repository', default='')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    run_id = str(uuid.uuid4())
    evidence = root / '.local/evidence/m6.1' / run_id
    source = evidence / 'source'
    source.mkdir(parents=True)
    report = {'status': 'FAILED', 'runId': run_id,
              'scope': 'clean source/artifacts and empty database; existing host toolchain and dependency caches reused',
              'checks': {}, 'processes': [], 'notRun': ['full backend/frontend/browser regression', 'online LLM', 'production/Compose deployment', 'M6 audit']}
    checks = report['checks']
    sensitive = [secrets.token_hex(24) for _ in range(3)]
    database_password, root_password, seed_password = sensitive
    children = []
    container = None
    env_file = evidence / 'mysql-private.env'
    windows = os.name == 'nt'
    flags = subprocess.CREATE_NO_WINDOW if windows else 0
    java = Path(os.environ['JAVA_HOME']) / 'bin' / ('java.exe' if windows else 'java')
    maven = shutil.which('mvn.cmd' if windows else 'mvn')
    npm = shutil.which('npm.cmd' if windows else 'npm')
    node = shutil.which('node')
    docker = shutil.which('docker')
    assert java.is_file() and all([maven, npm, node, docker]), 'Required Java/Maven/Node/npm/Docker tools missing'
    child_env = dict(os.environ)
    for key in ('SPRING_APPLICATION_JSON', 'SPRING_CONFIG_LOCATION', 'SPRING_CONFIG_ADDITIONAL_LOCATION',
                'SPRING_PROFILES_ACTIVE', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS',
                'PULSEPASS_LLM_API_KEY', 'PULSEPASS_SEED_PASSWORD'):
        child_env.pop(key, None)
    child_env['PULSEPASS_LLM_MODE'] = 'MOCK'

    def redact(text):
        for value in sensitive:
            text = text.replace(value, '[REDACTED]')
        return text

    def command(arguments, log=None, cwd=None, env=None, timeout=180, check=True):
        result = subprocess.run([str(value) for value in arguments], cwd=cwd, env=env or child_env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                encoding='utf-8', errors='replace', timeout=timeout, creationflags=flags)
        output = redact(result.stdout)
        if log:
            (evidence / log).write_text(output, encoding='utf-8')
        if check and result.returncode != 0:
            raise AssertionError(f'Command failed; see {log or "recorded startup stage"}')
        return result.returncode, output

    def wait_until(action, budget=90):
        deadline = time.monotonic() + budget
        while time.monotonic() < deadline:
            value = action()
            if value is not None:
                return value
            time.sleep(.2)
        raise AssertionError('Startup readiness deadline exceeded')

    def http(url):
        try:
            with urllib.request.urlopen(url, timeout=2) as response:
                return response.status, response.read().decode('utf-8')
        except urllib.error.HTTPError as error:
            return error.code, error.read().decode('utf-8')
        except (OSError, TimeoutError):
            return None

    def sql(statement, check=True):
        # Password stays in the container environment, not in command arguments or logs.
        shell = 'MYSQL_PWD="$MYSQL_PASSWORD" mysql --protocol=TCP -h127.0.0.1 -u"$MYSQL_USER" -D"$MYSQL_DATABASE" -N -B --execute "$1"'
        return command([docker, 'exec', container, 'sh', '-c', shell, 'sql', statement], timeout=15, check=check)

    def digest():
        statement = """SELECT 'users', COUNT(*), COALESCE(SUM(id),0) FROM app_user
          UNION ALL SELECT 'events', COUNT(*), COALESCE(SUM(id),0) FROM activity_event
          UNION ALL SELECT 'tickets', COUNT(*), COALESCE(SUM(id),0) FROM ticket_type
          UNION ALL SELECT 'orders', COUNT(*), 0 FROM purchase_order
          UNION ALL SELECT 'bindings', COUNT(*), 0 FROM idempotency_request
          UNION ALL SELECT 'stock', COALESCE(SUM(total_stock),0), COALESCE(SUM(available_stock),0) FROM ticket_type"""
        return sql(statement)[1].strip()

    def launch(arguments, label, env, cwd):
        log_path = evidence / (label + '.log')
        with log_path.open('w', encoding='utf-8') as output:
            process = subprocess.Popen([str(value) for value in arguments], cwd=cwd, env=env,
                                       stdout=output, stderr=subprocess.STDOUT, creationflags=flags)
        children.append(process)
        report['processes'].append({'label': label, 'pid': process.pid})
        return process, log_path

    def stop(process):
        if process.poll() is None:
            if windows:
                command(['taskkill.exe', '/PID', str(process.pid), '/T', '/F'], timeout=15, check=False)
            else:
                process.terminate()
            process.wait(timeout=15)
        assert process.poll() is not None

    def start_backend(label, env, jar):
        process, log_path = launch([java, '-jar', jar, '--server.address=127.0.0.1'], label, env, source)
        def ready():
            assert process.poll() is None, 'Packaged application exited during startup'
            text = log_path.read_text(encoding='utf-8', errors='replace')
            match = re.search(r'Tomcat started on port (\d+)', text)
            if match:
                port = int(match.group(1))
                response = http(f'http://127.0.0.1:{port}/api/events')
                if response and response[0] == 200:
                    return port, json.loads(response[1])
            return None
        port, catalog = wait_until(ready)
        return process, port, catalog

    try:
        ignored = shutil.ignore_patterns('target', 'node_modules', 'dist', 'coverage', 'test-results',
                                         'playwright-report', '.git', '.local', '.vite', '*.log', '.env', '.env.local')
        for directory in ('backend', 'frontend', 'scripts', 'docs'):
            shutil.copytree(root / directory, source / directory, ignore=ignored)
        for name in ('README.md', 'AGENTS.md', '.editorconfig', '.gitignore', '.env.example'):
            shutil.copy2(root / name, source / name)
        # No pre-existing build output can satisfy this run.
        assert not (source / 'backend/target').exists()
        assert not (source / 'frontend/node_modules').exists()
        assert not (source / 'frontend/dist').exists()
        manifest = {str(file.relative_to(source)): hashlib.sha256(file.read_bytes()).hexdigest()
                    for file in source.rglob('*') if file.is_file()}
        (evidence / 'source-manifest.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        report['sourceFiles'] = len(manifest)
        checks['cleanSourceCopy'] = 'PASS'
        command([java, '-version'], 'java-version.log')
        command([node, '--version'], 'node-version.log')
        build = [maven, '-B', '-ntp', '-f', source / 'backend/pom.xml', '-Dtest=ApplicationSmokeTest']
        if args.maven_repository:
            build.append('-Dmaven.repo.local=' + args.maven_repository)
        command(build + ['verify'], 'backend-build.log', cwd=source, timeout=240)
        jar = source / 'backend/target/pulsepass-backend-0.1.0-SNAPSHOT.jar'
        with zipfile.ZipFile(jar) as archive:
            names = archive.namelist()
            assert 'BOOT-INF/classes/com/pulsepass/PulsePassApplication.class' in names
            assert not any('SecurityHttpTestSupport' in name or 'AgentAcceptanceHttpTest' in name for name in names)
        report['jarSha256'] = hashlib.sha256(jar.read_bytes()).hexdigest()
        checks['freshJarBuildAndApplicationSmoke'] = 'PASS'
        command([npm, 'ci', '--prefer-offline', '--no-audit', '--fund=false'], 'npm-ci.log', cwd=source / 'frontend', timeout=240)
        command([npm, 'run', 'build'], 'frontend-build.log', cwd=source / 'frontend')
        assert (source / 'frontend/dist/index.html').is_file()
        checks['freshDependencyInstallAndFrontendBuild'] = 'PASS'
        env_file.write_text(f'MYSQL_DATABASE=pulsepass_clean\nMYSQL_USER=pulsepass_clean\nMYSQL_PASSWORD={database_password}\nMYSQL_ROOT_PASSWORD={root_password}\n', encoding='utf-8')
        _, output = command([docker, 'run', '--rm', '-d', '--name', 'pulsepass-clean-' + run_id,
                             '--label', 'pulsepass.clean-run=' + run_id, '-p', '127.0.0.1::3306',
                             '--env-file', env_file, 'mysql:8.4.7'], 'mysql-start.log')
        container = output.strip()
        assert re.fullmatch('[0-9a-f]{64}', container)
        report['mysqlContainerId'] = container
        wait_until(lambda: True if sql('SELECT 1', check=False)[0] == 0 else None)
        assert sql('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()')[1].strip() == '0'
        checks['emptyPrivateDatabase'] = 'PASS'
        _, address = command([docker, 'port', container, '3306/tcp'])
        match = re.fullmatch(r'127\.0\.0\.1:(\d+)', address.strip())
        assert match
        runtime = dict(child_env, DB_URL=f'jdbc:mysql://127.0.0.1:{match.group(1)}/pulsepass_clean?allowPublicKeyRetrieval=true&useSSL=false&connectionTimeZone=UTC',
                       DB_USERNAME='pulsepass_clean', DB_PASSWORD=database_password, PORT='0')
        first, _, catalog = start_backend('normal-empty', runtime, jar)
        assert catalog['totalElements'] == 0 and not catalog['items']
        assert sql('SELECT COUNT(*) FROM app_user')[1].strip() == '0'
        migrations = len(list((source / 'backend/src/main/resources/db/migration').glob('*.sql')))
        assert int(sql('SELECT COUNT(*) FROM flyway_schema_history WHERE success=1')[1].strip()) == migrations
        checks['normalStartupMigratesWithoutSeeding'] = 'PASS'
        stop(first)
        seed_env = dict(runtime, PULSEPASS_SEED_PASSWORD=seed_password, PULSEPASS_SEED_LOAD_USERS='200')
        seed_command = [java, '-jar', jar, '--spring.profiles.active=seed', '--spring.main.web-application-type=none']
        command(seed_command, 'seed-first.log', cwd=source, env=seed_env, timeout=120)
        baseline = digest()
        assert sql('SELECT COUNT(*) FROM app_user')[1].strip() == '203'
        assert sql('SELECT COUNT(*) FROM activity_event')[1].strip() == '1'
        assert sql('SELECT COUNT(*) FROM ticket_type')[1].strip() == '2'
        command(seed_command, 'seed-repeat.log', cwd=source, env=seed_env, timeout=120)
        assert digest() == baseline
        checks['explicitSeedAndRepeatPreservesData'] = 'PASS'
        backend, port, catalog = start_backend('normal-seeded', runtime, jar)
        assert catalog['totalElements'] == 1 and len(catalog['items']) == 1
        assert digest() == baseline
        front_env = dict(child_env, API_PROXY_TARGET=f'http://127.0.0.1:{port}', NO_COLOR='1')
        frontend, front_log = launch([node, source / 'frontend/node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--port', '0'],
                                     'frontend', front_env, source / 'frontend')
        def frontend_ready():
            assert frontend.poll() is None, 'Frontend exited during startup'
            text = re.sub(r'\x1b\[[0-9;]*m', '', front_log.read_text(encoding='utf-8', errors='replace'))
            match = re.search(r'http://127\.0\.0\.1:(\d+)', text)
            if match:
                base_url = f'http://127.0.0.1:{match.group(1)}'
                page = http(base_url)
                proxy = http(base_url + '/api/events')
                if page and proxy and page[0] == proxy[0] == 200:
                    return page[1], json.loads(proxy[1]), base_url
            return None
        page, proxied, base_url = wait_until(frontend_ready, 30)
        assert '<div id="app"></div>' in page and 'PulsePass' in page
        assert proxied['totalElements'] == 1 and proxied['items'][0]['id'] == catalog['items'][0]['id']
        assert http(base_url + '/api/auth/me')[0] == 401
        checks['frontendAndRealSameOriginProxy'] = 'PASS'
        stop(frontend)
        stop(backend)
        restarted, _, catalog = start_backend('normal-restarted', runtime, jar)
        assert catalog['totalElements'] == 1 and digest() == baseline
        checks['normalRestartPreservesSeededData'] = 'PASS'
        stop(restarted)
        checks['ownedApplicationProcessesStopped'] = 'PASS'
        report['migrations'] = migrations
        report['businessCounts'] = {'users': 203, 'events': 1, 'ticketTypes': 2, 'orders': 0}
        report['status'] = 'PASS'
    finally:
        cleanup_errors = []
        for process in reversed(children):
            try: stop(process)
            except Exception: cleanup_errors.append('APPLICATION_PROCESS_STOP_FAILED')
        if container:
            try:
                command([docker, 'stop', '--time', '10', container], 'mysql-stop.log', timeout=30)
                assert command([docker, 'inspect', '--format', '{{.Id}}', container], check=False)[0] != 0
                checks['ownedTemporaryContainerRemoved'] = 'PASS'
            except Exception: cleanup_errors.append('MYSQL_STOP_FAILED')
        env_file.unlink(missing_ok=True)
        for log in evidence.glob('*.log'):
            log.write_text(redact(log.read_text(encoding='utf-8', errors='replace')), encoding='utf-8')
        if cleanup_errors:
            report['status'] = 'FAILED'
        report['cleanupErrors'] = cleanup_errors
        (evidence / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    assert report['status'] == 'PASS', 'Clean startup checks failed; see archived evidence'
    print(f'PASS clean startup {run_id}: {len(checks)} checks; fresh JAR/frontend, empty MySQL, explicit/repeat seed, proxy, restart and owned cleanup')


if __name__ == '__main__':
    main()
