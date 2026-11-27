import unittest

from real_review import merge_reviews


class RealReviewTest(unittest.TestCase):
    def setUp(self):
        self.raw = [{'case_id': 'R02', 'strategy': 'LLM_ONLY', 'source': 'REAL_DEEPSEEK',
                     'attempted': True, 'final_text': 'No evidence', 'run_id': 'r1'}]
        self.truth = [{'from': 'a', 'to': 'b', 'total': 2, 'confirmed': 2,
                       'cancelled': 0, 'fixture_owned': True}]

    def test_pending_is_not_a_failure_or_a_score(self):
        rows, summary = merge_reviews(self.raw, self.truth, [])
        self.assertIsNone(rows[0]['task_success'])
        self.assertEqual('PENDING_REVIEW', rows[0]['review_status'])
        self.assertIsNone(summary['overall']['task_success']['value'])

    def test_review_is_bound_to_raw_and_preserves_facts(self):
        review = {'run_id': 'r1', 'case_id': 'R02', 'strategy': 'LLM_ONLY',
                  'review_status': 'REVIEWED', 'task_success': False,
                  'correct_facts': [], 'incorrect_facts': [], 'missing_facts': ['A'],
                  'unsupported_claims': [], 'statistics_semantics_correct': True,
                  'basis': 'independent SQL and final answer'}
        rows, summary = merge_reviews(self.raw, self.truth, [review])
        self.assertEqual(['A'], rows[0]['missing_facts'])
        self.assertEqual(0, summary['overall']['task_success']['value'])
        review['case_id'] = 'R03'
        with self.assertRaises(ValueError):
            merge_reviews(self.raw, self.truth, [review])

    def test_rejects_duplicates_and_unowned_truth(self):
        with self.assertRaises(ValueError):
            merge_reviews(self.raw * 2, self.truth, [])
        self.truth[0]['fixture_owned'] = False
        with self.assertRaises(ValueError):
            merge_reviews(self.raw, self.truth, [])


if __name__ == '__main__':
    unittest.main()
