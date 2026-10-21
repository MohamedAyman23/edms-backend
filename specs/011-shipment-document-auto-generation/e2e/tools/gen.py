"""Generate the Almanara EDMS e2e Postman collection (v2.1) from the static endpoint inventory.
Usage: python -I gen.py <endpoints.json> <seed-permissions.txt> <outdir>
Every request name starts with the endpoint IDs it exercises, e.g. "[EP-123][read-403] ...", so newman's report can be
mapped back to the inventory. No secret is written: passwords are supplied at run time with newman --env-var."""
import json, re, sys, uuid, pathlib, copy
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from resources import R
import flows

eps = json.load(open(sys.argv[1], encoding='utf-8'))
SEED = [l.strip() for l in open(sys.argv[2], encoding='utf-8') if l.strip()]
OUT = pathlib.Path(sys.argv[3]); OUT.mkdir(exist_ok=True)
READ_SET = {p for p in SEED if p.endswith('_READ')}
RAND = '00000000-0000-4000-8000-00000000e2e0'   # a valid UUID no row will ever have
STD = {'list', 'getById', 'create', 'update', 'delete', 'listDeleted', 'purge'}
manifest = []

def ep_of(method, path):
    for e in eps:
        if e['method'] == method and e['path'] == path: return e
    raise KeyError(f'{method} {path} not in inventory')

def allowed(expr, auths):
    """Evaluate a @PreAuthorize expression for a fixed authority set (only the forms used in this code base)."""
    if not expr: return True
    s = expr
    s = re.sub(r"hasAnyAuthority\(([^)]*)\)", lambda m: str(any(a in auths for a in re.findall(r"'(\w+)'", m.group(1)))), s)
    s = re.sub(r"hasAuthority\('(\w+)'\)", lambda m: str(m.group(1) in auths), s)
    s = s.replace('denyAll()', 'False').replace('permitAll()', 'True').replace('isAuthenticated()', 'True')
    s = re.sub(r'#request\.documentIds\(\) == null', 'True', s)      # matrix bodies never carry documentIds
    s = re.sub(r'#request\.documentIds\(\)\.isEmpty\(\)', 'True', s)
    if re.search(r"[#']", s): raise ValueError('unhandled expression: ' + expr)
    return eval(s.replace('and', ' and ').replace('or', ' or '), {})

def req(name, method, path, persona=None, body=None, form=None, query=None, expect=None, tests='', pre='', ids=(), case=''):
    url = '{{baseUrl}}' + path + ('?' + '&'.join(f'{k}={v}' for k, v in query) if query else '')
    headers = []
    if persona: headers.append({'key': 'Authorization', 'value': 'Bearer {{tok_' + persona + '}}'})
    item = {'name': f"[{']['.join(ids)}][{case}] {name}", 'request': {'method': method, 'header': headers, 'url': url}}
    if body is not None:
        headers.append({'key': 'Content-Type', 'value': 'application/json'})
        item['request']['body'] = {'mode': 'raw', 'raw': body if isinstance(body, str) else json.dumps(body)}
    if form is not None:
        item['request']['body'] = {'mode': 'formdata', 'formdata': [
            ({'key': k, 'type': 'file', 'src': v[5:]} if isinstance(v, str) and v.startswith('file:') else {'key': k, 'value': v, 'type': 'text'})
            for k, v in form]}
    ex = []
    if expect is not None:
        if isinstance(expect, int): expect = [expect]
        if isinstance(expect, list):
            ex.append(f'pm.test("status in {expect}", () => pm.expect({expect}).to.include(pm.response.code));')
        elif expect == 'allowed':
            ex.append('pm.test("authorized (not 401/403, < 500)", () => { pm.expect([401,403]).to.not.include(pm.response.code); pm.expect(pm.response.code).to.be.below(500); });')
    ev = []
    if pre: ev.append({'listen': 'prerequest', 'script': {'type': 'text/javascript', 'exec': pre.split('\n')}})
    ev.append({'listen': 'test', 'script': {'type': 'text/javascript', 'exec': (('\n'.join(ex) + '\n' + tests).strip()).split('\n')}})
    item['event'] = ev
    for i in ids: manifest.append({'ep': i, 'case': case, 'name': item['name']})
    return item

def folder(name, items): return {'name': name, 'item': items}

