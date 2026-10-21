"""Summarize a newman JSON report: totals, failures grouped by case, and the first failing items with response bodies.
Usage: python -I summ.py <report.json> [max-detail]"""
import json, sys, re, collections
rep = json.load(open(sys.argv[1], encoding='utf-8'))
mx = int(sys.argv[2]) if len(sys.argv) > 2 else 40
run = rep['run']; st = run['stats']
print('requests', st['requests'], '| assertions', st['assertions'], '| started', run['timings'].get('started'), 'completed', run['timings'].get('completed'))
by_case = collections.Counter(); detail = []
for ex in run['executions']:
    name = ex['item']['name']
    fails = [a for a in ex.get('assertions', []) if a.get('error')]
    if ex.get('requestError'): fails.append({'assertion': 'requestError', 'error': ex['requestError']})
    if not fails: continue
    m = re.match(r'\[(.*?)\]\[(.*?)\]', name); case = m.group(2) if m else '?'
    code = ex.get('response', {}).get('code')
    by_case[(case, code)] += 1
    body = ''
    try: body = bytes(ex['response']['stream']['data']).decode('utf-8', 'replace')[:300]
    except Exception: pass
    detail.append((name, code, [f.get('assertion') for f in fails], body))
print('failed items:', len(detail))
for (c, code), n in sorted(by_case.items(), key=lambda x: -x[1]): print(f'  {n:4} {c} -> {code}')
for d in detail[:mx]: print('-', d[0][:150], '|', d[1], '|', d[2], '|', d[3].replace('\n', ' '))
