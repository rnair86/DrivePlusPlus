import json, os, sys, urllib.request, urllib.parse, urllib.error
B = 'http://localhost:18081/api/v1'
failures = []
token = None

def call(method, path, body=None, show=None):
    req = urllib.request.Request(B + path, method=method, data=json.dumps(body).encode() if body else None)
    req.add_header('Content-Type', 'application/json')
    if token: req.add_header('Authorization', 'Bearer ' + token)
    try:
        with urllib.request.urlopen(req) as r: status, data = r.status, json.load(r)
    except urllib.error.HTTPError as e: status, data = e.code, json.load(e)
    if show is not None:
        shown = dict(body, password='<redacted>') if body and 'password' in body else body
        print(f'\n## {show}\n$ {method} /api/v1{path}' + (f'\n{json.dumps(shown)}' if shown else '') + f'\nHTTP {status}\n{json.dumps(data)}')
    return status, data

def check(name, ok):
    print(('PASS ' if ok else 'FAIL ') + name)
    if not ok: failures.append(name)

_, login = call('POST', '/auth/login', {'email': 'admin@example.com', 'password': os.environ['DPP_BOOTSTRAP_ADMIN_PASSWORD']})
if 'token' not in login: sys.exit(f'login failed: {_} {login}')
token = login['token']

def student(first, last, email, dob='2000-05-10', guardian=None, show=None):
    return call('POST', '/students', {'email': email, 'password': 'synthetic-pass-1', 'firstName': first, 'lastName': last,
        'phone': '555-0100', 'dateOfBirth': dob, 'guardianContact': guardian}, show)

_, priya = student('Priya', 'Shah', 'priya@example.com', show='AC2 register returns account fields')
student('Zara', 'Shah', 'zara.shah@example.com')
student('Priya', 'Anand', 'priya.anand@example.com')

s, d = call('GET', '/students?q=priya+shah', show='AC1 search by full name')
check('AC1 full name', s == 200 and [i['email'] for i in d['items']] == ['priya@example.com']
      and all(d['items'][0][k] is not None for k in ('email', 'status', 'phone', 'dateOfBirth'))
      and 'guardianContact' in d['items'][0])
s, d = call('GET', '/students?q=priya@example.com', show='AC1 search by email')
check('AC1 email', s == 200 and [i['userId'] for i in d['items']] == [priya['userId']])
s, d = call('GET', '/students?q=', show='AC1 ordering by last name, first name')
check('AC1 order', [(i['lastName'], i['firstName']) for i in d['items']] == [('Anand', 'Priya'), ('Shah', 'Priya'), ('Shah', 'Zara')])

s, d = call('GET', f"/students/{priya['userId']}", show='AC2 student by id')
check('AC2 get', s == 200 and d['email'] == 'priya@example.com' and d['status'] == 'ACTIVE' and d['phone'] == '555-0100'
      and d['dateOfBirth'] == '2000-05-10' and 'guardianContact' in d)

_, ins = call('POST', '/instructors', {'email': 'ira@example.com', 'password': 'synthetic-pass-1', 'firstName': 'Ira', 'lastName': 'Cole',
    'phone': '555-0200', 'licenseCertNumber': 'CERT-1', 'yearsExperience': 6, 'specialties': ['highway'], 'vehicleAssigned': 'CAR-1'})
s, d = call('GET', f"/instructors/{ins['userId']}", show='AC3 instructor by id')
check('AC3 get', s == 200 and (d['email'], d['status'], d['phone'], d['licenseCertNumber'], d['yearsExperience'], d['vehicleAssigned'])
      == ('ira@example.com', 'ACTIVE', '555-0200', 'CERT-1', 6, 'CAR-1'))

s, d = student('Priya', 'Again', 'priya@example.com', show='AC4 duplicate email')
check('AC4', s == 409 and d['type'] == 'urn:dpp:email-already-registered')
s, d = student('Min', 'Or', 'minor@example.com', dob='2012-01-01', show='AC5 minor without guardian')
check('AC5', s == 422 and d['type'] == 'urn:dpp:minor-missing-guardian')
s, d = call('GET', '/students/00000000-0000-0000-0000-000000000000', show='unknown student')
check('user-not-found', s == 404 and d['type'] == 'urn:dpp:user-not-found')
token = None
s, d = call('POST', '/auth/login', {'email': 'priya@example.com', 'password': 'wrong-password'}, show='bad credentials')
check('invalid-credentials', s == 422 and d['type'] == 'urn:dpp:invalid-credentials')
print('\nfailures:', len(failures))
sys.exit(1 if failures else 0)
