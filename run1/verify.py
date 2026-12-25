"""Live checks for GET /api/v1/instructors?q=. Run from the repository root; reads the local admin from the .env given as argv[1]."""
import json, sys, time, urllib.error, urllib.parse, urllib.request, uuid

env = dict(l.strip().split('=', 1) for l in open(sys.argv[1], encoding='utf-8') if '=' in l and not l.startswith('#'))
env = {k: v.strip().strip('"\'') for k, v in env.items()}
NEW, OLD = 'http://localhost:8099', 'http://localhost:8080'

def call(base, method, path, token=None, body=None):
    headers = {'Content-Type': 'application/json', 'X-DPP-CSRF': '1'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    req = urllib.request.Request(base + path, json.dumps(body).encode() if body else None, headers, method=method)
    try:
        with urllib.request.urlopen(req) as r:
            return r.status, json.loads(r.read() or b'null')
    except urllib.error.HTTPError as e:
        return e.code, None

for _ in range(60):
    try:
        urllib.request.urlopen(NEW + '/q/openapi'); break
    except Exception:
        time.sleep(1)

admin = call(NEW, 'POST', '/api/v1/auth/login', body={'email': env['ADMIN_USER_NAME'], 'password': env['ADMIN_PASSWORD']})[1]['token']
password = uuid.uuid4().hex

def register(first, last):
    email = f'dpp98-{uuid.uuid4().hex[:8]}@example.com'
    status, _ = call(NEW, 'POST', '/api/v1/instructors', admin, {'email': email, 'password': password, 'firstName': first,
        'lastName': last, 'phone': None, 'licenseCertNumber': None, 'yearsExperience': 1, 'specialties': [], 'vehicleAssigned': None})
    print(f'POST /api/v1/instructors {first!r} {last!r} -> {status}')
    return email

ana = register('Ana', 'Lopez')
register('100%', 'DPP98')

def listed(base, q=None, token=admin):
    params = {'size': 100} | ({} if q is None else {'q': q})
    status, body = call(base, 'GET', '/api/v1/instructors?' + urllib.parse.urlencode(params), token)
    names = None if body is None else [f"{i['firstName']} {i['lastName']}" for i in body['items']]
    print(f"GET {base} q={q!r} -> {status}" + ('' if body is None else f" totalElements={body['totalElements']} names={names}"))
    return status, body

print('--- before: the running image without this change ignores q')
listed(OLD, 'ana lo')
print('--- after')
listed(NEW, 'ana lo')
listed(NEW, '  ANA LO  ')
listed(NEW, '%')
listed(NEW, '_')
listed(NEW, ana)
_, everyone = listed(NEW)
_, blank = listed(NEW, '   ')
print('blank q equals no q:', everyone == blank)
instructor = call(NEW, 'POST', '/api/v1/auth/login', body={'email': ana, 'password': password})[1]['token']
listed(NEW, 'ana', instructor)
listed(NEW, 'ana', None)