# ---------- sample bodies so that authorization, not validation, decides the matrix result ----------
def strip_vars(b):
    return json.loads(re.sub(r'\{\{(\w+)_id\}\}', RAND, json.dumps(b)))
BODY = {}
for r in R:
    BODY[('POST', r['path'])] = strip_vars(r['body']); BODY[('PUT', r['path'] + '/{id}')] = strip_vars(r['body'])
BODY.update(flows.MATRIX_BODIES(RAND))
FORM = flows.MATRIX_FORMS(RAND)
QUERY = flows.MATRIX_QUERIES(RAND)

def concrete(path):
    return re.sub(r'\{(\w+)\}', lambda m: {'documentTypeCode': 'QNOPE', 'key': 'e2e.nope', 'orderNumber': 'NOPE-1',
                                             'entityType': 'Shipment'}.get(m.group(1), RAND), path)

def matrix(persona, case_fn):
    items = []
    for e in eps:
        if not e['preAuthorize']: continue          # the 7 public auth endpoints have their own cases
        case, exp = case_fn(e)
        k = (e['method'], e['path'])
        items.append(req(f"{e['method']} {e['path']}", e['method'], concrete(e['path']), persona,
                         body=BODY.get(k), form=FORM.get(k), query=QUERY.get(k), expect=exp, ids=[e['id']], case=case))
    return items

anon = matrix(None, lambda e: ('anon-401', [401]))
none = matrix('none', lambda e: ('none-403', [403]))
read = matrix('read', lambda e: ('read-allowed', 'allowed') if allowed(e['preAuthorize'], READ_SET) else ('read-403', [403]))

