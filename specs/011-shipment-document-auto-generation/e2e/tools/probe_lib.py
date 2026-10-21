"""Minimal HTTP helpers (stdlib) for the e2e scripts."""
import json, uuid, pathlib, urllib.request, urllib.error
B = 'http://127.0.0.1:18080'

def call(m, p, body=None, tok=None, form=None, raw=False, headers_out=None):
    h, data = {}, None
    if tok: h['Authorization'] = 'Bearer ' + tok
    if body is not None: data = json.dumps(body).encode(); h['Content-Type'] = 'application/json'
    if form is not None:
        bnd = uuid.uuid4().hex; parts = []
        for k, v in form:
            if isinstance(v, pathlib.Path):
                ct = {'.png': 'image/png', '.pdf': 'application/pdf'}.get(v.suffix, 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
                parts.append(f'--{bnd}\r\nContent-Disposition: form-data; name="{k}"; filename="{v.name}"\r\nContent-Type: {ct}\r\n\r\n'.encode() + v.read_bytes() + b'\r\n')
            else:
                parts.append(f'--{bnd}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode())
        data = b''.join(parts) + f'--{bnd}--\r\n'.encode(); h['Content-Type'] = 'multipart/form-data; boundary=' + bnd
    r = urllib.request.Request(B + p, data=data, method=m, headers=h)
    try:
        with urllib.request.urlopen(r, timeout=120) as resp: c, b, hd = resp.status, resp.read(), resp.headers
    except urllib.error.HTTPError as e: c, b, hd = e.code, e.read(), e.headers
    if headers_out is not None: headers_out.append({'status': c, 'retry-after': hd.get('Retry-After')})
    if raw: return c, b
    try: return c, (json.loads(b) if b else None)
    except Exception: return c, b[:120]

def login(password, username='e2e_admin'):
    return call('POST', '/api/v1/auth/login', {'username': username, 'password': password})[1]['accessToken']
