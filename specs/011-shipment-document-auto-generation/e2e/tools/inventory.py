"""Static endpoint inventory of the Spring controllers (read-only). Usage: python -I inventory.py <repo> <out.json>"""
import json, re, sys, pathlib

repo = pathlib.Path(sys.argv[1]); out = pathlib.Path(sys.argv[2])
VERB = {'GetMapping': 'GET', 'PostMapping': 'POST', 'PutMapping': 'PUT', 'PatchMapping': 'PATCH', 'DeleteMapping': 'DELETE'}
ANN = re.compile(r'@(\w+)(\s*\((?:"[^"]*"|[^()"]|\((?:"[^"]*"|[^()"])*\))*\))?', re.S)
BASE_METHODS = {  # AbstractCrudController defaults, all denyAll()
    'list': ('GET', ''), 'getById': ('GET', '/{id}'), 'create': ('POST', ''), 'update': ('PUT', '/{id}'),
    'delete': ('DELETE', '/{id}'), 'listDeleted': ('GET', '/deleted'), 'purge': ('DELETE', '/{id}/purge')}

def strings(args):
    if not args: return ['']
    m = re.search(r'(?:value|path)\s*=\s*(\{[^}]*\}|"[^"]*")', args)
    src = m.group(1) if m else args
    s = re.findall(r'"([^"]*)"', src)
    return s or ['']

def strip_comments(t):
    t = re.sub(r'/\*.*?\*/', '', t, flags=re.S)
    return re.sub(r'(?m)//.*$', '', t)

rows = []
base_text = strip_comments((repo / 'src/main/java/com/almanara/edms/common/web/AbstractCrudController.java').read_text(encoding='utf-8'))
base_names = {}
for f in sorted((repo / 'src/main/java').rglob('*.java')):
    raw = f.read_text(encoding='utf-8')
    if not re.search(r'@(Rest)?Controller\b', raw): continue
    t = strip_comments(raw)
    cm = re.search(r'((?:@\w+(?:\s*\((?:"[^"]*"|[^()"]|\((?:"[^"]*"|[^()"])*\))*\))?\s*)*)public\s+(?:abstract\s+)?class\s+(\w+)([^{]*)\{', t)
    if not cm: continue
    cls_ann, cls, decl = cm.group(1), cm.group(2), cm.group(3)
    prefixes, cls_pre = [''], None
    for a in ANN.finditer(cls_ann):
        if a.group(1) == 'RequestMapping': prefixes = strings(a.group(2))
        if a.group(1) == 'PreAuthorize': cls_pre = strings(a.group(2))[0]
    body = t[cm.end():]
    crud = 'AbstractCrudController' in decl
    declared = set()
    # method = annotation block followed by a signature "public ... name(" (or protected)
    for mm in re.finditer(r'((?:@\w+(?:\s*\((?:"[^"]*"|[^()"]|\((?:"[^"]*"|[^()"])*\))*\))?\s*)+)(?:public|protected)\s+[^;{=]*?\b(\w+)\s*\(', body):
        anns, name = mm.group(1), mm.group(2)
        verbs, paths, pre = [], [''], None
        for a in ANN.finditer(anns):
            n, args = a.group(1), a.group(2)
            if n in VERB: verbs, paths = [VERB[n]], strings(args)
            elif n == 'RequestMapping' and args and 'method' in args:
                verbs = re.findall(r'RequestMethod\.(\w+)', args); paths = strings(args)
            elif n == 'PreAuthorize': pre = ' '.join(strings(args))
        if not verbs: continue
        declared.add(name)
        i = mm.end(); depth = 1; j = i
        while depth and j < len(body):
            depth += {'(': 1, ')': -1}.get(body[j], 0); j += 1
        params = ' '.join(body[i:j-1].split())
        line = raw[:raw.find(mm.group(0)[:40])].count('\n') + 1 if mm.group(0)[:40] in raw else None
        for p in prefixes:
            for sub in paths:
                for v in verbs:
                    rows.append({'controller': cls, 'file': str(f.relative_to(repo)).replace('\\', '/'), 'line': line,
                                 'method': v, 'path': (p + sub) or '/', 'handler': name,
                                 'preAuthorize': pre or cls_pre, 'origin': 'declared', 'params': params})
    if crud:
        for name, (v, sub) in BASE_METHODS.items():
            if name in declared: continue
            for p in prefixes:
                rows.append({'controller': cls, 'file': str(f.relative_to(repo)).replace('\\', '/'), 'line': None,
                             'method': v, 'path': p + sub, 'handler': name + ' (inherited)',
                             'preAuthorize': 'denyAll()', 'origin': 'inherited-denyAll'})
rows = [r for r in rows if r['controller'] != 'AbstractCrudController']
rows.sort(key=lambda r: (r['path'], r['method']))
for i, r in enumerate(rows, 1): r['id'] = f'EP-{i:03d}'
out.write_text(json.dumps(rows, indent=1), encoding='utf-8')
print(len(rows), 'endpoints;', sum(r['origin'] == 'declared' for r in rows), 'declared;',
      sum(r['origin'] != 'declared' for r in rows), 'inherited denyAll;',
      sum(1 for r in rows if not r['preAuthorize']), 'without @PreAuthorize')
for r in rows:
    if not r['preAuthorize']: print('  no-preauth', r['method'], r['path'], r['controller'])
