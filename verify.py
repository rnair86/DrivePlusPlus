import json, subprocess, sys, urllib.request, urllib.error, uuid

env = dict(l.strip().split("=", 1) for l in open(sys.argv[1], encoding="utf-8") if "=" in l)
COURSE = "http://localhost:8081/api/v1"

def call(method, url, body=None, token=None):
    req = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode())
    req.add_header("Content-Type", "application/json")
    if token: req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req) as r: return r.status, json.load(r)
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        return e.code, json.loads(raw) if raw.startswith("{") else raw

def events():
    out = subprocess.run(["docker", "exec", "dpp_postgres", "psql", "-U", "postgres", "-d", "course", "-tAc",
        "select count(*) from outbox_events where event_type='class.batch.created'"], capture_output=True, text=True, check=True)
    return int(out.stdout)

status, login = call("POST", "http://localhost:8080/api/v1/auth/login",
    {"email": env["ADMIN_USER_NAME"].strip('"'), "password": env["ADMIN_PASSWORD"].strip('"')})
assert status == 200, status
token = login["token"]
failed = 0

def check(name, method, path, body, want, kind=None, want_events=None):
    global failed
    before = events()
    status, res = call(method, COURSE + path, body, token)
    delta = events() - before
    got = res.get("type") if isinstance(res, dict) and status >= 400 else None
    ok = status == want and got == kind and (want_events is None or delta == want_events)
    failed += not ok
    shown = res.get("detail") if status >= 400 else "created/updated"
    print(f"{'PASS' if ok else 'FAIL'} | {name} | {status} {got or ''} | {shown} | batch events +{delta}")
    return res

course = {"title": "DPP-96 proof course", "description": "", "courseType": "THEORY", "durationHours": 1, "price": 0}
cid = check("create valid, price 0", "POST", "/courses", course, 201)["id"]
check("update valid", "PUT", f"/courses/{cid}", course | {"price": 10.50}, 200)
for label, patch in [("blank title", {"title": " "}), ("negative price", {"price": -1}), ("zero duration", {"durationHours": 0}),
                     ("201-char title", {"title": "a" * 201}), ("3-decimal price", {"price": 10.001}), ("price too large", {"price": 100000000}), ("NUL in title", {"title": "a\u0000"}), ("NUL in description", {"description": "a\u0000"})]:
    check("create " + label, "POST", "/courses", course | patch, 422, "urn:dpp:invalid-course")
    check("update " + label, "PUT", f"/courses/{cid}", course | patch, 422, "urn:dpp:invalid-course")
status, stored = call("GET", f"{COURSE}/courses/{cid}", token=token)
ok = stored["title"] == course["title"] and stored["price"] == 10.5 and stored["durationHours"] == 1
failed += not ok
print(f"{'PASS' if ok else 'FAIL'} | refused updates left the course unchanged | {json.dumps(stored)}")

check("create 200 emoji title, price 0e-200000", "POST", "/courses", course | {"title": "\U0001F697" * 200, "price": "0e-200000"}, 201)
batch = {"courseId": cid, "instructorId": str(uuid.uuid4()), "startDate": "2027-03-01", "endDate": "2027-03-01", "capacity": 1}
check("batch one day, capacity 1", "POST", "/batches", batch, 201, want_events=1)
check("batch zero capacity", "POST", "/batches", batch | {"capacity": 0}, 422, "urn:dpp:invalid-batch", 0)
check("batch end before start", "POST", "/batches", batch | {"endDate": "2027-02-28"}, 422, "urn:dpp:invalid-batch", 0)

# No API deactivates a course, so flip the flag on the proof course only.
subprocess.run(["docker", "exec", "dpp_postgres", "psql", "-U", "postgres", "-d", "course", "-c",
    f"update courses set active=false where id='{uuid.UUID(cid)}'"], check=True, capture_output=True)
check("batch for inactive course", "POST", "/batches", batch, 409, "urn:dpp:inactive-course", 0)
print("FAILED CHECKS:", failed)
sys.exit(1 if failed else 0)
