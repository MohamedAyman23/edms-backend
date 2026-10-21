"""Hand-written parts of the e2e collection: setup, public auth endpoints, matrix bodies, special flows, session end.
Expected statuses come from the controller/handler source (see the inventory extraction), not from observation."""
import json

def MATRIX_BODIES(U):
    sel = {'tableName': 'shipments', 'rowIds': [U], 'fieldNames': ['vessel']}
    return {
        ('POST', '/api/v1/documents'): {'documentTypeId': U, 'format': 'EXCEL'},
        ('PUT', '/api/v1/documents/{id}'): {'documentTypeId': U, 'format': 'EXCEL'},
        ('POST', '/api/v1/document-selections'): dict(sel, generatedDocumentId=U),
        ('PUT', '/api/v1/document-selections/{id}'): dict(sel, generatedDocumentId=U),
        ('POST', '/api/v1/document-selections/by-document/{documentId}'): [dict(sel, generatedDocumentId=U)],
        ('PUT', '/api/v1/document-types/shipment-defaults'): {'documentTypeIds': [U]},
        ('POST', '/api/v1/documents/generate'): {'documentTypeId': U, 'format': 'EXCEL', 'selections': [], 'wantsPdf': False},
        ('PUT', '/api/v1/documents/{id}/runtime-values'): {'k': 'v'},
        ('PUT', '/api/v1/documents/{id}/snapshot'): [{'tableName': 'shipments', 'rows': []}],
        ('POST', '/api/v1/email/send/async'): {'to': 'nobody@e2e.invalid', 'templateName': 'x', 'variables': {}},
        ('POST', '/api/v1/email/send/sync'): {'to': 'nobody@e2e.invalid', 'templateName': 'x', 'variables': {}},
        ('POST', '/api/v1/emails'): {'to': [{'address': 'nobody@e2e.invalid'}], 'subject': 's', 'bodyHtml': '<p>x</p>'},
        ('POST', '/api/v1/numbering/configurations'): {'documentTypeId': U, 'prefix': 'QX'},
        ('PUT', '/api/v1/numbering/configurations/{id}'): {'documentTypeId': U, 'prefix': 'QX'},
        ('POST', '/api/v1/orders/with-customer'): {'customer': {'companyName': 'X'}, 'order': {'orderType': 'PURCHASE', 'currency': 'USD'}},
        ('DELETE', '/api/v1/roles/{id}/permissions'): [U],
        ('PATCH', '/api/v1/roles/{id}/permissions'): {'add': [U], 'remove': []},
        ('POST', '/api/v1/roles/{id}/permissions'): [U],
        ('POST', '/api/v1/shipments/{shipmentId}/bulk-document-generation'): {'items': [{'documentTypeId': U}]},
        ('PUT', '/api/v1/shipments/{shipmentId}/custom-values'): {'k': 'v'},
        ('PUT', '/api/v1/shipments/{shipmentId}/document-selection'): {'documentTypeIds': [U]},
        ('POST', '/api/v1/shipments/{shipmentId}/government-files/create'): {'fileName': 'a.pdf', 'fileType': 'PDF'},
        ('PUT', '/api/v1/shipments/{shipmentId}/government-files/{id}'): {'fileName': 'a.pdf', 'fileType': 'PDF'},
        ('POST', '/api/v1/template-mapper/create-from-mapping'): {'fileId': 'x', 'type': 'EXCEL', 'name': 'n', 'documentTypeId': U, 'format': 'EXCEL'},
        ('POST', '/api/v1/template-versions/templates/{templateId}/versions'): {'sourceType': 'UPLOADED_EXCEL'},
        ('POST', '/api/v1/templates/with-version'): {'documentTypeId': U, 'name': 'n', 'format': 'EXCEL', 'sourceType': 'UPLOADED_EXCEL'},
        ('PATCH', '/api/v1/users/{id}/status'): {'status': 'ENABLED'},
        ('PUT', '/api/v1/signatures/{id}'): {'label': 'x'},
        ('PUT', '/api/v1/finance-settings'): {'baseCurrency': 'USD'},
    }

def MATRIX_FORMS(U):
    return {
        ('POST', '/api/v1/signatures'): [('label', 'sig'), ('file', 'file:files/signature.png')],
        ('POST', '/api/v1/shipments/{shipmentId}/government-files'): [('file', 'file:files/gov.pdf'), ('description', 'd')],
        ('POST', '/api/v1/template-mapper/upload-and-analyze'): [('documentTypeId', U), ('name', 'n'), ('format', 'EXCEL'), ('file', 'file:files/template.xlsx')],
        ('POST', '/api/v1/documents/{id}/regenerate'): [('file', 'file:files/template.xlsx')],
    }