# ---------- CRUD lifecycle (admin) ----------
def J(path): return path
lifecycle, teardown = [], []
for r in R:
    p, v, b, chk = r['path'], r['var'], r['body'], r['check']
    E = lambda m, s='': ep_of(m, p + s)['id']
    upd = dict(b); upd.update(r['upd']); ukey = next(iter(r['upd']))
    it = []
    it.append(req(f'POST {p} empty body', 'POST', p, 'admin', body={}, expect=[400], ids=[E('POST')], case='validation-400',
                  tests='pm.test("bean validation, not a database error", () => pm.expect(pm.response.json().error).to.eql("VALIDATION_ERROR"));'))
    it.append(req(f'POST {p} malformed JSON', 'POST', p, 'admin', body='{"broken": ', expect=[400], ids=[E('POST')], case='malformed-400'))
    it.append(req(f'POST {p} valid', 'POST', p, 'admin', body=b, expect=[201], ids=[E('POST')], case='create-201',
                  tests=f'const j = pm.response.json(); pm.collectionVariables.set("{v}_id", j.id);\n'
                        f'pm.test("echo {chk}", () => pm.expect(String(j["{chk}"])).to.eql(pm.variables.replaceIn({json.dumps(str(b[chk]))})));'))
    if r['dup']:
        it.append(req(f'POST {p} duplicate', 'POST', p, 'admin', body=b, expect=[409], ids=[E('POST')], case='conflict-409'))
    it.append(req(f'GET {p}/{{id}}', 'GET', p + '/{{' + v + '_id}}', 'admin', expect=[200], ids=[E('GET', '/{id}')], case='get-200',
                  tests=f'pm.test("id and {chk} persisted", () => {{ const j = pm.response.json(); pm.expect(j.id).to.eql(pm.collectionVariables.get("{v}_id")); pm.expect(String(j["{chk}"])).to.eql(pm.variables.replaceIn({json.dumps(str(b[chk]))})); }});'))
    it.append(req(f'GET {p}/{{random}}', 'GET', p + '/' + RAND, 'admin', expect=[404], ids=[E('GET', '/{id}')], case='notfound-404'))
    it.append(req(f'GET {p}/not-a-uuid', 'GET', p + '/not-a-uuid', 'admin', expect=[400], ids=[E('GET', '/{id}')], case='badid-400'))
    it.append(req(f'GET {p} list', 'GET', p, 'admin', query=[('size', '100')], expect=[200], ids=[E('GET')], case='list-200',
                  tests='pm.test("page shape", () => pm.expect(pm.response.json().content).to.be.an("array"));'))
    it.append(req(f'GET {p} list unknown sort', 'GET', p, 'admin', query=[('sort', 'noSuchField,asc')], expect=[400], ids=[E('GET')], case='sort-whitelist-400'))
    it.append(req(f'GET {p} list unknown filter', 'GET', p, 'admin', query=[('filter', 'noSuchField:eq:x')], expect=[400], ids=[E('GET')], case='filter-whitelist-400'))
    it.append(req(f'PUT {p}/{{id}} valid', 'PUT', p + '/{{' + v + '_id}}', 'admin', body=upd, expect=[200], ids=[E('PUT', '/{id}')], case='update-200',
                  tests=f'pm.test("{ukey} updated", () => pm.expect(String(pm.response.json()["{ukey}"])).to.eql(pm.variables.replaceIn({json.dumps(str(upd[ukey]))})));'))
    it.append(req(f'PUT {p}/{{id}} empty body', 'PUT', p + '/{{' + v + '_id}}', 'admin', body={}, expect=[400], ids=[E('PUT', '/{id}')], case='validation-400',
                  tests='pm.test("bean validation, not a database error", () => pm.expect(pm.response.json().error).to.eql("VALIDATION_ERROR"));'))
    it.append(req(f'PUT {p}/{{random}}', 'PUT', p + '/' + RAND, 'admin', body=upd, expect=[404], ids=[E('PUT', '/{id}')], case='notfound-404'))
    it.append(req(f'POST {p} as read-only user', 'POST', p, 'read', body=b, expect=[403], ids=[E('POST')], case='read-403-real-body'))
    it.append(req(f'PUT {p}/{{id}} as read-only user', 'PUT', p + '/{{' + v + '_id}}', 'read', body=upd, expect=[403], ids=[E('PUT', '/{id}')], case='read-403-real-row'))
    it.append(req(f'DELETE {p}/{{id}} as read-only user', 'DELETE', p + '/{{' + v + '_id}}', 'read', expect=[403], ids=[E('DELETE', '/{id}')], case='read-403-real-row'))
    lifecycle.append(folder(p, it))
    td = []
    td.append(req(f'DELETE {p}/{{random}}', 'DELETE', p + '/' + RAND, 'admin', expect=[404], ids=[E('DELETE', '/{id}')], case='notfound-404'))
    if r.get('retained'):
        # a retained record (EmployeeService: terminate, never delete) refuses delete and purge with 409 and stays readable
        td.append(req(f'DELETE {p}/{{id}} (retained, refused)', 'DELETE', p + '/{{' + v + '_id}}', 'admin', expect=[409], ids=[E('DELETE', '/{id}')], case='retained-409',
                      tests='pm.test("points to terminate", () => pm.expect(pm.response.json().message).to.include("terminate"));'))
        td.append(req(f'GET {p}/{{id}} after refused delete', 'GET', p + '/{{' + v + '_id}}', 'admin', expect=[200], ids=[E('GET', '/{id}')], case='retained-200'))
        td.append(req(f'GET {p}/deleted', 'GET', p + '/deleted', 'admin', query=[('size', '100')], expect=[200], ids=[E('GET', '/deleted')], case='deleted-list-200',
                      tests=f'pm.test("retained row not listed as deleted", () => pm.expect(pm.response.json().content.map(x => x.id)).to.not.include(pm.collectionVariables.get("{v}_id")));'))
        td.append(req(f'GET {p}/deleted as read-only user', 'GET', p + '/deleted', 'read', expect=[403], ids=[E('GET', '/deleted')], case='read-403'))
        td.append(req(f'DELETE {p}/{{id}}/purge as read-only user', 'DELETE', p + '/{{' + v + '_id}}/purge', 'read', expect=[403], ids=[E('DELETE', '/{id}/purge')], case='read-403'))
        td.append(req(f'DELETE {p}/{{id}}/purge (active row, refused)', 'DELETE', p + '/{{' + v + '_id}}/purge', 'admin', expect=[409], ids=[E('DELETE', '/{id}/purge')], case='retained-409'))
        td.append(req(f'DELETE {p}/{{random}}/purge', 'DELETE', p + '/' + RAND + '/purge', 'admin', expect=[404], ids=[E('DELETE', '/{id}/purge')], case='notfound-404'))
        teardown.insert(0, folder(p, td))
        continue
    td.append(req(f'DELETE {p}/{{id}}', 'DELETE', p + '/{{' + v + '_id}}', 'admin', expect=[204], ids=[E('DELETE', '/{id}')], case='delete-204'))
    td.append(req(f'GET {p}/{{id}} after delete', 'GET', p + '/{{' + v + '_id}}', 'admin', expect=[404], ids=[E('GET', '/{id}')], case='soft-deleted-404'))
    td.append(req(f'GET {p}/deleted', 'GET', p + '/deleted', 'admin', query=[('size', '100')], expect=[200], ids=[E('GET', '/deleted')], case='deleted-list-200',
                  tests=f'pm.test("deleted row listed", () => pm.expect(pm.response.json().content.map(x => x.id)).to.include(pm.collectionVariables.get("{v}_id")));'))
    td.append(req(f'GET {p}/deleted as read-only user', 'GET', p + '/deleted', 'read', expect=[403], ids=[E('GET', '/deleted')], case='read-403'))
    td.append(req(f'DELETE {p}/{{id}}/purge as read-only user', 'DELETE', p + '/{{' + v + '_id}}/purge', 'read', expect=[403], ids=[E('DELETE', '/{id}/purge')], case='read-403'))
    td.append(req(f'DELETE {p}/{{id}}/purge', 'DELETE', p + '/{{' + v + '_id}}/purge', 'admin', expect=[204], ids=[E('DELETE', '/{id}/purge')], case='purge-204'))
    td.append(req(f'DELETE {p}/{{id}}/purge again', 'DELETE', p + '/{{' + v + '_id}}/purge', 'admin', expect=[404], ids=[E('DELETE', '/{id}/purge')], case='notfound-404'))
    td.append(req(f'GET {p}/deleted after purge', 'GET', p + '/deleted', 'admin', query=[('size', '100')], expect=[200], ids=[E('GET', '/deleted')], case='purged-gone',
                  tests=f'pm.test("purged row gone", () => pm.expect(pm.response.json().content.map(x => x.id)).to.not.include(pm.collectionVariables.get("{v}_id")));'))
    teardown.insert(0, folder(p, td))

