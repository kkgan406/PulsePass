"""Merge human fact reviews with observed real runs; never manufacture reviews."""
import json
import sys
from pathlib import Path

from metrics import score
from score_dry_run import strict_object

STRATEGIES = ('LLM_ONLY', 'SINGLE_ROUND', 'GROUNDED_AGENT')
FACT_FIELDS = ('correct_facts', 'incorrect_facts', 'missing_facts', 'unsupported_claims')


def merge_reviews(raw, truth, reviews):
    if not isinstance(truth, list) or not truth or not all(
            isinstance(t, dict) and t.get('fixture_owned') is True for t in truth):
        raise ValueError('independently verified fixture ownership required')
    by_id = {}
    pairs = set()
    for row in raw:
        rid = row.get('run_id')
        pair = (row.get('case_id'), row.get('strategy'))
        if (row.get('source') != 'REAL_DEEPSEEK' or not isinstance(rid, str) or not rid
                or rid in by_id or pair in pairs or pair[0] not in {f'R{i:02}' for i in range(1, 9)}
                or pair[1] not in STRATEGIES or type(row.get('attempted')) is not bool):
            raise ValueError('invalid or duplicate real run')
        by_id[rid] = row
        pairs.add(pair)
    indexed = {}
    for review in reviews:
        rid = review.get('run_id')
        row = by_id.get(rid)
        if (row is None or rid in indexed or not row['attempted']
                or review.get('case_id') != row['case_id']
                or review.get('strategy') != row['strategy']
                or review.get('review_status') != 'REVIEWED'
                or type(review.get('task_success')) is not bool
                or type(review.get('statistics_semantics_correct')) is not bool
                or not isinstance(review.get('basis'), str) or not review['basis'].strip()
                or any(not isinstance(review.get(k), list) or
                       not all(isinstance(x, str) and x.strip() for x in review[k]) for k in FACT_FIELDS)):
            raise ValueError('invalid review')
        indexed[rid] = review
    output = []
    for row in raw:
        review = indexed.get(row['run_id'])
        merged = dict(row)
        merged.update(independent_sql_facts=truth, review_status='PENDING_REVIEW',
                      task_success=None, correct_facts=None, incorrect_facts=None,
                      missing_facts=None, unsupported_claims=None,
                      statistics_semantics_correct=None, review_basis=None)
        if review:
            for key in (*FACT_FIELDS, 'review_status', 'task_success', 'statistics_semantics_correct'):
                merged[key] = review[key]
            merged['review_basis'] = review['basis']
        output.append(merged)
    return output, {'overall': score(output),
                    'by_strategy': {s: score([r for r in output if r['strategy'] == s]) for s in STRATEGIES}}


def load_json(path):
    return json.loads(path.read_text(encoding='utf-8'), object_pairs_hook=strict_object,
                      parse_constant=lambda _: (_ for _ in ()).throw(ValueError('nonfinite')))


def main(raw_path, truth_path, review_path, output_dir):
    raw = [json.loads(line, object_pairs_hook=strict_object) for line in raw_path.read_text(encoding='utf-8').splitlines() if line.strip()]
    rows, summary = merge_reviews(raw, load_json(truth_path), load_json(review_path))
    output_dir.mkdir(parents=True, exist_ok=True)
    (output_dir / 'reviewed-real.jsonl').write_text(''.join(json.dumps(r, ensure_ascii=False) + '\n' for r in rows), encoding='utf-8')
    (output_dir / 'metrics-real.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    if len(sys.argv) != 5:
        raise SystemExit('usage: real_review.py RAW_JSONL SQL_TRUTH_JSON REVIEWS_JSON OUTDIR')
    main(*(Path(x) for x in sys.argv[1:]))