def MATRIX_QUERIES(U):
    return {
        ('PATCH', '/api/v1/documents/{id}/status'): [('status', 'APPROVED')],
        ('PATCH', '/api/v1/documents/{id}/unsync'): [('confirm', 'true')],
        ('PATCH', '/api/v1/shipments/{id}/status'): [('status', 'CONFIRMED')],
        ('GET', '/api/v1/template-versions/latest'): [('documentTypeId', U), ('format', 'EXCEL')],
    }

RAND_JS = ('const L = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"; const r = n => Array.from({length: n}, () => L[Math.floor(Math.random() * 26)]).join("");\n'
           'const pw = () => "E2e!" + Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2).toUpperCase();\n')

def setup(req, READ_SET, ep_of):
    pre = (RAND_JS +
           'if (!pm.collectionVariables.get("rs")) { pm.collectionVariables.set("rs", r(6)); pm.collectionVariables.set("c2", r(2)); }\n'
           '["admin","none","read","user"].forEach(p => { if (!pm.environment.get("pw_" + p)) throw new Error("pw_" + p + " must be passed with --env-var"); });')
    reads = json.dumps(sorted(READ_SET))
    it = []
    it.append(req('GET /actuator/health', 'GET', '/actuator/health', expect=[200], ids=['ACT-1'], case='public-200', pre=pre,
                  tests='pm.test("UP", () => pm.expect(pm.response.json().status).to.eql("UP"));'))
    it.append(req('POST register empty', 'POST', '/api/v1/auth/register', body={}, expect=[400], ids=['EP-009'], case='validation-400'))
    it.append(req('POST register short password', 'POST', '/api/v1/auth/register',
                  body={'username': 'e2e_admin', 'email': 'admin@e2e.invalid', 'password': 'short', 'fullName': 'E2E Admin'},
                  expect=[400], ids=['EP-009'], case='validation-400'))
    it.append(req('POST register bootstrap admin', 'POST', '/api/v1/auth/register',
                  body={'username': 'e2e_admin', 'email': 'admin@e2e.invalid', 'password': '{{pw_admin}}', 'fullName': 'E2E Admin'},
                  expect=[201], ids=['EP-009'], case='bootstrap-201',
                  tests='pm.test("no token on register", () => pm.expect(pm.response.json().accessToken == null).to.be.true);'))
    it.append(req('POST register again (after setup)', 'POST', '/api/v1/auth/register',
                  body={'username': 'e2e_admin2', 'email': 'admin2@e2e.invalid', 'password': '{{pw_admin}}', 'fullName': 'X'},
                  expect=[403], ids=['EP-009'], case='closed-403'))
    it.append(req('POST login wrong password', 'POST', '/api/v1/auth/login', body={'username': 'e2e_admin', 'password': 'wrong-password'},
                  expect=[401], ids=['EP-005'], case='badcreds-401'))
    it.append(req('POST login unknown user', 'POST', '/api/v1/auth/login', body={'username': 'nobody_e2e', 'password': 'wrong-password'},
                  expect=[401], ids=['EP-005'], case='badcreds-401'))
    it.append(req('POST login empty', 'POST', '/api/v1/auth/login', body={}, expect=[400], ids=['EP-005'], case='validation-400'))
    it.append(req('POST login admin', 'POST', '/api/v1/auth/login', body={'username': 'e2e_admin', 'password': '{{pw_admin}}'},
                  expect=[200], ids=['EP-005'], case='login-200',
                  tests='const j = pm.response.json(); pm.collectionVariables.set("tok_admin", j.accessToken); pm.collectionVariables.set("rt_admin", j.refreshToken);\n'
                        'pm.test("ADMINISTRATOR with permissions", () => { pm.expect(j.roles).to.include("ADMINISTRATOR"); pm.expect(j.permissions.length).to.be.above(200); });'))
    it.append(req('GET permissions (all)', 'GET', '/api/v1/permissions', 'admin', query=[('size', '1000')], expect=[200], ids=[ep_of('GET', '/api/v1/permissions')['id']], case='list-200',
                  tests=f'const want = {reads}; const all = pm.response.json().content;\n'
                        'const ids = all.filter(p => want.includes(p.name)).map(p => p.id);\n'
                        'pm.test("all seeded *_READ permissions present", () => pm.expect(ids.length).to.eql(want.length));\n'
                        'pm.test("268 seeded permissions", () => pm.expect(pm.response.json().totalElements).to.eql(268));\n'
                        'pm.collectionVariables.set("read_perm_ids", JSON.stringify(ids));'))
    it.append(req('POST role e2e_none (no permission)', 'POST', '/api/v1/roles', 'admin',
                  body={'name': 'E2E_NONE_{{rs}}', 'description': 'e2e zero-permission persona', 'permissionIds': [], 'hrAssignable': False},
                  expect=[201], ids=[ep_of('POST', '/api/v1/roles')['id']], case='create-201', tests='pm.collectionVariables.set("role_none_id", pm.response.json().id);'))
    it.append(req('POST role e2e_read (all *_READ)', 'POST', '/api/v1/roles', 'admin',
                  body='{"name": "E2E_READ_{{rs}}", "description": "e2e read-only persona", "permissionIds": {{read_perm_ids}}, "hrAssignable": false}',
                  expect=[201], ids=[ep_of('POST', '/api/v1/roles')['id']], case='create-201', tests='pm.collectionVariables.set("role_read_id", pm.response.json().id);'))
    for p in ('none', 'read'):
        it.append(req(f'POST user e2e_{p}', 'POST', '/api/v1/users', 'admin',
                      body=f'{{"username": "e2e_{p}_{{{{rs}}}}", "email": "{p}-{{{{rs}}}}@e2e.invalid", "password": "{{{{pw_{p}}}}}", "fullName": "E2E {p}", "roleIds": ["{{{{role_{p}_id}}}}"]}}',
                      expect=[201], ids=[ep_of('POST', '/api/v1/users')['id']], case='create-201', tests=f'pm.collectionVariables.set("user_{p}_id", pm.response.json().id);'))
        it.append(req(f'POST login e2e_{p}', 'POST', '/api/v1/auth/login', body={'username': f'e2e_{p}_{{{{rs}}}}', 'password': f'{{{{pw_{p}}}}}'},
                      expect=[200], ids=['EP-005'], case='login-200',
                      tests=f'const j = pm.response.json(); pm.collectionVariables.set("tok_{p}", j.accessToken);\n'
                            + ('pm.test("no permission", () => pm.expect(j.permissions).to.eql([]));' if p == 'none'
                               else f'pm.test("exactly the read permissions", () => pm.expect(j.permissions.length).to.eql({len(READ_SET)}));')))
    return it

