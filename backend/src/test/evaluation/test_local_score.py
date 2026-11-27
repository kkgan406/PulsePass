import json,tempfile,unittest
from pathlib import Path
from score_local_tasks import run
class LocalScoreTest(unittest.TestCase):
 def test_unstarted_and_failed_are_distinct_and_usage_not_zero(self):
  root=Path(__file__).resolve().parents[1]/'resources'/'evaluation';cases=json.loads((root/'local-tasks-v1.json').read_text());rows=[]
  for c in cases:rows.append({'case_id':c['caseId'],'category':c['category'],'strategy':'GROUNDED_AGENT','source':'LOCAL_STUB','attempted':False,'run_status':'NOT_RUN','stop_reason':None,'model_calls':0,'tool_calls':0,'model_observations':[],'executed_calls':[],'evidence':[],'grounding_status':None,'validated_findings':[],'final_text':None,'elapsed_ms':None,'failure_category':None})
  rows[0]['attempted']=True;rows[0]['run_status']='MODEL_ERROR';rows[0]['stop_reason']='MODEL_ERROR';rows[0]['model_observations']=[{'proposed':None,'usage':None,'elapsedMillis':1}]
  truth=[]
  for i in range(3):truth.append({'from':f'2040-01-01T{12+i*2:02}:00:00Z','to':f'2040-01-01T{13+i*2:02}:00:00Z','total':2-i,'confirmed':2-i,'cancelled':0,'fixture_owned':True})
  with tempfile.TemporaryDirectory() as d:
   d=Path(d);(d/'truth.json').write_text(json.dumps(truth));(d/'raw.jsonl').write_text(''.join(json.dumps(x)+'\n' for x in rows));summary=run(root/'local-tasks-v1.json',d/'truth.json',d/'raw.jsonl',d/'out');scored=[json.loads(x) for x in (d/'out/results-local-tasks.jsonl').read_text().splitlines()]
   self.assertEqual(1,summary['target_pass']['denominator']);self.assertEqual(0,summary['target_pass']['numerator']);self.assertFalse(scored[0]['business_success']);self.assertIsNone(scored[0]['observed_tools']);self.assertIsNone(scored[0]['total_tokens']);self.assertIsNone(scored[1]['business_success']);self.assertIsNone(scored[1]['test_target_pass']);self.assertIsNone(scored[1]['tool_elapsed_ms'])
if __name__=='__main__':unittest.main()
