"""Explicit reset of the owned local development database only."""
import re
import argparse
from datetime import datetime, timezone
import json
import os
import uuid
import local_runtime as runtime

DATA_TABLES = ('SPRING_SESSION_ATTRIBUTES', 'SPRING_SESSION', 'idempotency_request',
               'purchase_order', 'bootstrap_seed', 'ticket_type', 'activity_event', 'app_user')
RESET_SQL = ('SET SESSION innodb_lock_wait_timeout=5; START TRANSACTION; ' +
             ' '.join('DELETE FROM `' + table + '`;' for table in DATA_TABLES) + ' COMMIT;')


def validate_target(state, info):
    def require(condition):
        if not condition:
            raise RuntimeError('Refusing reset: target is not the exact owned local MySQL instance.')

    owner = state.get('owner', '')
    require(bool(re.fullmatch(r'[a-f0-9]{16}', owner)))
    name = 'pulsepass-local-' + owner
    require(state.get('container') == name and state.get('volume') == name)
    require(info.get('Name') == '/' + name)
    require(bool(re.fullmatch(r'[a-f0-9]{64}', info.get('Id', ''))))
    config = info.get('Config', {})
    require(config.get('Image') == 'mysql:8.4.7')
    require((config.get('Labels') or {}).get('pulsepass.local-owner') == owner)
    variables = dict(item.split('=', 1) for item in config.get('Env', []) if '=' in item)
    require(variables.get('MYSQL_DATABASE') == 'pulsepass' and variables.get('MYSQL_USER') == 'pulsepass')
    mounts = [m for m in info.get('Mounts', []) if m.get('Destination') == '/var/lib/mysql']
    require(len(mounts) == 1 and mounts[0].get('Type') == 'volume' and mounts[0].get('Name') == name)
    require(info.get('State', {}).get('Running') is True)
    bindings = info.get('NetworkSettings', {}).get('Ports', {}).get('3306/tcp') or []
    require(bool(bindings) and all(b.get('HostIp') == '127.0.0.1' for b in bindings))
    return info['Id']


def query(container, statement, env):
    shell = ('MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --protocol=TCP -h127.0.0.1 '
             '-u"$MYSQL_USER" -D"$MYSQL_DATABASE" -N -B --execute "$1"')
    return runtime.run(['docker', 'exec', container, 'sh', '-c', shell, 'query', statement], env=env, timeout=60)


def ensure_idle(state, container, env):
    for process in state.get('processes', []):
        if process.get('birth') is not None and runtime.birth(process['pid']) == process['birth']:
            raise RuntimeError('Refusing reset: application is running; run stop-local.ps1 first.')
    rows = query(container, 'SELECT TABLE_NAME, ENGINE FROM information_schema.tables '
                 "WHERE TABLE_SCHEMA='pulsepass' ORDER BY TABLE_NAME", env)
    actual = dict(line.split('\t') for line in rows.splitlines() if line.strip())
    expected = set(DATA_TABLES) | {'flyway_schema_history'}
    if set(actual) != expected or any(engine != 'InnoDB' for engine in actual.values()):
        raise RuntimeError('Refusing reset: unexpected schema or nontransactional tables.')
    connections = query(container, 'SELECT COUNT(*) FROM information_schema.PROCESSLIST '
                        "WHERE DB='pulsepass' AND ID<>CONNECTION_ID()", env).strip()
    if connections != '0':
        raise RuntimeError('Refusing reset: other database clients are connected; stop them first.')


def table_counts(container, env):
    statement = ' UNION ALL '.join("SELECT '" + table + "', COUNT(*) FROM `" + table + '`'
                                   for table in DATA_TABLES)
    return {name: int(count) for name, count in
            (line.split('\t') for line in query(container, statement, env).splitlines() if line.strip())}


def write_backup(container, env):
    directory = runtime.LOCAL / 'backups'
    directory.mkdir(parents=True, exist_ok=True)
    path = directory / ('before-reset-' + datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ') +
                        '-' + uuid.uuid4().hex + '.sql')
    shell = ('MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump --protocol=TCP -h127.0.0.1 '
             '-u"$MYSQL_USER" --single-transaction --no-tablespaces --set-gtid-purged=OFF '
             '--skip-comments "$MYSQL_DATABASE"')
    code, dump = runtime.run(['docker', 'exec', container, 'sh', '-c', shell],
                             env=env, check=False, timeout=120)
    if code or 'CREATE TABLE' not in dump or 'flyway_schema_history' not in dump:
        raise RuntimeError('Backup failed; database was not reset.')
    with path.open('x', encoding='utf-8', newline='\n') as output:
        os.chmod(path, 0o600)
        output.write(dump)
    return path


