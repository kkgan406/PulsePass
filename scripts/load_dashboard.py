"""Loopback-only viewer for isolated purchase-load evidence."""
import argparse
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import threading
import time
import uuid

from local_runtime import ROOT, FLAGS, birth, environment, free_port, stop_process

OUTPUT = ROOT / '.local/evidence/load-dashboard'
CURRENT = OUTPUT / 'current.json'


def prepare_workspace(directory):
    import shutil
    destination = directory / 'workspace/backend'
    shutil.copytree(ROOT / 'backend', destination, ignore=shutil.ignore_patterns(
        'target', '.git', '.local', '.env*', '__pycache__'))
    return destination


def publish_status(value):
    temporary = OUTPUT / 'admin-state.tmp'
    temporary.write_text(json.dumps(value, ensure_ascii=False), encoding='utf-8')
    temporary.replace(OUTPUT / 'admin-state.json')


def project_status(log, exit_code, report):
    counts = {name: 0 for name in ('NEW_ORDER', 'REPLAY', 'BUSINESS_REJECTION', 'IN_PROGRESS', 'SYSTEM_FAILURE')}
    for outcome in re.findall(r'event=purchase_completed[^\r\n]*?\boutcome=([A-Z_]+)\b', log):
        if outcome in counts:
            counts[outcome] += 1
    failure = None
    status = 'RUNNING'
    if exit_code is not None:
        failure = ('MAVEN_FAILED' if exit_code != 0 else 'EVIDENCE_MISSING' if report is None
                   else 'LOAD_FAILED' if report.get('status') != 'PASS' else None)
        status = 'FAIL' if failure else 'PASS'
    phases = (report or {}).get('phases', {})
    stage = ('FINISHED' if exit_code is not None else 'MEASUREMENT_OR_VALIDATION' if 'WARMUP' in phases
             else 'WARMUP_OR_PREPARATION' if 'event=purchase_completed' in log
             else 'DATA_PREPARATION' if 'Started PurchaseLoadIT' in log else 'BUILD_OR_DATABASE_START')
    measured = None
    if 'MEASURED' in phases:
        summary = phases['MEASURED'].get('summary', {})
        measured = {key: summary.get(key) for key in (
            'totalRequests', 'uniqueNewOrders', 'totalRps', 'newOrdersPerSecond', 'p50Millis', 'p95Millis',
            'p99Millis', 'systemErrorRate', 'businessRejectionRate', 'measurementComplete', 'effectiveTransactionLoad')}
    return {'status': status, 'stage': stage, 'counts': counts, 'measured': measured, 'failureCode': failure}


def read_report(directory):
    paths = sorted(directory.glob('runs/*/run.json'), key=lambda p: p.stat().st_mtime, reverse=True)
    if not paths:
        return None
    try:
        return json.loads(paths[0].read_text(encoding='utf-8'))
    except (OSError, json.JSONDecodeError):
        return None  # Writer may be between truncate and flush; retry next observation.


