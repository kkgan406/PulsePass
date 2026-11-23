"""Run interleaved pool-size experiments against the isolated perf project."""
import datetime as dt
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import time
import urllib.request

ROOT=Path(__file__).resolve().parents[2]
os.chdir(ROOT)
os.environ['PERF_RESULTS_DIR']='benchmarks/results/phase24'
out=ROOT/os.environ['PERF_RESULTS_DIR'];out.mkdir(parents=True,exist_ok=True)
if (out/'schedule.json').exists():raise SystemExit('Existing schedule: refusing overwrite')
spec=importlib.util.spec_from_file_location('observer',ROOT/'benchmarks/scripts/observe.py')
observer=importlib.util.module_from_spec(spec);spec.loader.exec_module(observer)
base=['docker','compose','--env-file','.env','-f','infra/compose.perf.yaml','-f','infra/compose.perf-diagnostics.yaml']
override=base+['-f','infra/compose.perf-pool.yaml']
plan=[10,5,20,20,10,5,5,20,10]

def utc():return dt.datetime.now(dt.timezone.utc).isoformat()
def metric(name):
 with urllib.request.urlopen('http://127.0.0.1:8081/actuator/metrics/'+name,timeout=2) as r:
  return json.load(r)['measurements'][0]['value']
def ready(target):
 until=time.monotonic()+90;err=None
 while time.monotonic()<until:
  try:
   with urllib.request.urlopen('http://127.0.0.1:8081/actuator/health',timeout=2) as r:health=json.load(r)['status']
   maximum=metric('hikaricp.connections.max')
   if health=='UP' and maximum==target:return maximum
   err=f'health={health} max={maximum}'
  except Exception as e:err=str(e)
  time.sleep(1)
 raise RuntimeError(f'app not ready for size {target}: {err}')
def inspect():
 r=subprocess.run(['docker','inspect','--format','{{.Id}}|{{.State.StartedAt}}|{{.RestartCount}}|{{.State.OOMKilled}}','pulsepass-phase22-perf-app-1'],capture_output=True,text=True,check=True)
 return r.stdout.strip()
def save(data): (out/'schedule.json').write_text(json.dumps(data,indent=2),encoding='utf8')
records=[];last_id=None; ok=False
try:
 for index,pool in enumerate(plan,1):
  os.environ['PERF_HIKARI_MAX']=str(pool)
  subprocess.run(override+['up','-d','--no-deps','--force-recreate','app'],check=True)
  actual=ready(pool);instance=inspect()
  if instance.split('|')[0]==last_id:raise RuntimeError('application was not recreated')
  last_id=instance.split('|')[0]
  group={'group':index,'pool':pool,'observed_max':actual,'container':instance,'verified_utc':utc(),'runs':[]}
  records.append(group);save(records)
  print(f'GROUP {index} pool={pool} verified={actual} container={instance}',flush=True)
  warm=f'g{index:02}-p{pool}-warm';observer.run(warm,10,20);group['runs'].append({'name':warm,'phase':'warmup','vus':10,'iterations':20});save(records)
  if metric('hikaricp.connections.max')!=pool:raise RuntimeError('pool changed after warmup')
  vu_order=[50,100] if index%2 else [100,50]
  for vu in vu_order:
   if metric('hikaricp.connections.max')!=pool:raise RuntimeError('pool changed before run')
   name=f'g{index:02}-p{pool}-v{vu}';observer.run(name,vu,1000//vu);group['runs'].append({'name':name,'phase':'measurement','vus':vu,'iterations':1000//vu});save(records)
 ok=True
finally:
 # Restore unmodified perf baseline while keeping metrics local for verification.
 try:
  os.environ.pop('PERF_HIKARI_MAX',None)
  subprocess.run(base+['up','-d','--no-deps','--force-recreate','app'],check=True)
  restored={'time_utc':utc(),'observed_max':ready(10),'container':inspect(),'requested':'base default'}
  (out/'restoration.json').write_text(json.dumps(restored,indent=2),encoding='utf8')
  print('RESTORED',json.dumps(restored),flush=True)
 except Exception as e:
  (out/'restore-error.txt').write_text(str(e),encoding='utf8');print('RESTORE FAILED',e,flush=True);raise
if not ok:raise SystemExit('experiment incomplete')
