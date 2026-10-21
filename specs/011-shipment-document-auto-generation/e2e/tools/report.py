"""Build the endpoint-by-endpoint result table from a newman JSON report and the static inventory.
Usage: python -I report.py <endpoints.json> <newman-report.json> <findings-map.json> <out.md>"""
import json, sys, re, collections
eps = json.load(open(sys.argv[1], encoding='utf-8'))
rep = json.load(open(sys.argv[2], encoding='utf-8'))
fmap = json.load(open(sys.argv[3], encoding='utf-8'))   # "EP-xxx|case" -> finding id
extra = [{'id': 'ACT-1', 'method': 'GET', 'path': '/actuator/health', 'preAuthorize': 'public'},
         {'id': 'ACT-2', 'method': 'GET', 'path': '/actuator/info', 'preAuthorize': "URL rule SYSTEM_METRICS_READ"},
         {'id': 'ACT-3', 'method': 'GET', 'path': '/actuator/prometheus', 'preAuthorize': "URL rule SYSTEM_METRICS_READ"},
         {'id': 'DOC-1', 'method': 'GET', 'path': '/v3/api-docs', 'preAuthorize': 'public (disabled in prod)'},
         {'id': 'MVC-1', 'method': 'PATCH', 'path': '/api/v1/countries (unsupported method)', 'preAuthorize': 'framework probe'},
         {'id': 'MVC-2', 'method': 'POST', 'path': '/api/v1/countries (text/plain body)', 'preAuthorize': 'framework probe'},
         {'id': 'MVC-3', 'method': 'PATCH', 'path': '/api/v1/shipments/{id}/status (no status parameter)', 'preAuthorize': 'framework probe'},
         {'id': 'MVC-4', 'method': 'GET', 'path': '/api/v1/countries (Accept: application/xml)', 'preAuthorize': 'framework probe'},
         {'id': 'MVC-5', 'method': 'GET', 'path': '/api/v1/no-such-route', 'preAuthorize': 'framework probe'},
         {'id': 'MVC-6', 'method': 'GET', 'path': '/api/v1/countries/{id} (unknown id, Accept: application/xml)', 'preAuthorize': 'framework probe'}]
rows = {e['id']: e for e in eps + extra}
per = collections.defaultdict(lambda: {'cases': collections.Counter(), 'fail': [], 'n': 0, 'codes': collections.Counter()})
total_req = 0; failed_req = 0
for ex in rep['run']['executions']:
    name = ex['item']['name']; m = re.match(r'\[(.*?)\]\[(.*?)\]', name)
    if not m: continue
    total_req += 1
    ids, case = m.group(1).split(']['), m.group(2)
    bad = [a['assertion'] for a in ex.get('assertions', []) if a.get('error')]
    bad += ['script error: ' + f['error'].get('message', '')[:60] for f in rep['run'].get('failures', [])
            if f.get('source', {}).get('name') == name and f.get('error', {}).get('name') != 'AssertionError'
            and f.get('cursor', {}).get('ref') == ex.get('cursor', {}).get('ref')]
    code = ex.get('response', {}).get('code')
    if bad: failed_req += 1
    for i in ids:
        p = per[i]; p['n'] += 1; p['cases'][case] += 1; p['codes'][code] += 1
        if bad: p['fail'].append(f"{case}->{code} ({fmap.get(i + '|' + case, 'UNEXPLAINED')})")
lines = ['| ID | Method | Path | Authorization | Requests | Cases executed | Statuses seen | Result | Failures (finding) |', '|---|---|---|---|---|---|---|---|---|']
summary = collections.Counter(); unexplained = []
for i, e in sorted(rows.items(), key=lambda x: (x[0][:3], int(x[0].split('-')[1]))):
    p = per.get(i)
    if not p:
        lines.append(f"| {i} | {e['method']} | `{e['path']}` | `{e['preAuthorize']}` | 0 | — | — | NOT EXECUTED | |"); summary['not executed'] += 1; continue
    res = 'PASS' if not p['fail'] else 'FAIL'
    summary[res] += 1
    unexplained += [f'{i} {f}' for f in p['fail'] if 'UNEXPLAINED' in f]
    cases = ', '.join(f'{k}×{v}' if v > 1 else k for k, v in sorted(p['cases'].items()))
    codes = ', '.join(f'{k}×{v}' if v > 1 else str(k) for k, v in sorted(p['codes'].items(), key=lambda x: str(x[0])))
    lines.append(f"| {i} | {e['method']} | `{e['path']}` | `{(e['preAuthorize'] or 'public')[:70]}` | {p['n']} | {cases} | {codes} | {res} | {'; '.join(p['fail'])} |")
head = [f"Routes: {len(eps)} controller endpoints + 4 actuator/OpenAPI routes + {sum(e['id'].startswith('MVC-') for e in extra)} framework probes (MVC-*) = {len(rows)}.",
        f"Executed requests (newman): {total_req}; failed requests: {failed_req}.",
        f"Endpoints PASS: {summary['PASS']}; FAIL: {summary['FAIL']}; NOT EXECUTED: {summary['not executed']}.",
        f"Failures not explained by a recorded finding: {len(unexplained)}" + (': ' + '; '.join(unexplained) if unexplained else '.'), '']
open(sys.argv[4], 'w', encoding='utf-8').write('\n'.join(head + lines) + '\n')
print('\n'.join(head))
