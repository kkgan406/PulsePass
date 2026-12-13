"""Local-only development lifecycle; no destructive data reset."""
import argparse
import getpass
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import time
import urllib.error
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
LOCAL = ROOT / '.local/dev'
STATE = LOCAL / 'runtime.json'
JAR = ROOT / 'backend/target/pulsepass-backend-0.1.0-SNAPSHOT.jar'
FLAGS = subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0


def save(state):
    LOCAL.mkdir(parents=True, exist_ok=True)
    temporary = STATE.with_suffix('.tmp')
    temporary.write_text(json.dumps(state, indent=2), encoding='utf-8')
    os.chmod(temporary, 0o600)
    temporary.replace(STATE)


def load():
    if not STATE.exists():
        raise RuntimeError('Run scripts/init-local.ps1 first.')
    return json.loads(STATE.read_text(encoding='utf-8'))


def environment(java_home=None):
    env = dict(os.environ)
    if not java_home and STATE.exists():
        java_home = json.loads(STATE.read_text(encoding='utf-8')).get('javaHome')
    if java_home:
        env['JAVA_HOME'] = str(Path(java_home).resolve())
    if not env.get('JAVA_HOME'):
        raise RuntimeError('Set JAVA_HOME to Java 21, or pass --java-home.')
    env['PATH'] = str(Path(env['JAVA_HOME']) / 'bin') + os.pathsep + env['PATH']
    for key in ('SPRING_APPLICATION_JSON', 'SPRING_CONFIG_LOCATION', 'SPRING_CONFIG_ADDITIONAL_LOCATION',
                'SPRING_PROFILES_ACTIVE', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS'):
        env.pop(key, None)
    version = run(['java', '-version'], env=env)
    if not re.search(r'version "21[.\"]', version):
        raise RuntimeError('Java 21 is required; select it with --java-home.')
    return env


def run(args, env=None, log=None, timeout=180, check=True, cwd=ROOT):
    executable = shutil.which(str(args[0]), path=(env or os.environ).get('PATH'))
    if not executable:
        raise RuntimeError(f'Required tool not found: {args[0]}')
    result = subprocess.run([executable, *map(str, args[1:])], cwd=cwd, env=env,
                            capture_output=True, text=True, encoding='utf-8', errors='replace',
                            timeout=timeout, creationflags=FLAGS)
    if log:
        (LOCAL / log).write_text(result.stdout + result.stderr, encoding='utf-8')
    if check and result.returncode:
        raise RuntimeError(f'{args[0]} failed; inspect {LOCAL / log if log else "tool availability"}.')
    return result.stdout + result.stderr if check else (result.returncode, result.stdout)


def executable_jar(path):
    try:
        with zipfile.ZipFile(path) as archive:
            manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8')
            return (
                'BOOT-INF/classes/com/pulsepass/PulsePassApplication.class' in archive.namelist()
                and 'Main-Class: org.springframework.boot.loader.launch.JarLauncher' in manifest
                and 'Start-Class: com.pulsepass.PulsePassApplication' in manifest
            )
    except (OSError, KeyError, UnicodeError, zipfile.BadZipFile):
        return False


def build(env, repository=''):
    inputs = [ROOT / 'backend/pom.xml', *list((ROOT / 'backend/src/main').rglob('*'))]
    if executable_jar(JAR) and JAR.stat().st_mtime >= max(p.stat().st_mtime for p in inputs if p.is_file()):
        return
    args = ['mvn', '-B', '-ntp', '-f', ROOT / 'backend/pom.xml', '-Dtest=ApplicationSmokeTest']
    if repository:
        args.append('-Dmaven.repo.local=' + repository)
    print('Building backend and running real MySQL startup smoke...', flush=True)
    run(args + ['verify'], env=env, log='build.log', timeout=600)
    if not executable_jar(JAR):
        raise RuntimeError('Build did not produce an executable Spring Boot JAR; inspect .local/dev/build.log.')


def database(state, env):
    name = state['container']
    code, output = run(['docker', 'inspect', name], env=env, check=False)
    if code == 0:
        info = json.loads(output)[0]
        if info['Config']['Labels'].get('pulsepass.local-owner') != state['owner']:
            raise RuntimeError('Container ownership does not match local state.')
        if not info['State']['Running']:
            run(['docker', 'start', name], env=env)
    else:
        # Retain the same volume if this owned container was manually removed.
        env_file = LOCAL / 'mysql-private.env'
        env_file.write_text('MYSQL_DATABASE=pulsepass\nMYSQL_USER=pulsepass\nMYSQL_PASSWORD=' +
                            state['databasePassword'] + '\nMYSQL_ROOT_PASSWORD=' + state['rootPassword'] + '\n',
                            encoding='utf-8')
        os.chmod(env_file, 0o600)
        try:
            run(['docker', 'run', '-d', '--name', name, '--label', 'pulsepass.local-owner=' + state['owner'],
                 '-p', '127.0.0.1::3306', '--mount', 'type=volume,source=' + state['volume'] + ',target=/var/lib/mysql',
                 '--env-file', env_file, 'mysql:8.4.7'], env=env, log='mysql-create.log')
        finally:
            env_file.unlink(missing_ok=True)
    deadline = time.monotonic() + 120
    statement = 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -h127.0.0.1 -u"$MYSQL_USER" -D"$MYSQL_DATABASE" -N -e "SELECT 1"'
    while time.monotonic() < deadline:
        code, _ = run(['docker', 'exec', name, 'sh', '-c', statement], env=env, check=False, timeout=10)
        if code == 0:
            port = run(['docker', 'port', name, '3306/tcp'], env=env).strip()
            match = re.fullmatch(r'127\.0\.0\.1:(\d+)', port)
            if not match:
                raise RuntimeError('Database must bind only to IPv4 loopback.')
            state['databasePort'] = int(match.group(1))
            save(state)
            return
        time.sleep(1)
    raise RuntimeError('Private MySQL did not become ready within 120 seconds.')


def backend_environment(state, env):
    runtime = dict(env, DB_URL=f'jdbc:mysql://127.0.0.1:{state["databasePort"]}/pulsepass?allowPublicKeyRetrieval=true&useSSL=false&connectionTimeZone=UTC',
                   DB_USERNAME='pulsepass', DB_PASSWORD=state['databasePassword'], PULSEPASS_LLM_MODE='MOCK',
                   PULSEPASS_LOAD_STATUS_DIRECTORY=str(ROOT / '.local/evidence/load-dashboard'))
    runtime.pop('PULSEPASS_LLM_API_KEY', None)
    runtime.pop('DEEPSEEK_API_KEY', None)
    runtime.pop('PULSEPASS_SEED_PASSWORD', None)
    return runtime


def initialize(args):
    LOCAL.mkdir(parents=True, exist_ok=True)
    env = environment(args.java_home)
    if STATE.exists():
        state = load()
    else:
        owner = secrets.token_hex(8)
        state = {'owner': owner, 'container': 'pulsepass-local-' + owner, 'volume': 'pulsepass-local-' + owner,
                 'databasePassword': secrets.token_urlsafe(24), 'rootPassword': secrets.token_urlsafe(24),
                 'seedPassword': 'PulsePass-' + secrets.token_urlsafe(18)}
        save(state)
    state['javaHome'] = env['JAVA_HOME']
    save(state)
    build(env, args.maven_repository)
    database(state, env)
    runtime = backend_environment(state, env)
    runtime.update(PULSEPASS_SEED_PASSWORD=state['seedPassword'], PULSEPASS_SEED_LOAD_USERS='200')
    run(['java', '-jar', JAR, '--spring.profiles.active=seed', '--spring.main.web-application-type=none'],
        env=runtime, log='seed.log', timeout=180)
    state['initialized'] = True
    save(state)
    print('Initialization PASS; existing accounts/data were preserved.')
    print('ADMIN demo-admin / ' + state['seedPassword'])
    print('USER  demo-user-1 / ' + state['seedPassword'])
    print('USER  demo-user-2 / ' + state['seedPassword'])
    print('Data: 200 load users, one published event, regular/VIP ticket types (fresh database).')


def birth(pid):
    """Guard against terminating a different process after PID reuse."""
    if os.name != 'nt':
        try:
            return Path(f'/proc/{pid}/stat').read_text().rpartition(')')[2].split()[19]
        except FileNotFoundError:
            return None
    import ctypes
    from ctypes import wintypes
    api = ctypes.WinDLL('kernel32', use_last_error=True)
    api.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    api.OpenProcess.restype = wintypes.HANDLE
    api.GetProcessTimes.argtypes = [wintypes.HANDLE, *([ctypes.POINTER(wintypes.FILETIME)] * 4)]
    api.CloseHandle.argtypes = [wintypes.HANDLE]
    handle = api.OpenProcess(0x1000, False, pid)
    if not handle:
        return None
    try:
        times = [wintypes.FILETIME() for _ in range(4)]
        if not api.GetProcessTimes(handle, *[ctypes.byref(t) for t in times]):
            raise RuntimeError('Cannot verify owned process creation time.')
        return (times[0].dwHighDateTime << 32) + times[0].dwLowDateTime
    finally:
        api.CloseHandle(handle)


def stop_process(record):
    if record['birth'] is None or birth(record['pid']) != record['birth']:
        return
    if os.name == 'nt':
        run(['taskkill.exe', '/PID', str(record['pid']), '/T', '/F'], timeout=30)
    else:
        import signal
        os.killpg(record['pid'], signal.SIGTERM)


def spawn(arguments, env, cwd, log):
    executable = shutil.which(str(arguments[0]), path=env.get('PATH'))
    if not executable:
        raise RuntimeError('Required startup tool not available.')
    with (LOCAL / log).open('w', encoding='utf-8') as output:
        process = subprocess.Popen([executable, *map(str, arguments[1:])], env=env, cwd=cwd,
                                   stdout=output, stderr=subprocess.STDOUT, creationflags=FLAGS,
                                   start_new_session=os.name != 'nt')
    created = birth(process.pid)
    if created is None:
        raise RuntimeError('Child process exited before startup; inspect local logs.')
    return process, {'pid': process.pid, 'birth': created}


def free_port(preferred):
    for port in range(preferred, min(65536, preferred + 50)):
        with socket.socket() as sock:
            try:
                sock.bind(('127.0.0.1', port))
                return port
            except OSError:
                pass
    raise RuntimeError('No free local port in requested range.')


def http(url):
    try:
        with urllib.request.urlopen(url, timeout=2) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()
    except OSError:
        return None


def wait_http(process, url, timeout=90):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError('Application exited; inspect .local/dev logs.')
        response = http(url)
        if response and response[0] == 200:
            return
        time.sleep(.3)
    raise RuntimeError('Local startup readiness timed out; inspect .local/dev logs.')


def start(args):
    state = load()
    if not state.get('initialized'):
        raise RuntimeError('Complete init first.')
    if any(birth(p['pid']) == p['birth'] for p in state.get('processes', [])):
        raise RuntimeError('Local application is already running. Use stop-local.ps1 before restarting/changing model.')
    env = environment(args.java_home)
    key = None
    if args.model_mode == 'REAL':
        key = (os.environ.get('PULSEPASS_LLM_API_KEY') or os.environ.get('DEEPSEEK_API_KEY')
               or getpass.getpass('DeepSeek API Key (hidden, not saved): '))
        if not re.fullmatch(r'[!-~]{1,4096}', key):
            raise RuntimeError('Invalid API Key format.')
        if not re.fullmatch(r'[A-Za-z0-9._:-]{1,128}', args.model):
            raise RuntimeError('Invalid model name.')
    build(env, args.maven_repository)
    database(state, env)
    frontend = ROOT / 'frontend'
    run(['npm', 'ci', '--prefer-offline', '--no-audit', '--fund=false'], env=env, log='npm-ci.log', timeout=300, cwd=frontend)
    backend_port, frontend_port = free_port(args.backend_port), free_port(args.frontend_port)
    if backend_port == frontend_port:
        frontend_port = free_port(frontend_port + 1)
    runtime = backend_environment(state, env)
    runtime.update(PORT=str(backend_port), PULSEPASS_LLM_MODE=args.model_mode)
    if key:
        runtime.update(PULSEPASS_LLM_API_KEY=key, PULSEPASS_LLM_MODEL=args.model)
    state['processes'] = []
    children = []
    try:
        backend, record = spawn(['java', '-jar', JAR, '--server.address=127.0.0.1'], runtime, ROOT, 'backend.log')
        children.append(record)
        state['processes'] = children.copy()
        save(state)
        backend_url = f'http://127.0.0.1:{backend_port}'
        wait_http(backend, backend_url + '/api/events')
        # The frontend receives no database credentials, seed password or model key.
        front_env = {k: v for k, v in env.items() if not k.startswith(('PULSEPASS_', 'DEEPSEEK_', 'DB_', 'VITE_'))}
        front_env.update(API_PROXY_TARGET=backend_url, NO_COLOR='1')
        node, record = spawn(['node', frontend / 'node_modules/vite/bin/vite.js', '--host', '127.0.0.1',
                              '--port', str(frontend_port), '--strictPort'], front_env, frontend, 'frontend.log')
        children.append(record)
        state['processes'] = children.copy()
        save(state)
        url = f'http://127.0.0.1:{frontend_port}'
        wait_http(node, url)
        wait_http(node, url + '/api/events')
        state.update(frontendUrl=url, backendUrl=backend_url, modelMode=args.model_mode,
                     model=args.model if key else None)
        save(state)
        print('Frontend: ' + url)
        print('Backend API: ' + backend_url + '/api/events')
        print('Model mode: ' + args.model_mode + (' / ' + args.model if key else ' (offline)'))
        print('REAL config startup does not assert successful online model calls.')
    except BaseException:
        for record in reversed(children):
            stop_process(record)
        state['processes'] = []
        save(state)
        raise


def stop(args):
    state = load()
    for record in reversed(state.get('processes', [])):
        stop_process(record)
    state['processes'] = []
    save(state)
    if args.database:
        env = dict(os.environ)
        code, output = run(['docker', 'inspect', state['container']], env=env, check=False)
        if code == 0:
            info = json.loads(output)[0]
            if info['Config']['Labels'].get('pulsepass.local-owner') != state['owner']:
                raise RuntimeError('Container ownership mismatch; database not stopped.')
            if info['State']['Running']:
                run(['docker', 'stop', state['container']], env=env)
    print('Owned application stopped; database data retained.' + (' Database stopped.' if args.database else ''))


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest='command', required=True)
    init = sub.add_parser('init')
    init.add_argument('--java-home')
    init.add_argument('--maven-repository', default='')
    launch = sub.add_parser('start')
    launch.add_argument('--java-home')
    launch.add_argument('--maven-repository', default='')
    launch.add_argument('--model-mode', choices=('REAL', 'MOCK'), default='REAL')
    launch.add_argument('--model', default=os.environ.get('PULSEPASS_LLM_MODEL', 'deepseek-chat'))
    launch.add_argument('--backend-port', type=int, choices=range(1, 65486), default=8080, metavar='PORT')
    launch.add_argument('--frontend-port', type=int, choices=range(1, 65486), default=5173, metavar='PORT')
    shutdown = sub.add_parser('stop')
    shutdown.add_argument('--database', action='store_true')
    args = parser.parse_args()
    try:
        if args.command == 'init':
            initialize(args)
        elif args.command == 'start':
            start(args)
        elif args.command == 'stop':
            stop(args)
    except (RuntimeError, subprocess.TimeoutExpired) as error:
        raise SystemExit(str(error)) from None


if __name__ == '__main__':
    main()
