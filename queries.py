import json, os, re, sys, time, urllib.request
B = 'http://localhost:18081/api/v1'; log, sha = sys.argv[1], sys.argv[2]; token = None
def call(method, path, body=None):
    req = urllib.request.Request(B + path, method=method, data=json.dumps(body).encode() if body else None,
                                 headers={'Content-Type': 'application/json'})
    if token: req.add_header('Authorization', 'Bearer ' + token)
    with urllib.request.urlopen(req) as r: return json.load(r)
token = call('POST', '/auth/login', {'email': 'admin@example.com', 'password': os.environ['DPP_BOOTSTRAP_ADMIN_PASSWORD']})['token']
print(f'# Instructor list query capture, revision {sha}')
print('# user-service with quarkus.hibernate-orm.log.sql=true; background outbox and token statements are filtered out')
made = 0
for n in (3, 12):
    while made < n:
        call('POST', '/instructors', {'email': f'i{made}@example.com', 'password': 'synthetic-pass-1', 'firstName': 'Ira',
             'lastName': f'Cole{made:02}', 'phone': None, 'licenseCertNumber': None, 'yearsExperience': 1,
             'specialties': ['highway'], 'vehicleAssigned': None}); made += 1
    time.sleep(3); start = os.path.getsize(log)
    page = call('GET', '/instructors?size=50'); time.sleep(1)
    with open(log, 'rb') as f:
        f.seek(start); text = re.sub(r'\x1b\[[0-9;]*m', '', f.read().decode('utf-8', 'replace'))
    selects = [' '.join(b.split()) for b in text.split('[Hibernate]')[1:]]
    selects = [s for s in selects if s.startswith('select') and 'outbox_events' not in s and 'refresh_tokens' not in s]
    print(f"\n## GET /api/v1/instructors?size=50 with {len(page['items'])} instructors: {len(selects)} SELECTs")
    for s in selects: print(s.split(' 20')[0])
