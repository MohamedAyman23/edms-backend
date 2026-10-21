"""Hand-written flows for the endpoints outside the standard CRUD pattern (and the CRUD controllers that need a
generated document / file first). Expected statuses cite the handler source; known defects are E2E-F1..F13 in ../../evidence.md
(the corresponding requests keep the contract expectation and therefore fail)."""
import json

POLL_PRE = 'if (pm.collectionVariables.get("poll_n")) { setTimeout(() => {}, 1500); }'
def poll_tests(var_terminal_js, max_n=40):
    return ('const n = Number(pm.collectionVariables.get("poll_n") || 0);\n'
            f'const done = ({var_terminal_js});\n'
            f'if (!done && n < {max_n}) {{ pm.collectionVariables.set("poll_n", n + 1); postman.setNextRequest(pm.info.requestName); }}\n'
            'else { pm.collectionVariables.unset("poll_n");\n'
            '  pm.test("reached terminal state", () => pm.expect(done).to.be.true); }')

def special(req, ep_of, RAND):
    def E(m, p): return ep_of(m, p)['id']
    out = []
    def F(name, items): out.append({'name': name, 'item': items})
    J = 'const j = pm.response.json();'
    def setv(var, expr='j.id'): return f'{J} pm.collectionVariables.set("{var}", {expr});'

    # ---------------- Spec 011: template chain, defaults, selection, custom values, bulk ----------------
    s = []
    p = '/api/v1/document-types'
    s.append(req('POST document type (bulk target)', 'POST', p, 'admin', body={'code': 'B{{rs}}', 'name': 'E2E Bulk {{rs}}', 'numberingPrefix': 'B{{c2}}'},
                 expect=[201], ids=[E('POST', p)], case='create-201', tests=setv('bt_id') + ' pm.collectionVariables.set("bt_code", j.code);'))
    s.append(req('POST document type (never published)', 'POST', p, 'admin', body={'code': 'N{{rs}}', 'name': 'E2E NoTpl {{rs}}', 'numberingPrefix': 'N{{c2}}'},
                 expect=[201], ids=[E('POST', p)], case='create-201', tests=setv('nt_id') + ' pm.collectionVariables.set("nt_code", j.code);'))
    up = '/api/v1/template-mapper/upload-and-analyze'
    s.append(req('POST upload-and-analyze not a workbook', 'POST', up, 'admin',
                 form=[('documentTypeId', '{{bt_id}}'), ('name', 'bad {{rs}}'), ('format', 'EXCEL'), ('file', 'file:files/not-a-workbook.xlsx')],
                 expect=[400], ids=[E('POST', up)], case='invalid-file-400'))
    s.append(req('POST upload-and-analyze', 'POST', up, 'admin',
                 form=[('documentTypeId', '{{bt_id}}'), ('name', 'tpl {{rs}}'), ('format', 'EXCEL'), ('file', 'file:files/template.xlsx')],
                 expect=[200], ids=[E('POST', up)], case='analyze-200',
                 tests=setv('file_id', 'j.fileId') + '\npm.test("labels detected, token cell not offered", () => { const l = j.detectedTexts.map(t => t.location); pm.expect(l).to.include("Packing List!A2"); pm.expect(l).to.not.include("Packing List!C2"); });'))
    cm = '/api/v1/template-mapper/create-from-mapping'
    mapping = {'fileId': '{{file_id}}', 'type': 'EXCEL', 'name': 'tpl {{rs}}', 'documentTypeId': '{{bt_id}}', 'format': 'EXCEL',
               'mappings': {'cell:B2': 'shipments.vessel'}, 'locationMap': {'cell:B2': 'Packing List!B2', 'cell:B3': 'Packing List!B3'},
               'runtimeMappings': {'cell:B3': {'defaultValue': 'dflt', 'label': 'Remark'}}}
    s.append(req('POST create-from-mapping empty', 'POST', cm, 'admin', body={}, expect=[400], ids=[E('POST', cm)], case='validation-400'))
    s.append(req('POST create-from-mapping', 'POST', cm, 'admin', body=mapping, expect=[200], ids=[E('POST', cm)], case='create-200',
                 tests=setv('tv_id', 'j.version.id') + ' pm.collectionVariables.set("tpl_id", j.version.templateId); pm.collectionVariables.set("tv_storage", j.version.storageKey);\n'
                       'pm.test("draft + valid", () => { pm.expect(j.version.status).to.eql("DRAFT"); pm.expect(j.validation.valid).to.be.true; });'))
    tv = '/api/v1/template-versions'
    s.append(req('GET version', 'GET', tv + '/{{tv_id}}', 'admin', expect=[200], ids=[E('GET', tv + '/{versionId}')], case='get-200'))
    s.append(req('GET version random', 'GET', tv + '/' + RAND, 'admin', expect=[404], ids=[E('GET', tv + '/{versionId}')], case='notfound-404'))
    s.append(req('GET version analysis', 'GET', tv + '/{{tv_id}}/analysis', 'admin', expect=[200], ids=[E('GET', tv + '/{versionId}/analysis')], case='get-200',
                 tests=f'{J} pm.test("token placed at B2", () => pm.expect(j.cells.find(c => c.location === "Packing List!B2").text).to.eql("{{{{shipments.vessel}}}}"));'))
    for sub in ('file', 'preview'):
        s.append(req(f'GET version {sub}', 'GET', tv + '/{{tv_id}}/' + sub, 'admin', expect=[200], ids=[E('GET', tv + '/{versionId}/' + sub)], case='download-200',
                     tests='pm.test("xlsx (zip) body", () => pm.expect(pm.response.stream.slice(0, 2).toString()).to.eql("PK"));'))
    s.append(req('GET latest published before publish', 'GET', tv + '/latest', 'admin', query=[('documentTypeId', '{{bt_id}}'), ('format', 'EXCEL')],
                 expect=[404], ids=[E('GET', tv + '/latest')], case='notfound-404'))
    s.append(req('GET versions of template', 'GET', tv + '/templates/{{tpl_id}}/versions', 'admin', expect=[200], ids=[E('GET', tv + '/templates/{templateId}/versions')], case='list-200',
                 tests=f'{J} pm.test("one draft", () => pm.expect(j.length).to.eql(1));'))
    s.append(req('POST bulk before publish -> item REJECTED/NO_TEMPLATE', 'POST', '/api/v1/shipments/{{sp_ship_id}}/bulk-document-generation', 'admin',
                 body={'items': [{'documentTypeId': '{{bt_id}}'}]}, expect=[200], ids=[E('POST', '/api/v1/shipments/{shipmentId}/bulk-document-generation')],
                 case='item-rejected-200', pre='',
                 tests=f'{J} pm.test("rejected NO_TEMPLATE", () => {{ pm.expect(j.items[0].outcome).to.eql("REJECTED"); pm.expect(j.items[0].reason).to.eql("NO_TEMPLATE"); }});'))
    s.append(req('PATCH publish as read user', 'PATCH', tv + '/{{tv_id}}/publish', 'read', expect=[403], ids=[E('PATCH', tv + '/{versionId}/publish')], case='read-403'))
    s.append(req('PATCH publish', 'PATCH', tv + '/{{tv_id}}/publish', 'admin', expect=[200], ids=[E('PATCH', tv + '/{versionId}/publish')], case='publish-200',
                 tests=f'{J} pm.test("PUBLISHED", () => pm.expect(j.status).to.eql("PUBLISHED"));'))
    s.append(req('GET latest published', 'GET', tv + '/latest', 'admin', query=[('documentTypeId', '{{bt_id}}'), ('format', 'EXCEL')],
                 expect=[200], ids=[E('GET', tv + '/latest')], case='get-200', tests=f'{J} pm.test("is the published version", () => pm.expect(j.id).to.eql(pm.collectionVariables.get("tv_id")));'))
    s.append(req('POST new draft version', 'POST', tv + '/templates/{{tpl_id}}/versions', 'admin', body={'sourceType': 'UPLOADED_EXCEL', 'storageKey': '{{tv_storage}}'},
                 expect=[200], ids=[E('POST', tv + '/templates/{templateId}/versions')], case='create-200', tests=setv('tv2_id')))
    s.append(req('POST new draft unsupported source type', 'POST', tv + '/templates/{{tpl_id}}/versions', 'admin', body={'sourceType': 'DESIGNER', 'definition': '{}'},
                 expect=[400], ids=[E('POST', tv + '/templates/{templateId}/versions')], case='validation-400'))
    s.append(req('DELETE draft version', 'DELETE', tv + '/{{tv2_id}}', 'admin', expect=[204], ids=[E('DELETE', tv + '/{versionId}')], case='delete-204'))
    s.append(req('DELETE published version refused', 'DELETE', tv + '/{{tv_id}}', 'admin', expect=[409], ids=[E('DELETE', tv + '/{versionId}')], case='published-409'))
    tw = '/api/v1/templates/with-version'
    s.append(req('POST templates/with-version unsupported source', 'POST', tw, 'admin',
                 body={'documentTypeId': '{{nt_id}}', 'name': 'tw {{rs}}', 'format': 'EXCEL', 'sourceType': 'DESIGNER', 'definition': '{}'},
                 expect=[400], ids=[E('POST', tw)], case='validation-400'))
    s.append(req('POST templates/with-version bad format', 'POST', tw, 'admin',
                 body={'documentTypeId': '{{nt_id}}', 'name': 'tw {{rs}}', 'format': 'PDF', 'sourceType': 'UPLOADED_EXCEL', 'storageKey': '{{tv_storage}}'},
                 expect=[400], ids=[E('POST', tw)], case='validation-400'))
    # TemplateStorageKeys.requireFor: a key must sit under templates/excel/<this type id>/ -> another type's key is refused
    s.append(req('POST templates/with-version with another type\'s storage key', 'POST', tw, 'admin',
                 body={'documentTypeId': '{{nt_id}}', 'name': 'tw {{rs}}', 'format': 'EXCEL', 'sourceType': 'UPLOADED_EXCEL', 'storageKey': '{{tv_storage}}'},
                 expect=[400], ids=[E('POST', tw)], case='foreign-key-400'))
    s.append(req('POST templates/with-version', 'POST', tw, 'admin',
                 body={'documentTypeId': '{{nt_id}}', 'name': 'tw {{rs}}', 'format': 'EXCEL', 'sourceType': 'UPLOADED_EXCEL', 'storageKey': 'templates/excel/{{nt_id}}/e2e-{{rs}}.xlsx'},
                 expect=[201], ids=[E('POST', tw)], case='create-201',
                 tests=f'{J} pm.test("draft only (type stays unpublished)", () => pm.expect(JSON.stringify(j)).to.include("DRAFT"));'))
    s.append(req('POST templates/with-version same type+format again', 'POST', tw, 'admin',
                 body={'documentTypeId': '{{nt_id}}', 'name': 'tw2 {{rs}}', 'format': 'EXCEL', 'sourceType': 'UPLOADED_EXCEL', 'storageKey': 'templates/excel/{{nt_id}}/e2e2-{{rs}}.xlsx'},
                 expect=[409], ids=[E('POST', tw)], case='conflict-409'))

    # shipment fixture for Spec 011 (created before the "bulk before publish" request runs: see ordering below)
    ship = [req('POST customer (bulk fixture)', 'POST', '/api/v1/customers', 'admin', body={'companyName': 'E2E Bulk Cust {{rs}}', 'email': 'bulk-{{rs}}@e2e.invalid'},
                expect=[201], ids=[E('POST', '/api/v1/customers')], case='create-201', tests=setv('sp_cust_id')),
            req('POST shipment (bulk fixture)', 'POST', '/api/v1/shipments', 'admin',
                body={'customerId': '{{sp_cust_id}}', 'vessel': 'MV BULK', 'blNumber': 'BLK{{rs}}'}, expect=[201],
                ids=[E('POST', '/api/v1/shipments')], case='create-201', tests=setv('sp_ship_id'))]
    s = ship + s

    d = '/api/v1/document-types/shipment-defaults'
    s.append(req('GET shipment defaults (admin, full readiness)', 'GET', d, 'admin', expect=[200], ids=[E('GET', d)], case='get-200'))
    s.append(req('PUT shipment defaults empty list', 'PUT', d, 'admin', body={'documentTypeIds': []}, expect=[400], ids=[E('PUT', d)], case='validation-400'))
    s.append(req('PUT shipment defaults unknown type', 'PUT', d, 'admin', body={'documentTypeIds': [RAND]}, expect=[400], ids=[E('PUT', d)], case='unknown-type-400'))
    s.append(req('PUT shipment defaults', 'PUT', d, 'admin', body='{"documentTypeIds": ["{{bt_id}}"]}', expect=[200], ids=[E('PUT', d)], case='replace-200',
                 tests=f'{J} pm.test("ready default", () => {{ pm.expect(j.map(x => x.id)).to.eql([pm.collectionVariables.get("bt_id")]); pm.expect(j[0].ready).to.be.true; }});'))
    s.append(req('PUT shipment defaults as read user', 'PUT', d, 'read', body='{"documentTypeIds": ["{{bt_id}}"]}', expect=[403], ids=[E('PUT', d)], case='read-403'))
    s.append(req('GET shipment defaults (read user: summary only)', 'GET', d, 'read', expect=[200], ids=[E('GET', d)], case='get-200',
                 tests=f'{J} pm.test("no readiness reason exposed without DOCUMENT_TYPE_READ? (read user holds it)", () => pm.expect(j.length).to.eql(1));'))
    sh = '/api/v1/shipments/{shipmentId}'
    S = '/api/v1/shipments/{{sp_ship_id}}'
    s.append(req('GET document-selection (defaults)', 'GET', S + '/document-selection', 'admin', expect=[200], ids=[E('GET', sh + '/document-selection')], case='get-200',
                 tests=f'{J} pm.test("DEFAULTS source", () => {{ pm.expect(j.source).to.eql("DEFAULTS"); pm.expect(j.generationAllowed).to.be.true; }});'))
    s.append(req('GET document-selection random shipment', 'GET', '/api/v1/shipments/' + RAND + '/document-selection', 'admin', expect=[404], ids=[E('GET', sh + '/document-selection')], case='notfound-404'))
    s.append(req('PUT document-selection 51 items', 'PUT', S + '/document-selection', 'admin', body={'documentTypeIds': [RAND] * 51}, expect=[400], ids=[E('PUT', sh + '/document-selection')], case='bounds-400'))
    s.append(req('PUT document-selection', 'PUT', S + '/document-selection', 'admin', body='{"documentTypeIds": ["{{bt_id}}"]}', expect=[200], ids=[E('PUT', sh + '/document-selection')], case='replace-200',
                 tests=f'{J} pm.test("SAVED", () => pm.expect(j.source).to.eql("SAVED"));'))
    s.append(req('DELETE document-selection', 'DELETE', S + '/document-selection', 'admin', expect=[204], ids=[E('DELETE', sh + '/document-selection')], case='reset-204'))
    s.append(req('GET document-selection after reset', 'GET', S + '/document-selection', 'admin', expect=[200], ids=[E('GET', sh + '/document-selection')], case='get-200',
                 tests=f'{J} pm.test("back to DEFAULTS", () => pm.expect(j.source).to.eql("DEFAULTS"));'))
    s.append(req('GET custom-values (empty)', 'GET', S + '/custom-values', 'admin', expect=[200], ids=[E('GET', sh + '/custom-values')], case='get-200',
                 tests=f'{J} pm.test("empty map", () => pm.expect(j).to.eql({{}}));'))
    s.append(req('PUT custom-values not an object', 'PUT', S + '/custom-values', 'admin', body='["a"]', expect=[400], ids=[E('PUT', sh + '/custom-values')], case='malformed-400'))
    s.append(req('PUT custom-values key too long', 'PUT', S + '/custom-values', 'admin', body={'k' * 101: 'v'}, expect=[400], ids=[E('PUT', sh + '/custom-values')], case='bounds-400'))
    s.append(req('PUT custom-values as read user', 'PUT', S + '/custom-values', 'read', body={'Remark': 'x'}, expect=[403], ids=[E('PUT', sh + '/custom-values')], case='read-403'))
    s.append(req('PUT custom-values', 'PUT', S + '/custom-values', 'admin', body={'Remark': 'from shipment', 'Only': 'shipment'}, expect=[200], ids=[E('PUT', sh + '/custom-values')], case='replace-200'))
    s.append(req('GET custom-values persisted', 'GET', S + '/custom-values', 'admin', expect=[200], ids=[E('GET', sh + '/custom-values')], case='get-200',
                 tests=f'{J} pm.test("persisted", () => pm.expect(j).to.eql({{"Remark": "from shipment", "Only": "shipment"}}));'))
    B = '/api/v1/shipments/{shipmentId}/bulk-document-generation'
    s.append(req('POST bulk empty items', 'POST', S + '/bulk-document-generation', 'admin', body={'items': []}, expect=[400], ids=[E('POST', B)], case='bounds-400'))
    s.append(req('POST bulk 51 items', 'POST', S + '/bulk-document-generation', 'admin', body={'items': [{'documentTypeId': RAND}] * 51}, expect=[400], ids=[E('POST', B)], case='bounds-400'))
    s.append(req('POST bulk duplicate types', 'POST', S + '/bulk-document-generation', 'admin', body='{"items": [{"documentTypeId": "{{bt_id}}"}, {"documentTypeId": "{{bt_id}}"}]}', expect=[400], ids=[E('POST', B)], case='duplicates-400'))
    s.append(req('POST bulk random shipment', 'POST', '/api/v1/shipments/' + RAND + '/bulk-document-generation', 'admin', body='{"items": [{"documentTypeId": "{{bt_id}}"}]}', expect=[404], ids=[E('POST', B)], case='notfound-404'))
    s.append(req('POST bulk as scoped user missing table reads', 'POST', S + '/bulk-document-generation', 'scoped', body='{"items": [{"documentTypeId": "{{bt_id}}"}]}',
                 expect=[403], ids=[E('POST', B)], case='strict-access-403',
                 tests=f'{J} pm.test("details list only authority names, incl. CUSTOMER_READ", () => {{ pm.expect(j.details).to.include("CUSTOMER_READ"); j.details.forEach(d => pm.expect(d).to.match(/^[A-Z_]+$/)); }});'))
    s.append(req('POST bulk as read user', 'POST', S + '/bulk-document-generation', 'read', body='{"items": [{"documentTypeId": "{{bt_id}}"}]}', expect=[403], ids=[E('POST', B)], case='read-403'))
    s.append(req('POST bulk (item options: WORD not published, wantsPdf, runtime values)', 'POST', S + '/bulk-document-generation', 'admin',
                 body='{"items": [{"documentTypeId": "{{bt_id}}", "wantsPdf": true, "runtimeValues": {"Remark": "from item"}}, {"documentTypeId": "{{nt_id}}"}]}',
                 expect=[202], ids=[E('POST', B)], case='bulk-202',
                 tests=f'{J} const a = j.items.find(i => i.documentTypeId === pm.collectionVariables.get("bt_id")); const b = j.items.find(i => i.documentTypeId === pm.collectionVariables.get("nt_id"));\n'
                       'pm.collectionVariables.set("bulk_doc_id", a.documentId);\n'
                       'pm.test("per-item outcomes", () => { pm.expect(a.outcome).to.eql("QUEUED"); pm.expect(a.origin).to.eql("BULK"); pm.expect(b.outcome).to.eql("REJECTED"); pm.expect(b.documentId == null).to.be.true; });'))
    R = '/api/v1/shipments/{shipmentId}/bulk-document-generation'
    s.append(req('GET reconcile until generated', 'GET', S + '/bulk-document-generation', 'admin', expect=[200], ids=[E('GET', R)], case='async-completed-200', pre=POLL_PRE,
                 tests=f'{J} const it = j.items.find(i => i.documentId === pm.collectionVariables.get("bulk_doc_id"));\n'
                       'pm.test("no-store", () => pm.expect(pm.response.headers.get("Cache-Control")).to.include("no-store"));\n'
                       + poll_tests('it && ["COMPLETED","FAILED"].includes(it.generationStatus)') +
                       '\nif (it && ["COMPLETED","FAILED"].includes(it.generationStatus)) pm.test("COMPLETED, not failed", () => { pm.expect(it.generationStatus).to.eql("COMPLETED"); pm.expect(it.documentStatus).to.eql("COMPLETED"); pm.expect(it.failed).to.be.false; });'))
    s.append(req('GET reconcile filtered by type', 'GET', S + '/bulk-document-generation', 'admin', query=[('documentTypeId', '{{nt_id}}')], expect=[200], ids=[E('GET', R)], case='filter-200',
                 tests=f'{J} pm.test("no document of the unpublished type", () => pm.expect(j.items.length).to.eql(0));'))
    s.append(req('GET reconcile as scoped user (SHIPMENT_READ+DOCUMENT_READ)', 'GET', S + '/bulk-document-generation', 'scoped', expect=[200], ids=[E('GET', R)], case='authorized-200'))
    s.append(req('GET reconcile random shipment', 'GET', '/api/v1/shipments/' + RAND + '/bulk-document-generation', 'admin', expect=[404], ids=[E('GET', R)], case='notfound-404'))
    s.append(req('GET bulk document: stored values and PDF', 'GET', '/api/v1/documents/{{bulk_doc_id}}', 'admin', expect=[200], ids=[E('GET', '/api/v1/documents/{id}')], case='side-effect-200',
                 tests=f'{J} pm.test("linked, PDF, item value wins, shipment-only value kept", () => {{ pm.expect(j.shipmentId).to.eql(pm.collectionVariables.get("sp_ship_id")); pm.expect(j.mimeType).to.eql("application/pdf"); pm.expect(j.runtimeValues.Remark).to.eql("from item"); pm.expect(j.runtimeValues.Only).to.eql("shipment"); }});'))
    s.append(req('POST bulk again -> ALREADY_EXISTS (idempotent)', 'POST', S + '/bulk-document-generation', 'admin', body='{"items": [{"documentTypeId": "{{bt_id}}"}]}',
                 expect=[200], ids=[E('POST', B)], case='idempotent-200',
                 tests=f'{J} pm.test("same document", () => {{ pm.expect(j.items[0].outcome).to.eql("ALREADY_EXISTS"); pm.expect(j.items[0].documentId).to.eql(pm.collectionVariables.get("bulk_doc_id")); }});'))
    RF = B + '/retry-failed'
    s.append(req('POST retry-failed (nothing failed)', 'POST', S + '/bulk-document-generation/retry-failed', 'admin', expect=[200], ids=[E('POST', RF)], case='noop-200',
                 tests=f'{J} pm.test("empty", () => pm.expect(j.items).to.eql([]));'))
    s.append(req('POST retry-failed malformed body', 'POST', S + '/bulk-document-generation/retry-failed', 'admin', body='{"wantsPdf": "maybe"}', expect=[400], ids=[E('POST', RF)], case='malformed-400'))
    s.append(req('POST retry-failed as read user', 'POST', S + '/bulk-document-generation/retry-failed', 'read', expect=[403], ids=[E('POST', RF)], case='read-403'))
    s.append(req('POST retry-failed random shipment', 'POST', '/api/v1/shipments/' + RAND + '/bulk-document-generation/retry-failed', 'admin', expect=[404], ids=[E('POST', RF)], case='notfound-404'))
    # scoped persona is created in this folder's first requests (see scoped_setup)
    F('Spec 011 bulk generation', scoped_setup(req, E) + s)

    # ---------------- generated documents ----------------
    g = []
    D = '/api/v1/documents'
    DOC = D + '/{{bulk_doc_id}}'
    g.append(req('GET document download (PDF)', 'GET', DOC + '/download', 'admin', expect=[200], ids=[E('GET', D + '/{id}/download')], case='download-200',
                 tests='pm.test("PDF bytes", () => pm.expect(pm.response.stream.slice(0, 4).toString()).to.eql("%PDF"));'))
    g.append(req('GET document download as read user (no DOCUMENT_DOWNLOAD)', 'GET', DOC + '/download', 'read', expect=[403], ids=[E('GET', D + '/{id}/download')], case='read-403'))
    g.append(req('GET presigned url', 'GET', DOC + '/presigned-url', 'admin', expect=[200], ids=[E('GET', D + '/{id}/presigned-url')], case='get-200'))
    g.append(req('GET presigned url too long', 'GET', DOC + '/presigned-url', 'admin', query=[('expirySeconds', '999999')], expect=[400], ids=[E('GET', D + '/{id}/presigned-url')], case='bounds-400'))
    g.append(req('GET data', 'GET', DOC + '/data', 'admin', expect=[200], ids=[E('GET', D + '/{id}/data')], case='get-200'))
    g.append(req('GET snapshot', 'GET', DOC + '/snapshot', 'admin', expect=[200], ids=[E('GET', D + '/{id}/snapshot')], case='get-200',
                 tests=f'{J} pm.test("custom values are not in the snapshot", () => pm.expect(JSON.stringify(j)).to.not.include("from shipment"));'))
    g.append(req('PUT snapshot on COMPLETED (not editable)', 'PUT', DOC + '/snapshot', 'admin', body=[{'tableName': 'shipments', 'rows': []}], expect=[409], ids=[E('PUT', D + '/{id}/snapshot')], case='not-editable-409'))
    g.append(req('PUT runtime-values on COMPLETED (not editable)', 'PUT', DOC + '/runtime-values', 'admin', body={'Remark': 'x'}, expect=[409], ids=[E('PUT', D + '/{id}/runtime-values')], case='not-editable-409'))
    g.append(req('PATCH status PROCESSING (system-only)', 'PATCH', DOC + '/status', 'admin', query=[('status', 'PROCESSING')], expect=[400], ids=[E('PATCH', D + '/{id}/status')], case='invalid-transition-400'))
    g.append(req('PATCH status bogus', 'PATCH', DOC + '/status', 'admin', query=[('status', 'NOPE')], expect=[400], ids=[E('PATCH', D + '/{id}/status')], case='bad-enum-400'))
    g.append(req('PATCH status APPROVED', 'PATCH', DOC + '/status', 'admin', query=[('status', 'APPROVED')], expect=[200], ids=[E('PATCH', D + '/{id}/status')], case='transition-200',
                 tests=f'{J} pm.test("APPROVED", () => pm.expect(j.status).to.eql("APPROVED"));'))
    g.append(req('POST requeue APPROVED (refused)', 'POST', DOC + '/requeue', 'admin', expect=[409], ids=[E('POST', D + '/{id}/requeue')], case='not-requeueable-409'))
    g.append(req('POST regenerate APPROVED (refused)', 'POST', DOC + '/regenerate', 'admin', form=[('file', 'file:files/template.xlsx')], expect=[409], ids=[E('POST', D + '/{id}/regenerate')], case='not-regeneratable-409'))
    # unified (manual) generation: draft + synced document
    G = D + '/generate'
    g.append(req('POST generate empty', 'POST', G, 'admin', body={}, expect=[400], ids=[E('POST', G)], case='validation-400'))
    g.append(req('POST generate', 'POST', G, 'admin', body='{"documentTypeId": "{{bt_id}}", "format": "EXCEL", "selections": [{"tableName": "shipments", "rowIds": ["{{sp_ship_id}}"], "fieldNames": ["vessel", "blNumber"]}], "wantsPdf": false}',
                 expect=[202], ids=[E('POST', G)], case='accepted-202', tests=setv('man_doc_id', 'j.document.id')))
    g.append(req('GET manual doc until generated', 'GET', D + '/{{man_doc_id}}', 'admin', expect=[200], ids=[E('GET', D + '/{id}')], case='async-completed-200', pre=POLL_PRE,
                 tests=f'{J}\n' + poll_tests('["COMPLETED","FAILED"].includes(j.status)') + '\nif (["COMPLETED","FAILED"].includes(j.status)) pm.test("COMPLETED", () => pm.expect(j.status).to.eql("COMPLETED"));'))
    g.append(req('PATCH unsync without confirm', 'PATCH', D + '/{{man_doc_id}}/unsync', 'admin', query=[('confirm', 'false')], expect=[400], ids=[E('PATCH', D + '/{id}/unsync')], case='confirm-400'))
    g.append(req('PATCH unsync', 'PATCH', D + '/{{man_doc_id}}/unsync', 'admin', query=[('confirm', 'true')], expect=[200], ids=[E('PATCH', D + '/{id}/unsync')], case='unsync-200',
                 tests=f'{J} pm.test("not synced", () => pm.expect(j.synced).to.be.false);'))
    g.append(req('POST regenerate COMPLETED with edited file', 'POST', D + '/{{man_doc_id}}/regenerate', 'admin', form=[('file', 'file:files/template.xlsx')], expect=[200], ids=[E('POST', D + '/{id}/regenerate')], case='regenerate-200'))
    # CRUD document created directly (DRAFT): data-editable paths
    g.append(req('POST document (DRAFT)', 'POST', D, 'admin', body='{"documentTypeId": "{{bt_id}}", "format": "EXCEL"}', expect=[201], ids=[E('POST', D)], case='create-201', tests=setv('draft_doc_id')))
    g.append(req('POST document unknown type', 'POST', D, 'admin', body={'documentTypeId': RAND, 'format': 'EXCEL'}, expect=[404], ids=[E('POST', D)], case='notfound-404'))
    g.append(req('POST document type without template', 'POST', D, 'admin', body='{"documentTypeId": "{{nt_id}}", "format": "EXCEL"}', expect=[409], ids=[E('POST', D)], case='no-template-409'))
    g.append(req('GET documents list', 'GET', D, 'admin', expect=[200], ids=[E('GET', D)], case='list-200'))
    g.append(req('PUT document (DRAFT)', 'PUT', D + '/{{draft_doc_id}}', 'admin', body='{"documentTypeId": "{{bt_id}}", "format": "EXCEL", "fileName": "renamed.xlsx"}', expect=[200], ids=[E('PUT', D + '/{id}')], case='update-200'))
    g.append(req('PUT runtime-values (DRAFT)', 'PUT', D + '/{{draft_doc_id}}/runtime-values', 'admin', body={'Remark': 'draft value'}, expect=[200], ids=[E('PUT', D + '/{id}/runtime-values')], case='update-200',
                 tests=f'{J} pm.test("stored", () => pm.expect(j.runtimeValues.Remark).to.eql("draft value"));'))
    # ShipmentService: the shipment link changes only while the document is a synced DRAFT (409 otherwise, by design)
    L = '/api/v1/shipments/{id}/documents/{documentId}'
    g.append(req('POST link synced DRAFT document to shipment', 'POST', S + '/documents/{{draft_doc_id}}', 'admin', expect=[200], ids=[E('POST', L)], case='link-200'))
    g.append(req('GET shipment lists linked document', 'GET', S, 'admin', expect=[200], ids=[E('GET', '/api/v1/shipments/{id}')], case='side-effect-200',
                 tests=f'{J} pm.test("linked", () => pm.expect(JSON.stringify(j)).to.include(pm.collectionVariables.get("draft_doc_id")));'))
    g.append(req('DELETE unlink document', 'DELETE', S + '/documents/{{draft_doc_id}}', 'admin', expect=[200], ids=[E('DELETE', L)], case='unlink-200'))
    g.append(req('DELETE unlink again', 'DELETE', S + '/documents/{{draft_doc_id}}', 'admin', expect=[404], ids=[E('DELETE', L)], case='notfound-404'))
    g.append(req('POST link random document', 'POST', S + '/documents/' + RAND, 'admin', expect=[404], ids=[E('POST', L)], case='notfound-404'))
    g.append(req('POST link synced DRAFT document again', 'POST', S + '/documents/{{draft_doc_id}}', 'admin', expect=[200], ids=[E('POST', L)], case='link-200'))
    snap = '[{"tableName": "shipments", "rows": [{"id": "{{sp_ship_id}}", "vessel": "MV EDIT", "blNumber": "BL-EDIT"}]}]'
    # a new document is synced: GeneratedDocumentService refuses data edits until it is unsynced (409, by design)
    g.append(req('PUT snapshot (DRAFT, synced -> refused)', 'PUT', D + '/{{draft_doc_id}}/snapshot', 'admin', body=snap, expect=[409], ids=[E('PUT', D + '/{id}/snapshot')], case='synced-409'))
    g.append(req('PATCH unsync DRAFT', 'PATCH', D + '/{{draft_doc_id}}/unsync', 'admin', query=[('confirm', 'true')], expect=[200], ids=[E('PATCH', D + '/{id}/unsync')], case='unsync-200'))
    g.append(req('DELETE unlink while unsynced (refused)', 'DELETE', S + '/documents/{{draft_doc_id}}', 'admin', expect=[409], ids=[E('DELETE', L)], case='unsynced-409'))
    g.append(req('PUT snapshot (DRAFT, unsynced)', 'PUT', D + '/{{draft_doc_id}}/snapshot', 'admin', body=snap, expect=[200], ids=[E('PUT', D + '/{id}/snapshot')], case='update-200'))
    g.append(req('GET snapshot persisted', 'GET', D + '/{{draft_doc_id}}/snapshot', 'admin', expect=[200], ids=[E('GET', D + '/{id}/snapshot')], case='side-effect-200',
                 tests='pm.test("edited row", () => pm.expect(pm.response.text()).to.include("MV EDIT"));'))
    g.append(req('PATCH status PENDING_APPROVAL without file', 'PATCH', D + '/{{draft_doc_id}}/status', 'admin', query=[('status', 'PENDING_APPROVAL')], expect=[409], ids=[E('PATCH', D + '/{id}/status')], case='not-generated-409'))
    DS = '/api/v1/document-selections'
    sel = '{"generatedDocumentId": "{{draft_doc_id}}", "tableName": "shipments", "rowIds": ["{{sp_ship_id}}"], "fieldNames": ["vessel"]}'
    g.append(req('POST document-selections by-document', 'POST', DS + '/by-document/{{draft_doc_id}}', 'admin', body='[' + sel + ']', expect=[200], ids=[E('POST', DS + '/by-document/{documentId}')], case='save-200'))
    g.append(req('GET document-selections by-document', 'GET', DS + '/by-document/{{draft_doc_id}}', 'admin', expect=[200], ids=[E('GET', DS + '/by-document/{documentId}')], case='get-200'))
    g.append(req('POST document-selection', 'POST', DS, 'admin', body=sel, expect=[201], ids=[E('POST', DS)], case='create-201', tests=setv('dsel_id')))
    g.append(req('POST document-selection empty', 'POST', DS, 'admin', body={}, expect=[400], ids=[E('POST', DS)], case='validation-400'))
    g.append(req('GET document-selection', 'GET', DS + '/{{dsel_id}}', 'admin', expect=[200], ids=[E('GET', DS + '/{id}')], case='get-200'))
    g.append(req('GET document-selections', 'GET', DS, 'admin', expect=[200], ids=[E('GET', DS)], case='list-200'))
    g.append(req('PUT document-selection', 'PUT', DS + '/{{dsel_id}}', 'admin', body=sel.replace('"vessel"', '"vessel", "blNumber"'), expect=[200], ids=[E('PUT', DS + '/{id}')], case='update-200'))
    g.append(req('DELETE document-selection', 'DELETE', DS + '/{{dsel_id}}', 'admin', expect=[204], ids=[E('DELETE', DS + '/{id}')], case='delete-204'))
    g.append(req('GET document-selections deleted', 'GET', DS + '/deleted', 'admin', expect=[200], ids=[E('GET', DS + '/deleted')], case='deleted-list-200'))
    g.append(req('DELETE document-selection purge', 'DELETE', DS + '/{{dsel_id}}/purge', 'admin', expect=[204], ids=[E('DELETE', DS + '/{id}/purge')], case='purge-204'))
    g.append(req('DELETE document-selections by-document', 'DELETE', DS + '/by-document/{{draft_doc_id}}', 'admin', expect=[204], ids=[E('DELETE', DS + '/by-document/{documentId}')], case='delete-204'))
    g.append(req('POST requeue DRAFT', 'POST', D + '/{{draft_doc_id}}/requeue', 'admin', expect=[202], ids=[E('POST', D + '/{id}/requeue')], case='accepted-202'))
    g.append(req('GET requeued doc until generated', 'GET', D + '/{{draft_doc_id}}', 'admin', expect=[200], ids=[E('GET', D + '/{id}')], case='async-completed-200', pre=POLL_PRE,
                 tests=f'{J}\n' + poll_tests('["COMPLETED","FAILED"].includes(j.status)') + '\nif (["COMPLETED","FAILED"].includes(j.status)) pm.test("COMPLETED from the edited snapshot", () => pm.expect(j.status).to.eql("COMPLETED"));'))
    # generated-document trash endpoints: DOCUMENT_VIEW_DELETED / DOCUMENT_PURGE are not seeded (DL-12) -> even admin 403
    g.append(req('DELETE document (soft)', 'DELETE', D + '/{{draft_doc_id}}', 'admin', expect=[204], ids=[E('DELETE', D + '/{id}')], case='delete-204'))
    g.append(req('GET documents/deleted (unseeded authority)', 'GET', D + '/deleted', 'admin', expect=[403], ids=[E('GET', D + '/deleted')], case='dl12-403'))
    g.append(req('DELETE document purge (unseeded authority)', 'DELETE', D + '/{{draft_doc_id}}/purge', 'admin', expect=[403], ids=[E('DELETE', D + '/{id}/purge')], case='dl12-403'))
    # financial documents
    FD = '/api/v1/financial-documents'
    g.append(req('GET financial-documents', 'GET', FD, 'admin', expect=[200], ids=[E('GET', FD)], case='list-200'))
    g.append(req('GET financial-document random', 'GET', FD + '/' + RAND, 'admin', expect=[404], ids=[E('GET', FD + '/{id}')], case='notfound-404'))
    g.append(req('GET financial-document by non-financial document', 'GET', FD + '/by-document/{{bulk_doc_id}}', 'admin', expect=[404], ids=[E('GET', FD + '/by-document/{documentId}')], case='notfound-404'))
    F('documents', g)

    # ---------------- numbering ----------------
    n = []
    NC = '/api/v1/numbering/configurations'
    n.append(req('GET numbering configurations', 'GET', NC, 'admin', expect=[200], ids=[E('GET', NC)], case='list-200'))
    n.append(req('GET numbering by type code', 'GET', NC + '/by-document-type/{{bt_code}}', 'admin', expect=[200], ids=[E('GET', NC + '/by-document-type/{documentTypeCode}')], case='get-200', tests=setv('nc_id')))
    n.append(req('GET numbering by unknown code', 'GET', NC + '/by-document-type/QNOPE', 'admin', expect=[404], ids=[E('GET', NC + '/by-document-type/{documentTypeCode}')], case='notfound-404'))
    n.append(req('GET numbering by id', 'GET', NC + '/{{nc_id}}', 'admin', expect=[200], ids=[E('GET', NC + '/{id}')], case='get-200'))
    n.append(req('POST numbering config for a type that has one', 'POST', NC, 'admin', body='{"documentTypeId": "{{bt_id}}", "prefix": "QX"}', expect=[409], ids=[E('POST', NC)], case='conflict-409'))
    n.append(req('POST numbering config empty', 'POST', NC, 'admin', body={}, expect=[400], ids=[E('POST', NC)], case='validation-400'))
    # NumberingService: an issued series cannot be changed or purged (409, by design) -> bulk type; positives on the unused type
    n.append(req('PUT numbering config with issued numbers (refused)', 'PUT', NC + '/{{nc_id}}', 'admin', body='{"documentTypeId": "{{bt_id}}", "prefix": "B{{c2}}", "padding": 5}', expect=[409], ids=[E('PUT', NC + '/{id}')], case='issued-409'))
    n.append(req('DELETE numbering config purge with issued numbers (refused)', 'DELETE', NC + '/{{nc_id}}/purge', 'admin', expect=[409], ids=[E('DELETE', NC + '/{id}/purge')], case='issued-409'))
    n.append(req('GET numbering of unused type', 'GET', NC + '/by-document-type/{{nt_code}}', 'admin', expect=[200], ids=[E('GET', NC + '/by-document-type/{documentTypeCode}')], case='get-200', tests=setv('nc2_id')))
    n.append(req('PUT numbering config (unused)', 'PUT', NC + '/{{nc2_id}}', 'admin', body='{"documentTypeId": "{{nt_id}}", "prefix": "N{{c2}}", "padding": 5}', expect=[200], ids=[E('PUT', NC + '/{id}')], case='update-200',
                 tests=f'{J} pm.test("padding", () => pm.expect(j.padding).to.eql(5));'))
    # Review R20/R21: an omitted or blank resetPolicy keeps the stored policy (it used to reset the series to NEVER)
    n.append(req('PUT numbering config resetPolicy YEARLY (unused)', 'PUT', NC + '/{{nc2_id}}', 'admin', body='{"documentTypeId": "{{nt_id}}", "prefix": "N{{c2}}", "resetPolicy": "YEARLY"}', expect=[200], ids=[E('PUT', NC + '/{id}')], case='update-200',
                 tests=f'{J} pm.test("yearly", () => pm.expect(j.resetPolicy).to.eql("YEARLY"));'))
    n.append(req('PUT numbering config without resetPolicy keeps it', 'PUT', NC + '/{{nc2_id}}', 'admin', body='{"documentTypeId": "{{nt_id}}", "prefix": "N{{c2}}"}', expect=[200], ids=[E('PUT', NC + '/{id}')], case='omitted-kept-200',
                 tests=f'{J} pm.test("still yearly, padding kept", () => {{ pm.expect(j.resetPolicy).to.eql("YEARLY"); pm.expect(j.padding).to.eql(5); }});'))
    n.append(req('PUT numbering config blank resetPolicy keeps it', 'PUT', NC + '/{{nc2_id}}', 'admin', body='{"documentTypeId": "{{nt_id}}", "prefix": "N{{c2}}", "resetPolicy": ""}', expect=[200], ids=[E('PUT', NC + '/{id}')], case='omitted-kept-200',
                 tests=f'{J} pm.test("still yearly", () => pm.expect(j.resetPolicy).to.eql("YEARLY"));'))
    NG = '/api/v1/numbering/generate/{documentTypeCode}'
    n.append(req('POST generate number', 'POST', '/api/v1/numbering/generate/{{bt_code}}', 'admin', expect=[200], ids=[E('POST', NG)], case='generate-200', tests=setv('num1', 'JSON.stringify(j)')))
    n.append(req('POST generate number again (advances)', 'POST', '/api/v1/numbering/generate/{{bt_code}}', 'admin', expect=[200], ids=[E('POST', NG)], case='generate-200',
                 tests=f'{J} pm.test("different number", () => pm.expect(JSON.stringify(j)).to.not.eql(pm.collectionVariables.get("num1")));'))
    n.append(req('POST generate number unknown code', 'POST', '/api/v1/numbering/generate/QNOPE', 'admin', expect=[404], ids=[E('POST', NG)], case='notfound-404'))
    n.append(req('GET numbering deleted', 'GET', NC + '/deleted', 'admin', expect=[200], ids=[E('GET', NC + '/deleted')], case='deleted-list-200'))
    n.append(req('DELETE numbering config (unused)', 'DELETE', NC + '/{{nc2_id}}', 'admin', expect=[204], ids=[E('DELETE', NC + '/{id}')], case='delete-204'))
    n.append(req('POST generate number with inactive numbering', 'POST', '/api/v1/numbering/generate/{{nt_code}}', 'admin', expect=[409], ids=[E('POST', NG)], case='inactive-409'))
    n.append(req('DELETE numbering config purge (unused)', 'DELETE', NC + '/{{nc2_id}}/purge', 'admin', expect=[204], ids=[E('DELETE', NC + '/{id}/purge')], case='purge-204'))
    n.append(req('DELETE numbering config random', 'DELETE', NC + '/' + RAND, 'admin', expect=[404], ids=[E('DELETE', NC + '/{id}')], case='notfound-404'))
    F('numbering', n)

    # ---------------- signatures ----------------
    sg = []
    SG = '/api/v1/signatures'
    sg.append(req('POST signature not an image', 'POST', SG, 'admin', form=[('label', 'bad'), ('file', 'file:files/gov.pdf')], expect=[400], ids=[E('POST', SG)], case='invalid-file-400'))
    sg.append(req('POST signature', 'POST', SG, 'admin', form=[('label', 'sig {{rs}}'), ('file', 'file:files/signature.png')], expect=[201], ids=[E('POST', SG)], case='create-201', tests=setv('sig_id')))
    sg.append(req('GET my signatures', 'GET', SG, 'admin', expect=[200], ids=[E('GET', SG)], case='list-200'))
    sg.append(req('GET signature image', 'GET', SG + '/{{sig_id}}/image', 'admin', expect=[200], ids=[E('GET', SG + '/{id}/image')], case='download-200'))
    sg.append(req('GET signature image of another user (read user)', 'GET', SG + '/{{sig_id}}/image', 'read', expect=[404], ids=[E('GET', SG + '/{id}/image')], case='owner-scoped-404'))
    sg.append(req('PUT signature label', 'PUT', SG + '/{{sig_id}}', 'admin', body={'label': 'sig upd'}, expect=[200], ids=[E('PUT', SG + '/{id}')], case='update-200'))
    sg.append(req('PUT signature blank label', 'PUT', SG + '/{{sig_id}}', 'admin', body={'label': ''}, expect=[400], ids=[E('PUT', SG + '/{id}')], case='validation-400'))
    sg.append(req('PATCH signature default', 'PATCH', SG + '/{{sig_id}}/default', 'admin', expect=[200], ids=[E('PATCH', SG + '/{id}/default')], case='update-200'))
    sg.append(req('DELETE signature', 'DELETE', SG + '/{{sig_id}}', 'admin', expect=[204], ids=[E('DELETE', SG + '/{id}')], case='delete-204'))
    sg.append(req('GET signatures deleted', 'GET', SG + '/deleted', 'admin', expect=[200], ids=[E('GET', SG + '/deleted')], case='deleted-list-200'))
    sg.append(req('DELETE signature purge', 'DELETE', SG + '/{{sig_id}}/purge', 'admin', expect=[204], ids=[E('DELETE', SG + '/{id}/purge')], case='purge-204'))
    sg.append(req('DELETE signature random', 'DELETE', SG + '/' + RAND, 'admin', expect=[404], ids=[E('DELETE', SG + '/{id}')], case='notfound-404'))
    F('signatures', sg)

    # ---------------- government files ----------------
    gf = []
    GF = '/api/v1/shipments/{shipmentId}/government-files'
    GS = S + '/government-files'
    gf.append(req('POST upload government file', 'POST', GS, 'admin', form=[('file', 'file:files/gov.pdf'), ('description', 'customs')], expect=[200], ids=[E('POST', GF)], case='upload-200', tests=setv('gf_id')))
    gf.append(req('POST upload without file', 'POST', GS, 'admin', form=[('description', 'x')], expect=[400], ids=[E('POST', GF)], case='missing-part-400'))
    # E2E-F8 (fixed): GovernmentFileService.create refuses JSON creation with BadRequestException (400) naming the upload
    gf.append(req('POST government-files/create (JSON)', 'POST', GS + '/create', 'admin', body={'fileName': 'x.pdf', 'fileType': 'PDF'}, expect=[400], ids=[E('POST', GF + '/create')], case='refused-400',
                  tests=f'{J} pm.test("points to the multipart upload", () => pm.expect(j.message).to.include("multipart/form-data"));'))
    gf.append(req('GET government files', 'GET', GS, 'admin', expect=[200], ids=[E('GET', GF)], case='list-200'))
    gf.append(req('GET government files filtered PDF', 'GET', GS + '/filtered', 'admin', query=[('fileType', 'PDF')], expect=[200], ids=[E('GET', GF + '/filtered')], case='filter-200',
                 tests=f'{J} pm.test("one PDF", () => pm.expect(j.content.length).to.eql(1));'))
    gf.append(req('GET government files filtered bad type', 'GET', GS + '/filtered', 'admin', query=[('fileType', 'NOPE')], expect=[400], ids=[E('GET', GF + '/filtered')], case='bad-enum-400'))
    gf.append(req('GET government file', 'GET', GS + '/{{gf_id}}', 'admin', expect=[200], ids=[E('GET', GF + '/{id}')], case='get-200'))
    gf.append(req('GET government file download', 'GET', GS + '/{{gf_id}}/download', 'admin', expect=[200], ids=[E('GET', GF + '/{fileId}/download')], case='download-200',
                 tests='pm.test("same bytes", () => pm.expect(pm.response.stream.slice(0, 4).toString()).to.eql("%PDF"));'))
    gf.append(req('PUT government file', 'PUT', GS + '/{{gf_id}}', 'admin', body={'fileName': 'gov-renamed.pdf', 'fileType': 'PDF', 'description': 'upd'}, expect=[200], ids=[E('PUT', GF + '/{id}')], case='update-200'))
    # E2E-F13: a file is reached only through its own shipment; another shipment's file is the same 404 as an unknown id
    OS = '/api/v1/shipments/{{gf_other_ship_id}}/government-files'
    gf.append(req('POST shipment (other, for F13)', 'POST', '/api/v1/shipments', 'admin',
                  body={'customerId': '{{sp_cust_id}}', 'vessel': 'MV OTHER', 'blNumber': 'BLO{{rs}}'}, expect=[201],
                  ids=[E('POST', '/api/v1/shipments')], case='create-201', tests=setv('gf_other_ship_id')))
    gf.append(req('POST upload government file (other shipment)', 'POST', OS, 'admin', form=[('file', 'file:files/gov.pdf')], expect=[200], ids=[E('POST', GF)], case='upload-200', tests=setv('gf_other_id')))
    gf.append(req('GET other shipment file via this shipment', 'GET', GS + '/{{gf_other_id}}', 'admin', expect=[404], ids=[E('GET', GF + '/{id}')], case='cross-shipment-404'))
    gf.append(req('GET other shipment file download via this shipment', 'GET', GS + '/{{gf_other_id}}/download', 'admin', expect=[404], ids=[E('GET', GF + '/{fileId}/download')], case='cross-shipment-404'))
    gf.append(req('PUT other shipment file via this shipment', 'PUT', GS + '/{{gf_other_id}}', 'admin', body={'fileName': 'hijack.pdf', 'fileType': 'PDF'}, expect=[404], ids=[E('PUT', GF + '/{id}')], case='cross-shipment-404'))
    gf.append(req('DELETE other shipment file via this shipment', 'DELETE', GS + '/{{gf_other_id}}', 'admin', expect=[404], ids=[E('DELETE', GF + '/{id}')], case='cross-shipment-404'))
    gf.append(req('GET other shipment file unchanged', 'GET', OS + '/{{gf_other_id}}', 'admin', expect=[200], ids=[E('GET', GF + '/{id}')], case='get-200',
                  tests=f'{J} pm.test("not renamed, still active", () => {{ pm.expect(j.fileName).to.eql("gov.pdf"); pm.expect(j.active).to.be.true; }});'))
    gf.append(req('GET government files lists only this shipment', 'GET', GS, 'admin', expect=[200], ids=[E('GET', GF)], case='scoped-list-200',
                  tests=f'{J} pm.test("only this shipment", () => {{ pm.expect(j.content.length).to.be.above(0); j.content.forEach(f => pm.expect(f.shipmentId).to.eql(pm.collectionVariables.get("sp_ship_id"))); }});'))
    gf.append(req('DELETE government file', 'DELETE', GS + '/{{gf_id}}', 'admin', expect=[204], ids=[E('DELETE', GF + '/{id}')], case='delete-204'))
    gf.append(req('GET deleted government file download', 'GET', GS + '/{{gf_id}}/download', 'admin', expect=[404], ids=[E('GET', GF + '/{fileId}/download')], case='deleted-404'))
    gf.append(req('GET government files deleted', 'GET', GS + '/deleted', 'admin', expect=[200], ids=[E('GET', GF + '/deleted')], case='deleted-list-200'))
    gf.append(req('DELETE government file purge via other shipment', 'DELETE', OS + '/{{gf_id}}/purge', 'admin', expect=[404], ids=[E('DELETE', GF + '/{id}/purge')], case='cross-shipment-404'))
    gf.append(req('DELETE government file purge', 'DELETE', GS + '/{{gf_id}}/purge', 'admin', expect=[204], ids=[E('DELETE', GF + '/{id}/purge')], case='purge-204'))
    F('government files', gf)

    # ---------------- shipments extras ----------------
    se = []
    ST = '/api/v1/shipments/{id}/status'
    se.append(req('PATCH shipment status bogus', 'PATCH', S + '/status', 'admin', query=[('status', 'NOPE')], expect=[400], ids=[E('PATCH', ST)], case='bad-enum-400'))
    se.append(req('PATCH shipment status DELIVERED (skip)', 'PATCH', S + '/status', 'admin', query=[('status', 'DELIVERED')], expect=[400], ids=[E('PATCH', ST)], case='invalid-transition-400'))
    se.append(req('PATCH shipment status CONFIRMED', 'PATCH', S + '/status', 'admin', query=[('status', 'CONFIRMED')], expect=[200], ids=[E('PATCH', ST)], case='transition-200',
                  tests=f'{J} pm.test("CONFIRMED", () => pm.expect(j.status).to.eql("CONFIRMED"));'))
    se.append(req('GET custom-values survive status change (data-loss guard)', 'GET', S + '/custom-values', 'admin', expect=[200], ids=[E('GET', sh + '/custom-values')], case='side-effect-200',
                  tests=f'{J} pm.test("kept", () => pm.expect(j.Remark).to.eql("from shipment"));'))
    se.append(req('PUT shipment (custom values not in DTO)', 'PUT', S, 'admin', body='{"customerId": "{{sp_cust_id}}", "vessel": "MV BULK 2", "blNumber": "BLK{{rs}}"}', expect=[200], ids=[E('PUT', '/api/v1/shipments/{id}')], case='update-200'))
    se.append(req('GET custom-values survive shipment PUT', 'GET', S + '/custom-values', 'admin', expect=[200], ids=[E('GET', sh + '/custom-values')], case='side-effect-200',
                  tests=f'{J} pm.test("kept", () => pm.expect(j.Only).to.eql("shipment"));'))
    F('shipments extras', se)

    # ---------------- master data / finance / hr / security extras ----------------
    x = []
    x.append(req('PATCH bank primary', 'PATCH', '/api/v1/banks/{{bank_id}}/primary', 'admin', expect=[200], ids=[E('PATCH', '/api/v1/banks/{id}/primary')], case='update-200',
                 tests=f'{J} pm.test("primary", () => pm.expect(j.isPrimary === true || j.primary === true).to.be.true);'))
    x.append(req('PATCH bank primary random', 'PATCH', '/api/v1/banks/' + RAND + '/primary', 'admin', expect=[404], ids=[E('PATCH', '/api/v1/banks/{id}/primary')], case='notfound-404'))
    x.append(req('GET active company (the lifecycle company is active)', 'GET', '/api/v1/companies/active', 'admin', expect=[200], ids=[E('GET', '/api/v1/companies/active')], case='get-200'))
    x.append(req('GET customers with totals', 'GET', '/api/v1/customers/with-totals', 'admin', expect=[200], ids=[E('GET', '/api/v1/customers/with-totals')], case='list-200'))
    x.append(req('GET customer orders', 'GET', '/api/v1/customers/{{customer_id}}/orders', 'admin', expect=[200], ids=[E('GET', '/api/v1/customers/{id}/orders')], case='list-200'))
    x.append(req('GET customer orders random', 'GET', '/api/v1/customers/' + RAND + '/orders', 'admin', expect=[404], ids=[E('GET', '/api/v1/customers/{id}/orders')], case='notfound-404'))
    x.append(req('GET order by number', 'GET', '/api/v1/orders/{{order_id}}', 'admin', expect=[200], ids=[E('GET', '/api/v1/orders/{id}')], case='get-200', tests=setv('order_no', 'j.orderNumber')))
    x.append(req('GET order by number (lookup)', 'GET', '/api/v1/orders/by-number/{{order_no}}', 'admin', expect=[200], ids=[E('GET', '/api/v1/orders/by-number/{orderNumber}')], case='get-200'))
    x.append(req('GET order by unknown number', 'GET', '/api/v1/orders/by-number/NOPE-1', 'admin', expect=[404], ids=[E('GET', '/api/v1/orders/by-number/{orderNumber}')], case='notfound-404'))
    OW = '/api/v1/orders/with-customer'
    x.append(req('POST order with customer', 'POST', OW, 'admin', body={'customer': {'companyName': 'E2E OWC {{rs}}', 'email': 'owc-{{rs}}@e2e.invalid'},
                 'order': {'orderType': 'PURCHASE', 'currency': 'USD', 'items': [{'productName': 'Lemons', 'unitOfMeasure': 'KG', 'quantity': 1, 'unitPrice': 1}]}},
                 expect=[201], ids=[E('POST', OW)], case='create-201'))
    x.append(req('POST order with customer invalid', 'POST', OW, 'admin', body={'customer': {}, 'order': {}}, expect=[400], ids=[E('POST', OW)], case='validation-400'))
    x.append(req('GET finance settings', 'GET', '/api/v1/finance-settings', 'admin', expect=[200], ids=[E('GET', '/api/v1/finance-settings')], case='get-200'))
    x.append(req('PUT finance settings invalid month', 'PUT', '/api/v1/finance-settings', 'admin', body={'baseCurrency': 'EGP', 'fiscalYearStartMonth': 13}, expect=[400], ids=[E('PUT', '/api/v1/finance-settings')], case='validation-400'))
    x.append(req('PUT finance settings', 'PUT', '/api/v1/finance-settings', 'admin', body={'baseCurrency': 'EGP', 'fiscalYearStartMonth': 7, 'defaultVatRate': 14}, expect=[200], ids=[E('PUT', '/api/v1/finance-settings')], case='update-200',
                 tests=f'{J} pm.test("month", () => pm.expect(j.fiscalYearStartMonth).to.eql(7));'))
    x.append(req('GET finance summary', 'GET', '/api/v1/finance/summary', 'admin', expect=[200], ids=[E('GET', '/api/v1/finance/summary')], case='get-200'))
    x.append(req('POST finance summary recalculate', 'POST', '/api/v1/finance/summary/recalculate', 'admin', expect=[200], ids=[E('POST', '/api/v1/finance/summary/recalculate')], case='recalc-200'))
    for r in ('dashboard', 'documents', 'shipments'):
        x.append(req(f'GET report {r}', 'GET', '/api/v1/reports/' + r, 'admin', expect=[200], ids=[E('GET', '/api/v1/reports/' + r)], case='get-200'))
    x.append(req('GET setting by key', 'GET', '/api/v1/settings/key/e2e.setting.{{rs}}', 'admin', expect=[200], ids=[E('GET', '/api/v1/settings/key/{key}')], case='get-200',
                 tests='pm.test("value", () => pm.expect(pm.response.text()).to.include("v2"));'))
    x.append(req('GET setting by unknown key', 'GET', '/api/v1/settings/key/e2e.nope', 'admin', expect=[404], ids=[E('GET', '/api/v1/settings/key/{key}')], case='notfound-404'))
    x.append(req('PATCH employee terminate', 'PATCH', '/api/v1/employees/{{employee_id}}/terminate', 'admin', query=[('terminationDate', '2026-10-20'), ('reason', 'e2e')], expect=[200], ids=[E('PATCH', '/api/v1/employees/{id}/terminate')], case='terminate-200'))
    x.append(req('PATCH employee terminate bad date', 'PATCH', '/api/v1/employees/{{employee_id}}/terminate', 'admin', query=[('terminationDate', 'not-a-date')], expect=[400], ids=[E('PATCH', '/api/v1/employees/{id}/terminate')], case='validation-400'))
    RP = '/api/v1/roles/{id}/permissions'
    x.append(req('POST role permissions add', 'POST', '/api/v1/roles/{{role_id}}/permissions', 'admin', body='{{read_perm_first}}', expect=[200], ids=[E('POST', RP)], case='update-200',
                 pre='pm.collectionVariables.set("read_perm_first", JSON.stringify([JSON.parse(pm.collectionVariables.get("read_perm_ids"))[0]]));',
                 tests=f'{J} pm.test("granted", () => pm.expect(j.permissions.length || (j.permissionIds || []).length).to.be.above(0));'))
    x.append(req('PATCH role permissions remove', 'PATCH', '/api/v1/roles/{{role_id}}/permissions', 'admin', body='{"add": [], "remove": {{read_perm_first}}}', expect=[200], ids=[E('PATCH', RP)], case='update-200'))
    x.append(req('DELETE role permissions (body)', 'DELETE', '/api/v1/roles/{{role_id}}/permissions', 'admin', body='{{read_perm_first}}', expect=[200], ids=[E('DELETE', RP)], case='update-200'))
    x.append(req('POST role permissions unknown id', 'POST', '/api/v1/roles/{{role_id}}/permissions', 'admin', body=[RAND], expect=[404], ids=[E('POST', RP)], case='unknown-permission-404'))
    x.append(req('POST ADMINISTRATOR role permissions as read user', 'POST', '/api/v1/roles/{{role_id}}/permissions', 'read', body='{{read_perm_first}}', expect=[403], ids=[E('POST', RP)], case='read-403'))
    US = '/api/v1/users/{id}/status'
    x.append(req('PATCH user status bogus', 'PATCH', '/api/v1/users/{{user_none_id}}/status', 'admin', body={'status': 'NOPE'}, expect=[400], ids=[E('PATCH', US)], case='bad-enum-400'))
    x.append(req('PATCH own status (self-lock refused)', 'PATCH', '/api/v1/users/{{admin_id}}/status', 'admin', body={'status': 'DISABLED'}, expect=[409], ids=[E('PATCH', US)], case='self-409',
                 pre=''))
    x.append(req('PATCH user status DISABLED', 'PATCH', '/api/v1/users/{{user_none_id}}/status', 'admin', body={'status': 'DISABLED'}, expect=[200], ids=[E('PATCH', US)], case='update-200'))
    x.append(req('disabled user token rejected', 'GET', '/api/v1/shipments', 'none', expect=[401], ids=[E('GET', '/api/v1/shipments')], case='disabled-401'))
    x.append(req('disabled user cannot log in', 'POST', '/api/v1/auth/login', body={'username': 'e2e_none_{{rs}}', 'password': '{{pw_none}}'}, expect=[401], ids=['EP-005'], case='disabled-401'))
    x.append(req('PATCH user status ENABLED', 'PATCH', '/api/v1/users/{{user_none_id}}/status', 'admin', body={'status': 'ENABLED'}, expect=[200], ids=[E('PATCH', US)], case='update-200'))
    A = '/api/v1/audit-logs'
    x.append(req('GET audit logs', 'GET', A, 'admin', query=[('size', '5')], expect=[200], ids=[E('GET', A)], case='list-200', tests=setv('audit_id', 'j.content[0].id')))
    x.append(req('GET audit log by id', 'GET', A + '/{{audit_id}}', 'admin', expect=[200], ids=[E('GET', A + '/{id}')], case='get-200'))
    x.append(req('GET audit log random', 'GET', A + '/' + RAND, 'admin', expect=[404], ids=[E('GET', A + '/{id}')], case='notfound-404'))
    x.append(req('GET audit trail of the bulk shipment custom values', 'GET', '/api/v1/audit-logs/entity/Shipment/{{sp_ship_id}}', 'admin', expect=[200], ids=[E('GET', A + '/entity/{entityType}/{entityId}')], case='side-effect-200',
                 tests=f'{J} pm.test("CUSTOM_VALUES_UPDATE audited, values not stored in clear", () => {{ const a = j.filter(e => e.action === "CUSTOM_VALUES_UPDATE"); pm.expect(a.length).to.be.above(0); pm.expect(JSON.stringify(a)).to.not.include("from shipment"); }});'))
    E1 = '/api/v1/emails'
    x.append(req('POST emails empty', 'POST', E1, 'admin', body={}, expect=[400], ids=[E('POST', E1)], case='validation-400'))
    x.append(req('POST emails multi-line subject', 'POST', E1, 'admin', body={'to': [{'address': 'a@e2e.invalid'}], 'subject': 'a\nb', 'bodyHtml': 'x'}, expect=[400], ids=[E('POST', E1)], case='header-injection-400'))
    for e in ('/api/v1/email/send/async', '/api/v1/email/send/sync'):
        x.append(req(f'POST {e} invalid address', 'POST', e, 'admin', body={'to': 'not-an-email', 'templateName': 'x', 'variables': {}}, expect=[400], ids=[E('POST', e)], case='validation-400'))
    F('other special endpoints', x)
    return out