def serve(args, env, directory):
    started = time.monotonic()
    shared = {'exitCode': None, 'process': None}
    lock = threading.Lock()
    log_path = directory / 'maven.log'
    log_path.touch()

    def snapshot():
        with lock:
            code = shared['exitCode']
        result = project_status(log_path.read_text(encoding='utf-8', errors='replace'), code, read_report(directory))
        result.update(mode=args.mode, vus=args.vus, runId=directory.name,
                      elapsedSeconds=round(time.monotonic() - started, 1),
                      observedAt=datetime.now(timezone.utc).isoformat())
        return result

    page = Path(__file__).with_name('load-dashboard.html').read_bytes()

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == '/':
                content, kind = page, 'text/html; charset=utf-8'
            elif self.path == '/state':
                content = json.dumps(snapshot()).encode('utf-8')
                kind = 'application/json; charset=utf-8'
            else:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header('Content-Type', kind)
            self.send_header('Content-Length', str(len(content)))
            self.send_header('Cache-Control', 'no-store')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.end_headers()
            self.wfile.write(content)

        def log_message(self, *unused):
            pass

    class StatusServer(ThreadingHTTPServer):
        last_publication = 0

        def service_actions(self):
            if time.monotonic() - self.last_publication >= 1:
                try:
                    publish_status(snapshot())
                    self.last_publication = time.monotonic()
                except OSError:
                    # Readers mark an old snapshot stale; never claim fresh data on failure.
                    pass

    server = StatusServer(('127.0.0.1', args.port), Handler)
    current = {'pid': os.getpid(), 'birth': birth(os.getpid()),
               'url': f'http://127.0.0.1:{server.server_port}', 'directory': str(directory)}
    temporary = CURRENT.with_suffix('.tmp')
    temporary.write_text(json.dumps(current, indent=2), encoding='utf-8')
    temporary.replace(CURRENT)

    def worker():
        command = ['mvn', '-B', '-ntp', '-f', str(directory / 'workspace/backend/pom.xml'), '-Ppurchase-load',
                   '-Dtest=PurchaseLoadOptionsTest', '-Dload.mode=' + args.mode,
                   '-Dload.vus=' + str(args.vus), '-Dload.output=' + str(directory / 'runs')]
        if args.maven_repository:
            command.append('-Dmaven.repo.local=' + args.maven_repository)
        if args.tickets_per_phase:
            command.append('-Dload.tickets-per-phase=' + str(args.tickets_per_phase))
        command.append('verify')
        # This harness always owns a fresh Testcontainers DB and never uses a model key.
        safe_env = {k: v for k, v in env.items() if not k.startswith(('PULSEPASS_', 'DEEPSEEK_', 'DB_', 'VITE_'))}
        safe_env['PULSEPASS_LLM_MODE'] = 'MOCK'
        import shutil
        command[0] = shutil.which('mvn', path=safe_env['PATH']) or 'mvn'
        try:
            prepare_workspace(directory)
            with log_path.open('w', encoding='utf-8') as log:
                process = subprocess.Popen(command, cwd=ROOT, env=safe_env, stdout=log,
                                           stderr=subprocess.STDOUT, creationflags=FLAGS)
                with lock:
                    shared['process'] = process
                code = process.wait()
        except OSError:
            code = -1
        with lock:
            shared['exitCode'] = code
        (directory / 'dashboard-result.json').write_text(json.dumps(snapshot(), indent=2), encoding='utf-8')

    threading.Thread(target=worker, name='isolated-load', daemon=True).start()
    print('Load dashboard: ' + current['url'], flush=True)
    try:
        server.serve_forever(poll_interval=.2)
    finally:
        server.server_close()
        with lock:
            process = shared['process']
        if process is not None and process.poll() is None:
            stop_process({'pid': process.pid, 'birth': birth(process.pid)})


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--mode', choices=('SMOKE', 'FORMAL'), default='SMOKE')
    parser.add_argument('--vus', type=int)
    parser.add_argument('--tickets-per-phase', type=int, default=0)
    parser.add_argument('--port', type=int, default=8090)
    parser.add_argument('--java-home')
    parser.add_argument('--maven-repository', default='')
    parser.add_argument('--foreground', action='store_true', help=argparse.SUPPRESS)
    parser.add_argument('--directory', help=argparse.SUPPRESS)
    parser.add_argument('--stop', action='store_true')
    args = parser.parse_args()
    if args.stop:
        if CURRENT.exists():
            stop_process(json.loads(CURRENT.read_text(encoding='utf-8')))
        print('Owned load dashboard stopped.')
        return
    args.vus = args.vus if args.vus is not None else 10 if args.mode == 'FORMAL' else 2
    if args.mode == 'FORMAL' and args.vus not in (10, 50, 100):
        parser.error('FORMAL requires 10, 50 or 100 VUs; fixed 10s warmup + 30s measurement.')
    if not 1 <= args.vus <= 100 or not 1 <= args.port <= 65485:
        parser.error('VUs must be 1..100; port must be 1..65485.')
    if args.tickets_per_phase and not 32 <= args.tickets_per_phase <= 8192:
        parser.error('Tickets per phase must be 32..8192.')
    env = environment(args.java_home)
    OUTPUT.mkdir(parents=True, exist_ok=True)
    if args.foreground:
        serve(args, env, Path(args.directory))
        return
    if CURRENT.exists():
        previous = json.loads(CURRENT.read_text(encoding='utf-8'))
        if birth(previous['pid']) == previous['birth']:
            raise RuntimeError('Dashboard already running: ' + previous['url'] + '; stop it before another run.')
    directory = OUTPUT / str(uuid.uuid4())
    directory.mkdir()
    args.port = free_port(args.port)
    arguments = [sys.executable, str(Path(__file__).resolve()), '--foreground', '--directory', str(directory),
                 '--mode', args.mode, '--vus', str(args.vus), '--port', str(args.port),
                 '--java-home', env['JAVA_HOME']]
    if args.maven_repository:
        arguments += ['--maven-repository', args.maven_repository]
    if args.tickets_per_phase:
        arguments += ['--tickets-per-phase', str(args.tickets_per_phase)]
    with (directory / 'server.log').open('w', encoding='utf-8') as log:
        child = subprocess.Popen(arguments, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT,
                                 creationflags=FLAGS, start_new_session=os.name != 'nt')
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        if child.poll() is not None:
            raise RuntimeError('Dashboard startup failed; inspect its server.log.')
        if CURRENT.exists():
            current = json.loads(CURRENT.read_text(encoding='utf-8'))
            if current['pid'] == child.pid:
                print('Load dashboard: ' + current['url'])
                print('Mode: ' + args.mode + '; VUs: ' + str(args.vus) + '; isolated database, current demo data untouched.')
                print('Evidence: ' + str(directory))
                return
        time.sleep(.1)
    stop_process({'pid': child.pid, 'birth': birth(child.pid)})
    raise RuntimeError('Dashboard readiness timed out.')


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, subprocess.TimeoutExpired) as error:
        raise SystemExit(str(error)) from None