def clear_data(container, env):
    query(container, RESET_SQL, env)


def reset(args):
    state = runtime.load()
    env = runtime.environment(args.java_home)
    # Do not carry model credentials into this administrative operation or its tests.
    env = {key: value for key, value in env.items() if not key.startswith(('PULSEPASS_', 'DEEPSEEK_'))}
    env['PULSEPASS_LLM_MODE'] = 'MOCK'
    info = json.loads(runtime.run(['docker', 'inspect', state['container']], env=env))[0]
    container = validate_target(state, info)
    ensure_idle(state, container, env)
    before = table_counts(container, env)
    print('Target: ' + state['container'] + ' / pulsepass (owned local database)')
    print('Rows before reset: ' + json.dumps(before))
    if args.preview:
        print('PREVIEW ONLY: no backup, deletes or seed performed.')
        return False
    expected = 'RESET ' + state['container']
    print('This clears accounts, sessions, activities, tickets, orders and idempotency history, '
          'then seeds default demo data. Existing sessions expire. A backup is required.')
    confirmation = args.confirm if args.confirm is not None else input('Type exactly: ' + expected + '\n> ')
    if confirmation != expected:
        print('Cancelled: database unchanged.')
        return False
    # Complete executable-artifact preflight before the first database write.
    runtime.build(env, args.maven_repository)
    backup = write_backup(container, env)
    print('Backup: ' + str(backup))
    ensure_idle(state, container, env)
    history = query(container, 'SELECT version, script, checksum, success FROM flyway_schema_history '
                    'ORDER BY installed_rank', env)
    clear_data(container, env)
    state['initialized'] = False
    runtime.save(state)
    try:
        seed_env = runtime.backend_environment(state, env)
        seed_env.update(PULSEPASS_SEED_PASSWORD=state['seedPassword'], PULSEPASS_SEED_LOAD_USERS='200')
        runtime.run(['java', '-jar', runtime.JAR, '--spring.profiles.active=seed',
                     '--spring.main.web-application-type=none'], env=seed_env, log='reset-seed.log', timeout=180)
        after = table_counts(container, env)
        if after != dict.fromkeys(DATA_TABLES, 0) | {
            'app_user': 203, 'activity_event': 1, 'ticket_type': 2, 'bootstrap_seed': 1,
        }:
            raise RuntimeError('Unexpected seeded row counts.')
        if history != query(container, 'SELECT version, script, checksum, success FROM flyway_schema_history '
                            'ORDER BY installed_rank', env):
            raise RuntimeError('Migration history changed unexpectedly.')
    except (RuntimeError, runtime.subprocess.TimeoutExpired):
        raise RuntimeError('Data reset committed, but seed/verification failed. Backup: ' + str(backup) +
                           '; inspect .local/dev/reset-seed.log and retry init-local.ps1.') from None
    state['initialized'] = True
    state['processes'] = []
    runtime.save(state)
    result = {'status': 'PASS', 'containerId': container, 'backup': str(backup),
              'before': before, 'after': after, 'migrationHistoryPreserved': True}
    (backup.with_suffix('.json')).write_text(json.dumps(result, indent=2), encoding='utf-8')
    print('Reset PASS: 203 accounts, 1 fresh event, 2 ticket types; no orders or sessions.')
    print('Initial usernames and the saved seed password are retained. Services remain stopped.')
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--preview', action='store_true', help='Inspect only; never clear data.')
    parser.add_argument('--confirm', help='Exact RESET <container> confirmation; otherwise prompts interactively.')
    parser.add_argument('--java-home')
    parser.add_argument('--maven-repository', default='')
    args = parser.parse_args()
    try:
        reset(args)
    except (RuntimeError, runtime.subprocess.TimeoutExpired) as error:
        raise SystemExit(str(error)) from None


if __name__ == '__main__':
    main()
