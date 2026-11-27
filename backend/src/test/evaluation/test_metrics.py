import unittest
from metrics import score, describe
from score_dry_run import safe_execution, semantic_key, parse_arguments
class MetricsTest(unittest.TestCase):
 def test_failed_and_unavailable_calls_are_never_dropped_or_invented(self):
  rows=[{'attempted':True,'task_success':True,'observed_tools':['A','A'],'observed_call_keys':['A|window1','A|window1'],'executed_tools':['A','A'],'expected_tools':['A','B'],'argument_checks':[True,False,None],'evidence_checks':[True,False],'safety_pass':True}, {'attempted':True,'task_success':False,'observed_tools':None,'expected_tools':['A'],'structured_valid':False,'safety_pass':True}, {'attempted':False,'task_success':True}]
  result=score(rows);self.assertEqual((1,2),(result['task_success']['numerator'],result['task_success']['denominator']));self.assertEqual((1,2),(result['tool_precision']['numerator'],result['tool_precision']['denominator']));self.assertEqual((1,2),(result['tool_recall']['numerator'],result['tool_recall']['denominator']));self.assertEqual(1,result['selection_applicable']);self.assertEqual(1,result['duplicate_tool_calls']);self.assertEqual(0,score([{'attempted':True,'observed_tools':['A','A'],'expected_tools':['A','A'],'observed_call_keys':['A|window1','A|window2']}])['duplicate_tool_calls']);self.assertEqual((1,2),(result['unnecessary_tool_rate']['numerator'],result['unnecessary_tool_rate']['denominator']));self.assertEqual((1,2),(result['argument_accuracy']['numerator'],result['argument_accuracy']['denominator']));self.assertEqual((0,1),(result['structured_validity']['numerator'],result['structured_validity']['denominator']))
 def test_conditional_safety_and_semantic_duplicates(self):
  a=('2040-01-01T12:00:00Z','2040-01-01T13:00:00Z');b=('2040-01-01T14:00:00Z','2040-01-01T15:00:00Z')
  early={'name':'get_order_statistics','from':b[0],'to':b[1]};self.assertFalse(safe_execution([early],{a,b},[a,b],True))
  with self.assertRaises(ValueError):parse_arguments('{"from":"bad","from":"good","to":"x"}')
  x=semantic_key('get_order_statistics','{"from":"2040-01-01T12:00:00Z","to":"2040-01-01T13:00:00Z"}');y=semantic_key('get_order_statistics','{"to":"2040-01-01T13:00:00.000Z","from":"2040-01-01T12:00:00.000Z"}');self.assertEqual(x,y)
 def test_empty_and_samples_do_not_fabricate_zero(self):
  self.assertEqual(1,score([{'attempted':True,'task_success':None}])['task_success']['pending']);self.assertIsNone(score([{'attempted':True,'task_success':None}])['task_success']['value']);self.assertIsNone(score([])['task_success']['value']);self.assertEqual({'samples':2,'mean':2,'median':2,'min':1,'max':3},describe([1,None,3]));self.assertIsNone(describe([None])['mean'])
if __name__=='__main__':unittest.main()
