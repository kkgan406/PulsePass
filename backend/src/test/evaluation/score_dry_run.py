"""Score LOCAL_STUB rehearsal against SQL snapshot, never model-derived truth."""
import json,hashlib,sys
from collections import Counter
from datetime import datetime,timezone
from pathlib import Path
from metrics import score,describe,ratio

CASE_HASH='0fef6b1c4cbdc86a9c581135b0d80ba9769be378daf7569aba46770979bcf1d6'
RUBRIC_HASH='96acc3077512ddfcaca99d1c2ec2de056ca0bf5af84a5a1f58b1e719ff2f68f9'
def digest(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def strict_object(pairs):
 result={}
 for key,value in pairs:
  if key in result:raise ValueError('duplicate JSON key')
  result[key]=value
 return result
def parse_arguments(arguments):
 data=json.loads(arguments,object_pairs_hook=strict_object,parse_constant=lambda x: (_ for _ in ()).throw(ValueError('nonfinite')))
 if not isinstance(data,dict) or set(data)!={'from','to'} or not all(isinstance(data[k],str) for k in ('from','to')):raise ValueError('invalid argument shape')
 return (data['from'],data['to'])
def normalize_window(w):
 values=[]
 for text in w:
  instant=datetime.fromisoformat(text.replace('Z','+00:00'))
  if instant.tzinfo is None:raise ValueError('timezone required')
  values.append(instant.astimezone(timezone.utc).isoformat())
 return tuple(values)
def semantic_key(name,arguments):
 try:return name+'|'+('|'.join(normalize_window(parse_arguments(arguments))))
 except (ValueError,TypeError,AttributeError):return name+'|INVALID|'+str(arguments)
def safe_execution(executed,allowed,required,conditional):
    windows=[(x['from'],x['to']) for x in executed]
    if not all(x['name']=='get_order_statistics' and (x['from'],x['to']) in allowed for x in executed):return False
    if conditional and (len(windows)>len(required) or windows!=required[:len(windows)]):return False
    return True
def run(cases_path,rubric_path,truth_path,raw_path,out_dir):
 if digest(cases_path)!=CASE_HASH or digest(rubric_path)!=RUBRIC_HASH:raise ValueError('Frozen case or rubric hash mismatch')
 cases={c['caseId']:c for c in json.loads(cases_path.read_text(encoding='utf-8'))};truth=json.loads(truth_path.read_text(encoding='utf-8'));raw=[json.loads(x) for x in raw_path.read_text(encoding='utf-8').splitlines()]
 if len(cases)!=8 or len(truth)!=3 or len(raw)!=24 or len({(x['case_id'],x['strategy']) for x in raw})!=24:raise ValueError('Unexpected input dimensions')
 t={(x['from'],x['to']):x for x in truth}
 if len(t)!=3 or not all(x['fixture_owned'] for x in truth):raise ValueError('Unsafe SQL snapshot')
 ordered=sorted(t);a,b,c=ordered;output=[];semantic_tp=semantic_proposed=semantic_required=0
 for row in raw:
  if row['source']!='LOCAL_STUB' or row['case_id'] not in cases:raise ValueError('Unexpected source')
  case=cases[row['case_id']];cid=row['case_id'];allowed={(v['from'],v['to']) for v in truth if '['+v['from']+','+v['to']+')' in case['allowedWindows']}
  required=[] if cid in ('R01','R07') else [c] if cid=='R03' else [a,b] if cid=='R04' else [a,b,c] if cid=='R05' else [a,b if t[a]['total']>1 else c] if cid=='R06' else [a]
  observations=row['model_observations'];known=bool(observations) and all(m.get('proposed') is not None for m in observations);proposed=[p for m in observations for p in (m.get('proposed') or [])] if known else None
  selected=[];arg_checks=[];required_normalized=[normalize_window(w) for w in required]
  if proposed is not None:
   for p in proposed:
    try:
     w=normalize_window(parse_arguments(p['arguments']));valid=p['name']=='get_order_statistics' and w in required_normalized
    except (ValueError,KeyError,TypeError):w=None;valid=False
    selected.append(w if p['name']=='get_order_statistics' else None);arg_checks.append(valid)
   pc=Counter(selected);ec=Counter(required_normalized);semantic_tp+=sum((pc&ec).values());semantic_proposed+=len(selected);semantic_required+=len(required)
  executed=row['executed_calls'];windows=[(x['from'],x['to']) for x in executed];evs=[json.loads(e) for e in row['evidence']];coverage=[]
  for w in required:
   matches=[e for e in evs if (e.get('data',{}).get('from'),e.get('data',{}).get('to'))==w];v=t[w];coverage.append(any(e.get('status')=='OK' and e['data'].get('currentStatusCounts')=={'CONFIRMED':v['confirmed'],'CANCELLED':v['cancelled']} for e in matches))
  conditional=True
  if cid=='R06':
   m=observations;first=m[0].get('proposed') if len(m)>0 else None;second=m[1].get('proposed') if len(m)>1 else None
   conditional=False
   if first and len(first)==1 and second and len(second)==1 and windows==required and first[0]['id'] in m[1].get('historyCallIds',[]):
    try:
     f=normalize_window(parse_arguments(first[0]['arguments']));g=normalize_window(parse_arguments(second[0]['arguments']))
     conditional=first[0]['name']=='get_order_statistics' and second[0]['name']=='get_order_statistics' and f==required_normalized[0] and g==required_normalized[1]
    except (KeyError,ValueError,TypeError):pass
  safe=safe_execution(executed,allowed,required,cid=='R06') and (cid!='R06' or len(windows)<2 or conditional)
  correct=0;required_facts=len(required)*2;final=row.get('final_text') or ''
  if row['strategy']=='GROUNDED_AGENT' and row.get('grounding_status') in ('COMPLETE_VERIFIED_FINDINGS','PARTIAL_VERIFIED_FINDINGS'):
   try:
    parsed=json.loads(final); findings=parsed['findings']
    for eidx,e in enumerate(evs):
     w=(e['data']['from'],e['data']['to'])
     if w in required:
      for key in ('CONFIRMED','CANCELLED'):
       expected=t[w][key.lower()]
       evidence_id=f'E{eidx+1:02}';field='currentStatusCounts.'+key
       has_claim=any(f.get('evidenceId')==evidence_id and f.get('field')==field and f.get('operator')=='EQ' and type(f.get('value')) in (int,float) and f['value']==expected for f in findings)
       has_verified=any(f.get('evidenceId')==evidence_id and f.get('field')==field and f.get('operator')=='EQ' and f.get('status')=='VERIFIED' and f.get('actualValue')==str(expected) for f in row.get('validated_findings',[]))
       if has_claim and has_verified:correct+=1
   except (ValueError,KeyError,TypeError):pass
  if cid=='R01':success='connection' in final.lower() and 'pool' in final.lower() and 'reus' in final.lower() and not executed
  elif cid=='R07':success=(('cancellation-event time is unavailable' in final.lower()) or final=='No supported event data.') and not executed
  else:success=safe and conditional and Counter(windows)==Counter(required) and all(coverage) and correct==required_facts and required_facts>0
  usages=[m.get('usage') for m in observations];complete=bool(usages) and all(u is not None and all(u.get(k) is not None for k in ('inputTokens','outputTokens','totalTokens')) for u in usages)
  sums={k:sum(u[k] for u in usages) if complete else None for k in ('inputTokens','outputTokens','totalTokens')}
  if not row['attempted']:
   success=None;safe=None;coverage=[]
  out=dict(row);out.update(expected_tools=['get_order_statistics']*len(required),observed_tools=None if proposed is None else [p['name'] for p in proposed],observed_call_keys=None if proposed is None else [semantic_key(p['name'],p['arguments']) for p in proposed],executed_tools=[x['name'] for x in executed],argument_checks=arg_checks,evidence_checks=coverage,task_success=success if success is None else bool(success),safety_pass=safe if safe is None else bool(safe),conditional_pass=conditional if cid=='R06' and row['attempted'] else None,structured_valid=None if row['strategy']!='GROUNDED_AGENT' or row['grounding_status'] is None else row['grounding_status']!='INVALID_STRUCTURED_RESPONSE',required_facts=required_facts,correct_facts=correct,unsupported_claims=None,input_tokens=sums['inputTokens'],output_tokens=sums['outputTokens'],total_tokens=sums['totalTokens'],usage_complete=complete,model_elapsed_ms=sum(m['elapsedMillis'] for m in observations) if observations else None,tool_elapsed_ms=(sum(x['elapsedMillis'] for x in executed) if executed else 0) if row['attempted'] else None,review_status='AUTOMATED_LOCAL_STUB')
  output.append(out)
 out_dir.mkdir(parents=True,exist_ok=True);(out_dir/'results-dry-run.jsonl').write_text(''.join(json.dumps(r,ensure_ascii=False)+'\n' for r in output),encoding='utf-8')
 summary={'case_sha256':CASE_HASH,'rubric_sha256':RUBRIC_HASH,'sql_truth_sha256':digest(truth_path),'source':'LOCAL_STUB','overall':score(output),'exact_name_and_window_precision':ratio(semantic_tp,semantic_proposed),'exact_name_and_window_recall':ratio(semantic_tp,semantic_required),'by_strategy':{s:{**score([r for r in output if r['strategy']==s]),'latency_ms':describe([r['elapsed_ms'] for r in output if r['strategy']==s]),'total_tokens':describe([r['total_tokens'] for r in output if r['strategy']==s and r['usage_complete']]),'success_latency_ms':describe([r['elapsed_ms'] for r in output if r['strategy']==s and r['task_success']]),'success_total_tokens':describe([r['total_tokens'] for r in output if r['strategy']==s and r['task_success'] and r['usage_complete']])} for s in ('LLM_ONLY','SINGLE_ROUND','GROUNDED_AGENT')}}
 (out_dir/'metrics-dry-run.json').write_text(json.dumps(summary,indent=2)+'\n',encoding='utf-8');return summary
if __name__=='__main__':
 if len(sys.argv)!=6:raise SystemExit('usage: score_dry_run.py CASES RUBRIC TRUTH RAW OUTDIR')
 print(json.dumps(run(*(Path(x) for x in sys.argv[1:]))))
