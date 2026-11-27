import json,tempfile,unittest
from pathlib import Path
from score_dry_run import run
class DryScoreTest(unittest.TestCase):
 def test_unstarted_and_unparseable_are_not_invented(self):
  root=Path(__file__).resolve().parents[1]/'resources'/'evaluation'; cases=json.loads((root/'real-cases.json').read_text(encoding='utf-8'));raw=[]
  for c in cases:
   for strategy in ('LLM_ONLY','SINGLE_ROUND','GROUNDED_AGENT'):
    raw.append({'case_id':c['caseId'],'strategy':strategy,'source':'LOCAL_STUB','attempted':False,'model_observations':[],'executed_calls':[],'evidence':[],'final_text':None,'grounding_status':None,'elapsed_ms':None,'verified_findings':None,'rejected_findings':None})
  raw[0]['attempted']=True;raw[0]['model_observations']=[{'status':'INVALID_RESPONSE','proposed':None,'usage':None,'elapsedMillis':1,'historyCallIds':[]}]
  with tempfile.TemporaryDirectory() as d:
   d=Path(d);truth=[]
   for i in range(3):truth.append({'from':f'2040-01-01T{12+i*2:02}:00:00Z','to':f'2040-01-01T{13+i*2:02}:00:00Z','total':2-i,'confirmed':2-i,'cancelled':0,'fixture_owned':True})
   (d/'truth.json').write_text(json.dumps(truth));(d/'raw.jsonl').write_text(''.join(json.dumps(x)+'\n' for x in raw));summary=run(root/'real-cases.json',root/'phase52r-rubric.json',d/'truth.json',d/'raw.jsonl',d/'out');rows=[json.loads(x) for x in (d/'out/results-dry-run.jsonl').read_text().splitlines()]
   self.assertEqual(1,summary['overall']['attempted']);self.assertEqual(0,summary['overall']['selection_applicable']);self.assertEqual(1,summary['overall']['task_success']['denominator']);self.assertIsNone(rows[0]['observed_tools']);self.assertIsNone(rows[0]['total_tokens']);self.assertIsNone(rows[1]['task_success']);self.assertIsNone(rows[1]['tool_elapsed_ms'])
if __name__=='__main__':unittest.main()