def public(req, ep_of):
    it = []
    it.append(req('GET /actuator/info anonymous', 'GET', '/actuator/info', expect=[401], ids=['ACT-2'], case='anon-401'))
    it.append(req('GET /actuator/prometheus anonymous', 'GET', '/actuator/prometheus', expect=[401], ids=['ACT-3'], case='anon-401'))
    it.append(req('GET /actuator/prometheus read user (has SYSTEM_METRICS_READ)', 'GET', '/actuator/prometheus', 'read', expect=[200], ids=['ACT-3'], case='authorized-200',
                  tests='pm.test("real Prometheus exposition (E2E-F2)", () => pm.expect(pm.response.text()).to.include("jvm_memory_used_bytes"));'))
    it.append(req('GET /actuator/prometheus zero-permission user', 'GET', '/actuator/prometheus', 'none', expect=[403], ids=['ACT-3'], case='none-403'))
    it.append(req('GET /actuator/info zero-permission user', 'GET', '/actuator/info', 'none', expect=[403], ids=['ACT-2'], case='none-403'))
    it.append(req('GET /actuator/info read user', 'GET', '/actuator/info', 'read', expect=[200], ids=['ACT-2'], case='authorized-200'))
    it.append(req('GET /v3/api-docs (prod profile: disabled)', 'GET', '/v3/api-docs', expect=[404], ids=['DOC-1'], case='prod-disabled-404'))
    it.append(req('GET protected with garbage token', 'GET', '/api/v1/shipments', 'garbage', expect=[401], ids=['EP-291'], case='badtoken-401',
                  pre='pm.collectionVariables.set("tok_garbage", "not.a.jwt");'))
    # E2E-F1 probes (framework level, synthetic route IDs MVC-1..5): Spring MVC's standard status is the contract
    U = '00000000-0000-4000-8000-00000000e2e0'
    it.append(req('PATCH /countries (method not supported)', 'PATCH', '/api/v1/countries', 'admin', expect=[405], ids=['MVC-1'], case='method-405'))
    m415 = req('POST /countries as text/plain (media type)', 'POST', '/api/v1/countries', 'admin', body='x', expect=[415], ids=['MVC-2'], case='media-415')
    for h in m415['request']['header']:
        if h['key'] == 'Content-Type': h['value'] = 'text/plain'
    it.append(m415)
    it.append(req('PATCH shipment status without the required parameter', 'PATCH', '/api/v1/shipments/' + U + '/status', 'admin', expect=[400], ids=['MVC-3'], case='missing-param-400'))
    it.append(req('GET /countries with Accept: application/xml', 'GET', '/api/v1/countries', 'admin', expect=[406], ids=['MVC-4'], case='not-acceptable-406',
                  pre='pm.request.headers.upsert({key: "Accept", value: "application/xml"});'))
    # Review R20: the error body is JSON whatever the client accepts; negotiating it turned every 4xx into a 500
    it.append(req('GET unknown country with Accept: application/xml', 'GET', '/api/v1/countries/' + U, 'admin', expect=[404], ids=['MVC-6'], case='xml-accept-404',
                  pre='pm.request.headers.upsert({key: "Accept", value: "application/xml"});',
                  tests='pm.test("JSON error body", () => pm.expect(pm.response.headers.get("Content-Type")).to.include("application/json"));'))
    it.append(req('GET unknown route (authenticated)', 'GET', '/api/v1/no-such-route', 'admin', expect=[404], ids=['MVC-5'], case='unknown-route-404'))
    it.append(req('POST refresh empty', 'POST', '/api/v1/auth/refresh', body={}, expect=[400], ids=['EP-008'], case='validation-400'))
    it.append(req('POST refresh unknown token', 'POST', '/api/v1/auth/refresh', body={'refreshToken': 'nope'}, expect=[401], ids=['EP-008'], case='invalid-401'))
    it.append(req('POST refresh admin', 'POST', '/api/v1/auth/refresh', body={'refreshToken': '{{rt_admin}}'}, expect=[200], ids=['EP-008'], case='rotate-200',
                  tests='const j = pm.response.json(); pm.collectionVariables.set("rt_admin_old", pm.collectionVariables.get("rt_admin"));\n'
                        'pm.collectionVariables.set("rt_admin", j.refreshToken); pm.collectionVariables.set("tok_admin", j.accessToken);\n'
                        'pm.test("rotated", () => pm.expect(j.refreshToken).to.not.eql(pm.collectionVariables.get("rt_admin_old")));'))
    it.append(req('POST forgot-password empty', 'POST', '/api/v1/auth/forgot-password', body={}, expect=[400], ids=['EP-004'], case='validation-400'))
    it.append(req('POST forgot-password unknown email (no mail sent)', 'POST', '/api/v1/auth/forgot-password', body={'email': 'nobody@e2e.invalid'},
                  expect=[202], ids=['EP-004'], case='accepted-202'))
    it.append(req('POST reset-password empty', 'POST', '/api/v1/auth/reset-password', body={}, expect=[400], ids=['EP-010'], case='validation-400'))
    # PasswordResetService.invalidToken() -> BadRequestException (400, decision O1 / E2E-D9): same answer for every invalid token
    it.append(req('POST reset-password bogus token', 'POST', '/api/v1/auth/reset-password', body={'token': 'bogus', 'newPassword': 'Another-Pass-123'},
                  expect=[400], ids=['EP-010'], case='invalid-400'))
    it.append(req('POST logout-all anonymous', 'POST', '/api/v1/auth/logout-all', expect=[401], ids=['EP-007'], case='anon-401'))
    it.append(req('POST logout anonymous, no body', 'POST', '/api/v1/auth/logout', expect=[200], ids=['EP-006'], case='noop-200'))
    return it