col = {'info': {'name': 'Almanara EDMS e2e (generated)', '_postman_id': str(uuid.uuid4()),
                'description': 'Generated from the static controller inventory (endpoints.json). Run against a disposable stack only.',
                'schema': 'https://schema.getpostman.com/json/collection/v2.1.0/collection.json'},
       'variable': [], 'item': [
           folder('00 setup', flows.setup(req, READ_SET, ep_of)),
           folder('01 public endpoints', flows.public(req, ep_of)),
           folder('02 anonymous matrix (401)', anon),
           folder('03 zero-permission matrix (403)', none),
           folder('04 read-only matrix', read),
           folder('05 CRUD lifecycle (admin)', lifecycle),
           folder('06 special flows', flows.special(req, ep_of, RAND)),
           folder('07 CRUD teardown (admin)', teardown),
           folder('08 session end', flows.session_end(req, ep_of)),
       ]}
(OUT / 'edms-e2e.postman_collection.json').write_text(json.dumps(col, indent=1), encoding='utf-8')
env = {'name': 'edms-e2e (template)', 'values': [
    {'key': 'baseUrl', 'value': 'http://127.0.0.1:18080', 'enabled': True},
    # pw_admin / pw_none / pw_read / pw_user are supplied at run time (newman --env-var); never stored here
    {'key': 'pw_admin', 'value': '', 'enabled': False}, {'key': 'pw_none', 'value': '', 'enabled': False},
    {'key': 'pw_read', 'value': '', 'enabled': False}, {'key': 'pw_user', 'value': '', 'enabled': False}],
    '_postman_variable_scope': 'environment'}
(OUT / 'edms-e2e.postman_environment.template.json').write_text(json.dumps(env, indent=1), encoding='utf-8')
(OUT / 'manifest.json').write_text(json.dumps(manifest, indent=1), encoding='utf-8')
covered = {m['ep'] for m in manifest}
print('requests:', len(manifest), '| endpoints covered:', len(covered), 'of', len(eps))
print('not covered:', sorted(e['id'] + ' ' + e['method'] + ' ' + e['path'] for e in eps if e['id'] not in covered))
