"""Map every failing request of a newman JSON report to a recorded finding (E2E-F1..F12). Each rule names the route or
case AND the observed status (and, for F5, the message); anything else is printed as UNMAPPED and must be investigated.
Usage: python -I -B findings_map.py <report.json> <out.json>"""
import json, re, sys
rep = json.load(open(sys.argv[1], encoding='utf-8'))
def body(ex):
    try: return bytes(ex['response']['stream']['data']).decode('utf-8', 'replace')
    except Exception: return ''
RULES = [  # (id regex, case regex, status, body substring or None, finding)
    (r'DOC-1|EP-310|MVC-[1235]', r'prod-disabled-404|missing-part-400|method-405|media-415|missing-param-400|unknown-route-404', 500, 'Unexpected error occurred', 'E2E-F1'),
    (r'MVC-4', r'not-acceptable-406', 401, None, 'E2E-F1'),
    (r'ACT-3', r'authorized-200', 500, 'Unexpected error occurred', 'E2E-F2'),
    (r'ACT-2', r'none-403', 401, None, 'E2E-F3'),
    (r'EP-003', r'read-allowed|notfound-404', 500, 'Unexpected error occurred', 'E2E-F4'),
    (r'EP-\d+', r'update-200', 400, 'Data integrity constraint violated', 'E2E-F5'),
    (r'EP-295', r'soft-deleted-404', 200, None, 'E2E-F6'),
    (r'EP-149', r'notfound-404|delete-204', 500, 'Unexpected error occurred', 'E2E-F7'),
    (r'EP-150', r'soft-deleted-404', 200, None, 'E2E-F7'),
    (r'EP-148', r'deleted-list-200', 200, None, 'E2E-F7'),
    (r'EP-152', r'purge-204|notfound-404', 409, 'must be soft-deleted', 'E2E-F7'),
    (r'EP-311', r'designed-refusal-4xx', 500, 'Unexpected error occurred', 'E2E-F8'),
    (r'EP-313', r'filter-200', 500, 'Unexpected error occurred', 'E2E-F9'),
    (r'EP-153', r'validation-400', 500, 'Unexpected error occurred', 'E2E-F10'),
]
out, unmapped = {}, []
for ex in rep['run']['executions']:
    if not [a for a in ex.get('assertions', []) if a.get('error')]: continue
    i, c, t = re.match(r'\[(.*?)\]\[(.*?)\] (.*)', ex['item']['name']).groups()
    code, b = ex['response']['code'], body(ex)
    f = next((r[4] for r in RULES if re.fullmatch(r[0], i) and re.fullmatch(r[1], c) and code == r[2] and (r[3] is None or r[3] in b)), None)
    if f: out[i + '|' + c] = f
    else: unmapped.append(f'{i} {c} {code} {t}')
json.dump(out, open(sys.argv[2], 'w', encoding='utf-8'), indent=1)
print('mapped', len(out), 'unmapped', len(unmapped)); [print('UNMAPPED', u) for u in unmapped]
