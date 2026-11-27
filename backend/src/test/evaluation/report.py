"""Report deterministic JUnit probes; never treats test elapsed as model latency."""
import csv, hashlib, json, sys
from pathlib import Path
from xml.etree import ElementTree as ET

FIELDS=['case_id','strategy','attempted','run_status','stop_reason','task_success','model_calls','tool_calls','expected_tools','observed_tools','required_facts','correct_facts','unsupported_claims','verified_findings','rejected_findings','input_tokens','output_tokens','total_tokens','usage_complete','elapsed_ms','failure_category','review_status']
def read_cases(path):
    data=path.read_bytes(); cases=json.loads(data); ids=[c['caseId'] for c in cases]
    if len(cases)!=24 or len(set(ids))!=24: raise ValueError('Expected 24 unique cases')
    return cases,hashlib.sha256(data).hexdigest()
def collect(cases,reports):
    tests={}
    for path in sorted(reports.glob('TEST-*.xml')):
        root=ET.parse(path).getroot()
        for t in root.findall('testcase'):
            key=(t.get('classname'),t.get('name'))
            if key in tests: raise ValueError('Duplicate Surefire testcase')
            tests[key]=t
    rows=[]
    for c in cases:
        t=tests.get((c['junitClass'],c['junitMethod']))
        if t is None: status='NOT_FOUND'; attempted='false'; success='N/A'; failure='missing_report'; elapsed='N/A'
        else:
            attempted='true'; elapsed=str(round(float(t.get('time','0'))*1000))
            if t.find('skipped') is not None: status='SKIPPED'; attempted='false'; success='N/A'; failure='skipped'
            elif t.find('failure') is not None: status='FAIL'; success='false'; failure='assertion'
            elif t.find('error') is not None: status='ERROR'; success='false'; failure='error'
            else: status='PASS'; success='true'; failure='N/A'
        rows.append(dict(case_id=c['caseId'],strategy='LOCAL_CONTRACT',attempted=attempted,run_status=status,stop_reason='N/A',task_success=success,model_calls='N/A',tool_calls='N/A',expected_tools=c['expectedTools'],observed_tools='N/A',required_facts='N/A',correct_facts='N/A',unsupported_claims='N/A',verified_findings='N/A',rejected_findings='N/A',input_tokens='N/A',output_tokens='N/A',total_tokens='N/A',usage_complete='N/A',elapsed_ms=elapsed,failure_category=failure,review_status='AUTOMATED_ASSERTIONS'))
    return rows
def task_success_rate(rows):
    # Every attempted task stays in the denominator; missing or pending success is not a success.
    attempted=[r for r in rows if r['attempted']=='true']
    return {'numerator':sum(r['task_success']=='true' for r in attempted),'denominator':len(attempted)}
def summarize(rows):
    attempted=[r for r in rows if r['attempted']=='true']
    applicable=[r for r in attempted if r['task_success'] in ('true','false')]
    return {'planned':len(rows),'attempted':len(attempted),'scored':len(applicable),'passed':sum(r['task_success']=='true' for r in applicable),'failed':sum(r['task_success']=='false' for r in applicable),'unscored':len(rows)-len(applicable)}
def main():
    if len(sys.argv)!=4: raise SystemExit('usage: report.py CASES REPORT_DIR OUTPUT_DIR')
    cases,digest=read_cases(Path(sys.argv[1]));rows=collect(cases,Path(sys.argv[2]));out=Path(sys.argv[3]);out.mkdir(parents=True,exist_ok=True)
    with (out/'results-local.csv').open('w',encoding='utf-8',newline='') as f:
        w=csv.DictWriter(f,fieldnames=FIELDS);w.writeheader();w.writerows(rows)
    (out/'results-local-summary.json').write_text(json.dumps({'case_sha256':digest,**summarize(rows)},indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'case_sha256':digest,**summarize(rows)}))
if __name__=='__main__':main()
