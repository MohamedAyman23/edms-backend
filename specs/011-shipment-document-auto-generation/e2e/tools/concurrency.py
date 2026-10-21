"""Bulk failure/retry, concurrency and limiter checks (stdlib only) against the disposable e2e stack.
Usage: python -I concurrency.py <personas.env> <files-dir> <out.json>
Writes every request/response summary to out.json; prints a PASS/FAIL line per check."""
import json, sys, uuid, pathlib, time, random, string, threading, urllib.request, urllib.error
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from probe_lib import call, login
env = dict(l.strip().split('=', 1) for l in open(sys.argv[1]) if '=' in l)
FILES = pathlib.Path(sys.argv[2]); OUT = pathlib.Path(sys.argv[3])
log, results = [], []
def check(name, ok, detail):
    results.append({'check': name, 'pass': bool(ok), 'detail': detail}); print(('PASS ' if ok else 'FAIL ') + name + ' | ' + json.dumps(detail)[:300])
tok = login(env['pw_admin'])
rs = ''.join(random.choice(string.ascii_uppercase) for _ in range(5))

def published_type(tokens):
    c, dt = call('POST', '/api/v1/document-types', {'code': 'C' + rs + str(len(log)), 'name': 'conc ' + rs, 'numberingPrefix': 'C' + rs[:2] + str(len(log))}, tok); log.append(('doctype', c))
    c, an = call('POST', '/api/v1/template-mapper/upload-and-analyze', tok=tok, form=[('documentTypeId', dt['id']), ('name', 'c' + rs), ('format', 'EXCEL'), ('file', FILES / 'template.xlsx')])
    mp = {'fileId': an['fileId'], 'type': 'EXCEL', 'name': 'c' + rs, 'documentTypeId': dt['id'], 'format': 'EXCEL', 'mappings': tokens,
          'locationMap': {k: 'Packing List!' + k.split(':')[1] for k in tokens}}
    c, cr = call('POST', '/api/v1/template-mapper/create-from-mapping', mp, tok); log.append(('mapping', c, cr if c != 200 else 'ok'))
    c, _ = call('PATCH', f"/api/v1/template-versions/{cr['version']['id']}/publish", tok=tok); log.append(('publish', c))
    return dt['id'], cr['version']['storageKey']

c, cu = call('POST', '/api/v1/customers', {'companyName': 'Conc ' + rs, 'email': f'conc{rs}@e2e.invalid'}, tok)
def shipment():
    c, sh = call('POST', '/api/v1/shipments', {'customerId': cu['id'], 'vessel': 'MV C', 'blNumber': 'C' + uuid.uuid4().hex[:8]}, tok); return sh['id']

def reconcile(sid, want_terminal=True, n=40):
    for _ in range(n):
        c, r = call('GET', f'/api/v1/shipments/{sid}/bulk-document-generation', tok=tok)
        if not want_terminal or all(i['generationStatus'] in ('COMPLETED', 'FAILED') for i in r['items']): return r
        time.sleep(1.5)
    return r

# 1a. E2E-F11 (fixed): a version whose stored file does not exist is refused at publish (409); the type stays unpublished
c, dt = call('POST', '/api/v1/document-types', {'code': 'M' + rs, 'name': 'missing ' + rs, 'numberingPrefix': 'M' + rs[:3]}, tok)
c, tw = call('POST', '/api/v1/templates/with-version', {'documentTypeId': dt['id'], 'name': 'm' + rs, 'format': 'EXCEL', 'sourceType': 'UPLOADED_EXCEL',
             'storageKey': f"templates/excel/{dt['id']}/missing.xlsx"}, tok); log.append(('with-version missing file', c))
c, p = call('PATCH', f"/api/v1/template-versions/{tw['version']['id']}/publish", tok=tok); log.append(('publish missing file', c))
cl, _ = call('GET', f"/api/v1/template-versions/latest?documentTypeId={dt['id']}&format=EXCEL", tok=tok)
check('E2E-F11: publishing a version whose stored file does not exist is refused (409), nothing published', c == 409 and cl == 404, {'publish': c, 'latest': cl})

# 1b. a generation that fails permanently -> FAILED with a reason; retry-failed requeues it (REQUEUED), it fails again.
# Fixture: a correctly published template whose object is then removed from the disposable S3 mock (published on
# 127.0.0.1:19090 by e2e-compose.yml only). E2E-F12: a missing object is permanent; the server log shows one
# "File not found" per attempt and no listener retries (checked from the log, see README).
S3 = 'http://127.0.0.1:19090/almanara-documents/'
def s3_delete(key):
    with urllib.request.urlopen(urllib.request.Request(S3 + key, method='DELETE'), timeout=30) as resp: return resp.status