def session_end(req, ep_of):
    it = []
    it.append(req('POST refresh with rotated (old) admin token -> reuse', 'POST', '/api/v1/auth/refresh', body={'refreshToken': '{{rt_admin_old}}'},
                  expect=[401], ids=['EP-008'], case='reuse-401'))
    it.append(req('POST login admin again', 'POST', '/api/v1/auth/login', body={'username': 'e2e_admin', 'password': '{{pw_admin}}'},
                  expect=[200], ids=['EP-005'], case='login-200',
                  tests='const j = pm.response.json(); pm.collectionVariables.set("tok_admin", j.accessToken); pm.collectionVariables.set("rt_admin", j.refreshToken);'))
    it.append(req('POST logout admin', 'POST', '/api/v1/auth/logout', 'admin', body='{"refreshToken": "{{rt_admin}}"}', expect=[200], ids=['EP-006'], case='logout-200'))
    it.append(req('GET with logged-out access token', 'GET', '/api/v1/shipments', 'admin', expect=[401], ids=['EP-291'], case='revoked-401'))
    it.append(req('POST refresh with logged-out refresh token', 'POST', '/api/v1/auth/refresh', body={'refreshToken': '{{rt_admin}}'},
                  expect=[401], ids=['EP-008'], case='revoked-401'))
    it.append(req('POST login read user', 'POST', '/api/v1/auth/login', body={'username': 'e2e_read_{{rs}}', 'password': '{{pw_read}}'},
                  expect=[200], ids=['EP-005'], case='login-200', tests='pm.collectionVariables.set("tok_read", pm.response.json().accessToken);'))
    it.append(req('POST logout-all read user', 'POST', '/api/v1/auth/logout-all', 'read', expect=[200], ids=['EP-007'], case='logout-all-200'))
    return it

from flows_special import special  # noqa: E402,F401
