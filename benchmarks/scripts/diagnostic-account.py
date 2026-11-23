"""Provision or remove a read-only observer on the isolated perf MySQL only."""
import pathlib
import re
import secrets
import subprocess
import sys

root=pathlib.Path(__file__).resolve().parents[2]
file=root/'benchmarks/results/phase23/diagnostic-credentials.txt'
container='pulsepass-phase22-perf-mysql-1'
if len(sys.argv)!=2 or sys.argv[1] not in ('create','drop'):
 raise SystemExit('usage: python benchmarks/scripts/diagnostic-account.py create|drop')
if sys.argv[1]=='create':
 if file.exists(): raise SystemExit('credentials file exists; refusing to overwrite')
 name='pd'+secrets.token_hex(5); password=secrets.token_hex(20)
 sql=f"CREATE USER '{name}'@'%' IDENTIFIED BY '{password}'; GRANT SELECT ON performance_schema.* TO '{name}'@'%'; GRANT PROCESS ON *.* TO '{name}'@'%'; GRANT SELECT ON pulsepass_perf.* TO '{name}'@'%';"
else:
 name=file.read_text(encoding='utf8').splitlines()[0]
 if not re.fullmatch('pd[0-9a-f]{10}',name):raise SystemExit('unexpected account name')
 sql=f"DROP USER '{name}'@'%';"
subprocess.run(['docker','exec','-i',container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --batch --skip-column-names'],input=sql,text=True,capture_output=True,check=True)
if sys.argv[1]=='create':
 file.parent.mkdir(parents=True,exist_ok=True);file.write_text(name+'\n'+password+'\n',encoding='utf8')
else: file.unlink()
print('isolated perf diagnostic account '+('created' if sys.argv[1]=='create' else 'removed'))
