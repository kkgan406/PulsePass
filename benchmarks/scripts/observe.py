"""Repeat isolated closed-loop purchase runs with timestamped read-only sampling.

Run from the project root with PERF_DB_URL, PERF_DB_USERNAME, PERF_DB_PASSWORD,
MYSQL_CONNECTOR_JAR and JAVA_HOME set. Results include local IDs and are ignored.
"""
import datetime as dt
import json
import os
from pathlib import Path
import subprocess
import threading
import time
import urllib.request

ROOT=Path(__file__).resolve().parents[2]
os.chdir(ROOT)
OUT=ROOT/os.getenv('PERF_RESULTS_DIR','benchmarks/results/phase23')
OUT.mkdir(parents=True,exist_ok=True)
JAVA=Path(os.environ['JAVA_HOME'])/'bin/java.exe'
JAVAC=Path(os.environ['JAVA_HOME'])/'bin/javac.exe'
CP=str(OUT/'classes')+';'+os.environ['MYSQL_CONNECTOR_JAR']
(OUT/'classes').mkdir(exist_ok=True)
subprocess.run([str(JAVAC),'-encoding','UTF-8','-d',str(OUT/'classes'),'benchmarks/scripts/PerfData.java','benchmarks/scripts/PerfMysqlSampler.java'],check=True)
diag=Path(os.getenv('PERF_DIAG_CREDENTIALS',str(ROOT/'benchmarks/results/phase23/diagnostic-credentials.txt'))).read_text().splitlines()
os.environ['PERF_DIAG_USERNAME'],os.environ['PERF_DIAG_PASSWORD']=diag[:2]

def now(): return dt.datetime.now(dt.timezone.utc).isoformat()
def sample_http(stop,path):
 names=['hikaricp.connections.active','hikaricp.connections.idle','hikaricp.connections.pending','hikaricp.connections.max','hikaricp.connections.acquire','hikaricp.connections.timeout','jvm.memory.used?tag=area:heap','jvm.gc.pause','process.cpu.usage']
 with path.open('w',encoding='utf8') as f:
  while not stop.is_set():
   start=now(); data={}
   for name in names:
    try:
     with urllib.request.urlopen('http://127.0.0.1:8081/actuator/metrics/'+name,timeout=1.5) as response:
      data[name]=json.load(response).get('measurements',[])
    except Exception as e: data[name]={'error':str(e)}
   f.write(json.dumps({'start_utc':start,'end_utc':now(),'metrics':data})+'\n');f.flush()
   stop.wait(0.5)
def sample_docker(stop,path,k6):
 with path.open('w',encoding='utf8') as f:
  while not stop.is_set():
   for name in ['pulsepass-phase22-perf-app-1','pulsepass-phase22-perf-mysql-1',k6]:
    try:
     r=subprocess.run(['docker','stats','--no-stream','--format','{{json .}}',name],capture_output=True,text=True,timeout=8)
     f.write(json.dumps({'time_utc':now(),'name':name,'exit':r.returncode,'data':r.stdout.strip(),'error':r.stderr.strip()})+'\n');f.flush()
    except Exception as e:
     f.write(json.dumps({'time_utc':now(),'name':name,'error':str(e)})+'\n');f.flush()
   stop.wait(0.5)
def count(m,name): return int(m.get(name,{}).get('values',{}).get('count',0))
def run(name,vu,it):
 path=OUT/name
 if path.exists(): raise RuntimeError('refusing to overwrite '+str(path))
 path.mkdir(); n=vu*it
 prep=subprocess.run([str(JAVA),'-cp',CP,'PerfData','prepare',str(path),str(n),str(n+200)],capture_output=True,text=True)
 (path/'prepare.log').write_text(prep.stdout+prep.stderr,encoding='utf8')
 print(name,prep.stdout.strip(),flush=True)
 if prep.returncode: raise RuntimeError('prepare failed')
 stopfile=path/'mysql.stop'; monitor=subprocess.Popen([str(JAVA),'-cp',CP,'PerfMysqlSampler',str(path/'mysql.tsv'),str(stopfile)],stdout=subprocess.DEVNULL,stderr=(path/'mysql-error.log').open('w'))
 # Wait for first complete MySQL sample, bounded; do not load on failed setup.
 deadline=time.monotonic()+20
 while time.monotonic()<deadline:
  if monitor.poll() is not None: raise RuntimeError('MySQL sampler failed: '+(path/'mysql-error.log').read_text())
  if (path/'mysql.tsv').exists() and '\tSAMPLE\t' in (path/'mysql.tsv').read_text(encoding='utf8'): break
  time.sleep(.1)
 else: stopfile.touch(); raise RuntimeError('MySQL sampler did not become ready')
 flag=threading.Event();container='pulsepass-p23-'+name
 ht=threading.Thread(target=sample_http,args=(flag,path/'actuator.jsonl'),daemon=True);ds=threading.Thread(target=sample_docker,args=(flag,path/'docker.jsonl',container),daemon=True)
 ht.start();ds.start();time.sleep(1)
 cmd=['docker','run','--rm','--name',container,'--network','pulsepass-phase22-perf_default','-v',str(ROOT/'benchmarks/k6')+':/scripts:ro','-v',str(path)+':/results','-e','DATA_FILE=/results/data.json','-e','BASE_URL=http://app:8080','-e','VUS='+str(vu),'-e','ITERATIONS='+str(it),'-e','MODE=load','grafana/k6:1.3.0','run','/scripts/purchase.js']
 start=now()
 try:
  with (path/'k6.log').open('w',encoding='utf8') as f: p=subprocess.run(cmd,stdout=f,stderr=subprocess.STDOUT,timeout=210)
  k6exit=p.returncode
 finally:
  end=now();flag.set();stopfile.touch();ht.join(15);ds.join(20);monitor.wait(timeout=20)
 meta={'start_utc':start,'end_utc':end,'vu':vu,'iterations_per_vu':it,'planned_requests':n,'k6_exit':k6exit,'mysql_sampler_exit':monitor.returncode,'git_head':subprocess.check_output(['git','rev-parse','--short','HEAD'],text=True).strip(),'monitor_interval_seconds':0.5}
 (path/'meta.json').write_text(json.dumps(meta,indent=2),encoding='utf8')
 summary=path/'summary.json'
 if not summary.exists(): raise RuntimeError('no summary, retain run for audit')
 m=json.loads(summary.read_text(encoding='utf-8-sig'))['metrics'];success=count(m,'purchase_success');unknown=sum(count(m,'purchase_'+x) for x in ['timeout','network_error','http_5xx','unexpected']); classified=sum(count(m,'purchase_'+x) for x in ['success','sold_out','duplicate','other_business','http_5xx','network_error','timeout','unexpected'])
 audit=subprocess.run([str(JAVA),'-cp',CP,'PerfData','audit',str(path),str(success),str(unknown)],capture_output=True,text=True)
 print(name,'k6=',k6exit,'audit=',audit.returncode,audit.stdout.strip(),flush=True)
 if k6exit or monitor.returncode or audit.returncode or '\tERROR\t' in (path/'mysql.tsv').read_text(encoding='utf8') or count(m,'http_reqs')!=n or classified!=n or success!=n: raise RuntimeError('failed round; stop before further load')

if __name__=='__main__':
 import sys
 if len(sys.argv)==4: run(sys.argv[1],int(sys.argv[2]),int(sys.argv[3]))
 else: raise SystemExit('usage: python observe.py <unique-name> <vus> <iterations-per-vu>')