def scoped_setup(req, E):
    """A persona with DOCUMENT_GENERATE, SHIPMENT_READ and DOCUMENT_READ only: passes @PreAuthorize of the bulk POST
    but lacks the table reads (CUSTOMER_READ, ...) -> the strict 403 with details (Spec 011 contract)."""
    it = []
    it.append(req('GET admin id (me)', 'GET', '/api/v1/users', 'admin', query=[('search', 'e2e_admin')], expect=[200], ids=[E('GET', '/api/v1/users')], case='list-200',
                  tests='const j = pm.response.json(); pm.collectionVariables.set("admin_id", j.content.find(u => u.username === "e2e_admin").id);'))
    it.append(req('GET permissions for scoped role', 'GET', '/api/v1/permissions', 'admin', query=[('size', '1000')], expect=[200], ids=[E('GET', '/api/v1/permissions')], case='list-200',
                  tests='const all = pm.response.json().content; const want = ["DOCUMENT_GENERATE","SHIPMENT_READ","DOCUMENT_READ"];\n'
                        'pm.collectionVariables.set("scoped_perm_ids", JSON.stringify(all.filter(p => want.includes(p.name)).map(p => p.id)));'))
    it.append(req('POST role e2e_scoped', 'POST', '/api/v1/roles', 'admin', body='{"name": "E2E_SCOPED_{{rs}}", "permissionIds": {{scoped_perm_ids}}, "hrAssignable": false}',
                  expect=[201], ids=[E('POST', '/api/v1/roles')], case='create-201', tests='pm.collectionVariables.set("role_scoped_id", pm.response.json().id);'))
    it.append(req('POST user e2e_scoped', 'POST', '/api/v1/users', 'admin',
                  body='{"username": "e2e_scoped_{{rs}}", "email": "scoped-{{rs}}@e2e.invalid", "password": "{{pw_user}}", "fullName": "E2E scoped", "roleIds": ["{{role_scoped_id}}"]}',
                  expect=[201], ids=[E('POST', '/api/v1/users')], case='create-201'))
    it.append(req('POST login e2e_scoped', 'POST', '/api/v1/auth/login', body={'username': 'e2e_scoped_{{rs}}', 'password': '{{pw_user}}'}, expect=[200], ids=['EP-005'], case='login-200',
                  tests='pm.collectionVariables.set("tok_scoped", pm.response.json().accessToken);'))
    return it
