import json, secrets, subprocess, sys, threading, time, urllib.request, urllib.error, uuid

BASE = 'http://localhost:11000/api/v1'
env = dict(l.strip().split('=', 1) for l in open(sys.argv[1], encoding='utf-8') if '=' in l and not l.startswith('#'))

def call(method, path, body=None, token=None, show=True):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    data = body if isinstance(body, str) else None if body is None else json.dumps(body)
    req = urllib.request.Request(BASE + path, method=method, headers=headers, data=None if data is None else data.encode())
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            status, text = r.status, r.read().decode()
    except urllib.error.HTTPError as e:
        status, text = e.code, e.read().decode()
    parsed = json.loads(text) if text.startswith(('{', '[')) else text
    if show:
        print(f'{method} {path} {data or ""}\n  -> {status} {text[:400]}')
    return status, parsed

def psql(sql):
    return subprocess.run(['docker', 'exec', 'dpp_postgres', 'psql', '-U', 'course', '-d', 'course', '-tAc', sql],
                          capture_output=True, text=True, check=True).stdout.strip()

def login(email, password):
    status, body = call('POST', '/auth/login', {'email': email, 'password': password}, show=False)
    assert status == 200, status
    return body['token']

admin = login(env['ADMIN_USER_NAME'].strip('"'), env['ADMIN_PASSWORD'].strip('"'))
results = []

def check(name, ok):
    results.append(ok)
    print(f'{"PASS" if ok else "FAIL"}: {name}\n')

def course_body(title):
    return {'title': title, 'description': 'Created for DPP-105 verification', 'courseType': 'THEORY', 'durationHours': 4, 'price': 0}

_, course = call('POST', '/courses', course_body('DPP-105 proof course'), admin)
cid = course['id']
_, instructors = call('GET', '/instructors?size=1', token=admin, show=False)
instructor = instructors['items'][0]['userId'] if instructors['items'] else str(uuid.uuid4())
_, batch = call('POST', '/batches', {'courseId': cid, 'instructorId': instructor, 'startDate': '2027-03-01', 'endDate': '2027-03-01', 'capacity': 3}, admin)

email, password = f'dpp105-{secrets.token_hex(4)}@example.com', secrets.token_urlsafe(18)
status, student = call('POST', '/students', {'email': email, 'password': password, 'firstName': 'Proof', 'lastName': 'Student', 'phone': None, 'dateOfBirth': None, 'guardianContact': None}, admin, show=False)
assert status == 201, (status, student)
sid = student['userId']
enrol = {'studentId': sid, 'batchId': batch['id']}

s, b = call('PATCH', f'/courses/{cid}/status', {'active': False}, admin)
check('AC1 deactivate returns 200 and active=false', s == 200 and b['active'] is False)
s, b = call('GET', f'/courses/{cid}', token=admin)
check('AC1 stored course is inactive', b['active'] is False)
s, b = call('POST', '/enrollments', enrol, admin)
check('AC1 enrolment returns 409 urn:dpp:inactive-course', s == 409 and b['type'] == 'urn:dpp:inactive-course')
s, b = call('PATCH', f'/courses/{cid}/status', {'active': False}, admin)
check('same value again succeeds', s == 200 and b['active'] is False)

s, b = call('PATCH', f'/courses/{cid}/status', {'active': True}, admin)
check('AC2 activate returns 200 and active=true', s == 200 and b['active'] is True)
s, b = call('POST', '/enrollments', enrol, admin)
check('AC2 enrolment works again', s == 201)
call('DELETE', f'/enrollments/{b["id"]}', token=admin)

print('AC3: hold an uncommitted deactivation on the row, send a PUT that reads active=true, then commit')
holder = subprocess.Popen(['docker', 'exec', '-i', 'dpp_postgres', 'psql', '-U', 'course', '-d', 'course', '-qtA'],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
holder.stdin.write(f"BEGIN; UPDATE courses SET active = false WHERE id = '{cid}'; SELECT 'locked';\n")
holder.stdin.flush()
assert holder.stdout.readline().strip() == 'locked'
out = {}
put = threading.Thread(target=lambda: out.update(r=call('PUT', f'/courses/{cid}', course_body('DPP-105 proof course, renamed'), admin)))
put.start()
blocked = '0'
for _ in range(50):
    blocked = psql("SELECT count(*) FROM pg_stat_activity WHERE datname = 'course' AND wait_event_type = 'Lock'")
    if blocked != '0':
        break
    time.sleep(0.2)
print(f'  PUT sessions waiting on the row lock: {blocked}')
holder.stdin.write('COMMIT;\n')
holder.stdin.close()
holder.wait(30)
put.join(60)
s, b = out['r']
check('AC3 PUT waited, saved its title and left the course inactive',
      blocked != '0' and s == 200 and b['title'].endswith('renamed') and b['active'] is False)
check('AC3 database row is inactive', psql(f"SELECT active FROM courses WHERE id = '{cid}'") == 'f')

student_token = login(email, password)
s, _ = call('PATCH', f'/courses/{cid}/status', {'active': True}, student_token)
check('AC4 student token gets 403', s == 403)
s, _ = call('PATCH', f'/courses/{cid}/status', {'active': True})
check('anonymous gets 401', s == 401)
s, b = call('PATCH', f'/courses/{uuid.uuid4()}/status', {'active': False}, admin)
check('AC4 unknown id gets 404 urn:dpp:course-not-found', s == 404 and b['type'] == 'urn:dpp:course-not-found')
for body in ('', 'null', '{}', '{"active":null}', '{"active":""}', '{"active":0}', '{"active":"false"}'):
    s, _ = call('PATCH', f'/courses/{cid}/status', body, admin)
    check(f'body {body} gets 400', s == 400)
check('course still inactive after refused calls', psql(f"SELECT active FROM courses WHERE id = '{cid}'") == 'f')

call('PATCH', f'/courses/{cid}/status', {'active': True}, admin, show=False)
print(f'course {cid}: {sum(results)}/{len(results)} checks passed')
sys.exit(0 if all(results) else 1)
