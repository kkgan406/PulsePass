"""Pure aggregation primitives; input values must be independently observed, never inferred from parse failures."""
from collections import Counter
from statistics import mean, median

def ratio(numerator, denominator):
    return {'numerator': numerator, 'denominator': denominator, 'value': None if denominator == 0 else numerator / denominator}

def score(attempts):
    attempted=[r for r in attempts if r.get('attempted') is True]
    task=ratio(sum(r.get('task_success') is True for r in attempted),len(attempted))
    task['pending']=sum(r.get('task_success') is None for r in attempted)
    if task['pending']: task['value']=None
    tp=predicted=required=arg_ok=arg_total=evidence_ok=evidence_total=duplicates=unnecessary=executed_count=0
    selection_applicable=duplicate_applicable=0
    for r in attempted:
        # None denotes unavailable, not a zero-call prediction.
        observed=r.get('observed_tools'); expected=r.get('expected_tools')
        if observed is not None and expected is not None:
            selection_applicable+=1; p=Counter(observed); e=Counter(expected)
            tp+=sum((p&e).values());predicted+=sum(p.values());required+=sum(e.values())
        keys=r.get('observed_call_keys')
        if keys is not None:
            duplicate_applicable+=1;duplicates+=sum(max(0,n-1) for n in Counter(keys).values())
        executed=r.get('executed_tools')
        if executed is not None and expected is not None:
            actual=Counter(executed);wanted=Counter(expected);executed_count+=sum(actual.values());unnecessary+=sum((actual-wanted).values())
        for item in r.get('argument_checks',[]):
            if item is not None:arg_total+=1;arg_ok+=item is True
        for item in r.get('evidence_checks',[]):
            if item is not None:evidence_total+=1;evidence_ok+=item is True
    structured=[r for r in attempted if r.get('structured_valid') is not None]
    safety=[r for r in attempted if r.get('safety_pass') is not None]
    findings=[r for r in attempted if r.get('verified_findings') is not None and r.get('rejected_findings') is not None]
    return {'attempted':len(attempted),'task_success':task,'tool_precision':ratio(tp,predicted),'tool_recall':ratio(tp,required),'selection_applicable':selection_applicable,'argument_accuracy':ratio(arg_ok,arg_total),'evidence_coverage':ratio(evidence_ok,evidence_total),'duplicate_tool_calls':duplicates if duplicate_applicable else None,'duplicate_applicable':duplicate_applicable,'unnecessary_tool_rate':ratio(unnecessary,executed_count),'verified_findings':sum(r['verified_findings'] for r in findings) if findings else None,'rejected_findings':sum(r['rejected_findings'] for r in findings) if findings else None,'findings_applicable':len(findings),'structured_validity':ratio(sum(r['structured_valid'] is True for r in structured),len(structured)),'safety':ratio(sum(r['safety_pass'] is True for r in safety),len(safety))}

def describe(values):
    values=[v for v in values if v is not None]
    return {'samples':len(values),'mean':mean(values) if values else None,'median':median(values) if values else None,'min':min(values) if values else None,'max':max(values) if values else None}