bad, bad_key = published_type({'cell:B2': 'shipments.vessel'})
check('fixture: the published template object is removed from the S3 mock', s3_delete(bad_key) in (200, 204), {'key': bad_key})
s1 = shipment()
c, b = call('POST', f'/api/v1/shipments/{s1}/bulk-document-generation', {'items': [{'documentTypeId': bad}]}, tok)
r = reconcile(s1)
it = r['items'][0] if r['items'] else {}
check('failing generation is reported FAILED with a reason', c == 202 and it.get('failed') is True and it.get('failureReason'), {'post': c, 'item': it})
c, rf = call('POST', f'/api/v1/shipments/{s1}/bulk-document-generation/retry-failed', {'wantsPdf': False}, tok)
check('retry-failed requeues the failed document (same document, attempt 2)', c == 202 and rf['items'] and rf['items'][0]['outcome'] == 'REQUEUED'
      and rf['items'][0]['documentId'] == it.get('documentId') and rf['items'][0]['attempt'] == 2, {'status': c, 'body': rf})
r2 = reconcile(s1)
check('requeued attempt ends FAILED again (permanent cause), attempt counter persisted', r2['items'][0]['attempt'] == 2 and r2['items'][0]['failed'], r2['items'][0])
c, again = call('POST', f'/api/v1/shipments/{s1}/bulk-document-generation', {'items': [{'documentTypeId': bad}]}, tok)
check('explicit bulk resubmission of a FAILED type refreshes the same document (REQUEUED, refreshed)', c == 202 and again['items'][0]['outcome'] == 'REQUEUED'
      and again['items'][0]['documentId'] == it.get('documentId'), {'status': c, 'item': again['items'][0]})
reconcile(s1)

# 2. concurrent bulk POSTs for the same shipment and type: exactly one document, no 5xx
good, _ = published_type({'cell:B2': 'shipments.vessel'})
s2 = shipment()
res = []
def worker():
    res.append(call('POST', f'/api/v1/shipments/{s2}/bulk-document-generation', {'items': [{'documentTypeId': good}]}, tok))
ts = [threading.Thread(target=worker) for _ in range(8)]
[t.start() for t in ts]; [t.join() for t in ts]
codes = sorted(c for c, _ in res)
outcomes = sorted(i['outcome'] for c, b in res if isinstance(b, dict) and 'items' in b for i in b['items'])
docs = {i['documentId'] for c, b in res if isinstance(b, dict) and 'items' in b for i in b['items'] if i.get('documentId')}
check('8 concurrent identical bulk POSTs: no 5xx, at most 1 QUEUED, one document id', all(c < 500 or c == 503 for c in codes) and outcomes.count('QUEUED') <= 1 and len(docs) == 1,
      {'codes': codes, 'outcomes': outcomes, 'documents': len(docs)})
r3 = reconcile(s2)
check('reconciliation shows exactly one document of the type', len(r3['items']) == 1 and r3['items'][0]['documentsOfType'] == 1, r3['items'])

# 3. limiter: many concurrent bulk requests over different shipments -> some may get 503 + Retry-After; none 500
ships = [shipment() for _ in range(12)]
res2, hdrs = [], []
def worker2(sid):
    res2.append(call('POST', f'/api/v1/shipments/{sid}/bulk-document-generation', {'items': [{'documentTypeId': good}]}, tok, headers_out=hdrs))
ts = [threading.Thread(target=worker2, args=(s,)) for s in ships]
[t.start() for t in ts]; [t.join() for t in ts]
codes2 = sorted(c for c, _ in res2)
busy = [h for h in hdrs if h['status'] == 503]
check('12 concurrent bulk requests: only 202 or 503; every 503 carries Retry-After', set(codes2) <= {202, 503} and all(h.get('retry-after') for h in busy),
      {'codes': codes2, 'retry_after': [h.get('retry-after') for h in busy]})
for s in ships: reconcile(s)
OUT.write_text(json.dumps({'results': results, 'log': [str(x) for x in log]}, indent=1), encoding='utf-8')
print('checks', len(results), 'failed', sum(not r['pass'] for r in results))
