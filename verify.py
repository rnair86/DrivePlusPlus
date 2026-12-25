"""DPP-100 live check. Usage: python verify.py <path to .env holding ADMIN_USER_NAME/ADMIN_PASSWORD>"""

import json
import sys
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

OLD = "http://localhost:8080"
NEW = "http://localhost:8099"


def call(base, method, path, body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return response.status, json.loads(response.read() or "null")
    except urllib.error.HTTPError as error:
        raw = error.read()
        return error.code, json.loads(raw) if raw else None


def login(base, email, password):
    status, body = call(base, "POST", "/api/v1/auth/login", {"email": email, "password": password})
    assert status == 200, f"login failed with {status}"
    return body["token"]


env = dict(line.strip().split("=", 1) for line in open(sys.argv[1]) if "=" in line)
for _ in range(60):
    try:
        call(NEW, "GET", "/api/v1/students")
        break
    except OSError:
        time.sleep(1)

admin = login(NEW, env["ADMIN_USER_NAME"].strip("\"'"), env["ADMIN_PASSWORD"].strip("\"'"))
password = uuid.uuid4().hex
failures = 0


def new_student(guardian=None):
    email = f"dpp100-{uuid.uuid4().hex[:8]}@example.com"
    status, created = call(NEW, "POST", "/api/v1/students", {
        "email": email, "password": password, "firstName": "Proof", "lastName": "Student",
        "dateOfBirth": "2000-05-10", "guardianContact": guardian,
    }, admin)
    assert status == 201, (status, created)
    return created["userId"], f"/api/v1/students/{created['userId']}", login(NEW, email, password)


def stored_of(path):
    s = call(NEW, "GET", path, token=admin)[1]
    return s["firstName"], s["dateOfBirth"], s["licenseStage"]


def check(name, ok, detail):
    global failures
    failures += not ok
    print(f"{'PASS' if ok else 'FAIL'} | {name}")
    print(f"  {detail}")


def scenario(name, base, path, token, extra, want_status, want_dob, want_stage):
    before = stored_of(path)[0]
    first = f"Proof {uuid.uuid4().hex[:4]}"
    body = {"firstName": first, "lastName": "Student", **extra}
    status, response = call(base, "PUT", path, body, token)
    name_now, dob, stage = stored_of(path)
    ok = status == want_status and (dob, stage) == (want_dob, want_stage)
    ok = ok and name_now == (first if status == 200 else before)
    if status == 200:
        ok = ok and (response["dateOfBirth"], response["licenseStage"]) == (want_dob, want_stage)
    detail = f"PUT {extra} -> {status}; stored (birth date, stage) = ({dob}, {stage}); firstName {'saved' if name_now == first else 'unchanged'}"
    if status >= 400:
        detail += f"; body: {response}"
    check(name, ok, detail)


student_id, path, own = new_student()
both = {"dateOfBirth": "1998-03-04", "licenseStage": "FULL"}
minor = str(__import__("datetime").date.today().replace(year=__import__("datetime").date.today().year - 16))
start = ("2000-05-10", "LEARNER")
changed = ("1998-03-04", "FULL")

scenario("BEFORE (old build): admin fields are ignored", OLD, path, admin, both, 200, *start)
scenario("AC1 admin changes both", NEW, path, admin, both, 200, *changed)
scenario("AC2 student changes birth date", NEW, path, own, {"dateOfBirth": "1990-01-01"}, 403, *changed)
scenario("AC2 student changes license stage", NEW, path, own, {"licenseStage": "LEARNER"}, 403, *changed)
scenario("AC3 student omits both", NEW, path, own, {}, 200, *changed)
scenario("AC3 student sends nulls", NEW, path, own, {"dateOfBirth": None, "licenseStage": None}, 200, *changed)
scenario("Edge student resends stored values", NEW, path, own, both, 200, *changed)
scenario("AC4 admin makes student a minor without guardian", NEW, path, admin, {"dateOfBirth": minor}, 422, *changed)
scenario("Edge unknown license stage", NEW, path, admin, {"licenseStage": "EXPERT"}, 400, *changed)
scenario("Edge minor with guardian is accepted", NEW, path, admin,
         {"dateOfBirth": minor, "guardianContact": "parent@example.com"}, 200, minor, "FULL")

_, _, other = new_student()
scenario("Edge another student is refused", NEW, path, other, {}, 403, minor, "FULL")

# Overlapping requests, 40 rounds each, on the running service
def together(*requests):
    with ThreadPoolExecutor(len(requests)) as pool:
        return [f.result() for f in [pool.submit(call, NEW, "PUT", p, b, t) for p, b, t in requests]]


_, path, own = new_student()
lost, statuses = 0, set()
for i in range(40):
    stage = ["PROVISIONAL", "FULL"][i % 2]
    base_body = {"firstName": "Race", "lastName": "Student"}
    results = together((path, {**base_body, "phone": f"555-{i:04d}"}, own), (path, {**base_body, "licenseStage": stage}, admin))
    statuses |= {r[0] for r in results}
    lost += stored_of(path)[2] != stage
check("Overlap: student save never reverts the admin's stage", lost == 0 and statuses == {200},
      f"40 rounds, admin changes lost = {lost}, statuses = {sorted(statuses)}")

bad, statuses = 0, set()
for i in range(40):
    _, path, own = new_student(guardian="parent@example.com") if i == 0 else (None, path, own)
    base_body = {"firstName": "Race", "lastName": "Student"}
    status, _ = call(NEW, "PUT", path, {**base_body, "dateOfBirth": "2000-05-10", "guardianContact": "parent@example.com"}, admin)
    assert status == 200, status
    results = together(
        (path, {**base_body, "guardianContact": None}, own),
        (path, {**base_body, "guardianContact": "parent@example.com", "dateOfBirth": minor}, admin),
    )
    statuses |= {r[0] for r in results}
    s = call(NEW, "GET", path, token=admin)[1]
    bad += s["dateOfBirth"] == minor and not s["guardianContact"]
check("Overlap: never a minor without a guardian contact", bad == 0 and statuses <= {200, 403, 422},
      f"40 rounds, invalid rows = {bad}, statuses = {sorted(statuses)}")

print(f"student: {student_id}; failures: {failures}")
sys.exit(1 if failures else 0)
