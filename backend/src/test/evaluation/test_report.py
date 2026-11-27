import unittest
from report import summarize, task_success_rate
class DenominatorTest(unittest.TestCase):
 def test_failures_are_not_dropped_and_na_not_counted_success(self):
  rows=[{'attempted':'true','task_success':'true'},{'attempted':'true','task_success':'false'},{'attempted':'false','task_success':'N/A'},{'attempted':'true','task_success':'N/A'}]
  self.assertEqual({'numerator':1,'denominator':3},task_success_rate(rows))
  self.assertEqual({'planned':4,'attempted':3,'scored':2,'passed':1,'failed':1,'unscored':2},summarize(rows))
if __name__=='__main__':unittest.main()
