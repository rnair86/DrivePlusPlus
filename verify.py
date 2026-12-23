"""Drives a running course-service over HTTP. Usage: python verify.py <base-url> <private-key.pem>"""
import base64, json, subprocess, sys, time, urllib.error, urllib.request, uuid

BASE, KEY = sys.argv[1], sys.argv[2]
failures = []

def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()

def token(role, subject=None):
    head = b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    now = int(time.time())
    body = b64(json.dumps({"iss": "user-service", "sub": str(subject or uuid.uuid4()), "groups": [role], "iat": now, "exp": now + 600}).encode())
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", KEY], input=f"{head}.{body}".encode(), capture_output=True, check=True).stdout
    return f"{head}.{body}.{b64(signature)}"

def call(method, path, bearer=None, body=None):
    request = urllib.request.Request(BASE + path, method=method, data=None if body is None else json.dumps(body).encode())
    request.add_header("Content-Type", "application/json")
    if bearer:
        request.add_header("Authorization", "Bearer " + bearer)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            status, raw = response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        status, raw = error.code, error.read().decode()
    return status, json.loads(raw) if raw else None

def check(name, expected, actual):
    ok = expected == actual
    failures.extend([] if ok else [name])
    print(f"{'PASS' if ok else 'FAIL'} {name}: expected={expected} actual={actual}")

def show(method, path, who, result):
    print(f"> {method} {path} as {who}\n< {result[0]} {json.dumps(result[1])}")
    return result

admin, student_id = token("ADMIN"), uuid.uuid4()
student = token("STUDENT", student_id)

course = call("POST", "/api/v1/courses", admin, {"title": "Proof", "description": "Proof", "courseType": "THEORY", "durationHours": 12, "price": 150})[1]

def batch(capacity):
    body = {"courseId": course["id"], "instructorId": str(uuid.uuid4()), "startDate": "2027-03-01", "endDate": "2027-04-01", "capacity": capacity}
    return show("POST", "/api/v1/batches", "ADMIN", call("POST", "/api/v1/batches", admin, body))

def enroll(bearer, who, sid, batch_id):
    return show("POST", "/api/v1/enrollments", who, call("POST", "/api/v1/enrollments", bearer, {"studentId": str(sid), "batchId": batch_id}))

created = batch(10)
batch_id = created[1]["id"]
check("create returns seatsLeft", (201, 10), (created[0], created[1]["seatsLeft"]))

ids = [enroll(admin, "ADMIN", sid, batch_id)[1]["id"] for sid in [student_id, uuid.uuid4(), uuid.uuid4(), uuid.uuid4()]]
check("admin withdraw", 204, show("DELETE", f"/api/v1/enrollments/{ids[1]}", "ADMIN", call("DELETE", f"/api/v1/enrollments/{ids[1]}", admin))[0])

listed = show("GET", f"/api/v1/batches?courseId={course['id']}", "STUDENT", call("GET", f"/api/v1/batches?courseId={course['id']}", student))
check("AC1 list seatsLeft (3 active, 1 withdrawn)", (200, [7]), (listed[0], [i["seatsLeft"] for i in listed[1]["items"]]))
got = show("GET", f"/api/v1/batches/{batch_id}", "STUDENT", call("GET", f"/api/v1/batches/{batch_id}", student))
check("AC1 get seatsLeft", (200, 7), (got[0], got[1]["seatsLeft"]))

missing = uuid.uuid4()
unknown = show("GET", f"/api/v1/batches/{missing}", "ADMIN", call("GET", f"/api/v1/batches/{missing}", admin))
check("AC2 unknown batch", (404, "urn:dpp:batch-not-found"), (unknown[0], unknown[1]["type"]))
check("anonymous get batch", 401, call("GET", f"/api/v1/batches/{batch_id}")[0])

open_batch = batch(5)[1]["id"]
check("AC3 student enrols self", 403, enroll(student, "STUDENT (own id)", student_id, open_batch)[0])
own = show("DELETE", f"/api/v1/enrollments/{ids[0]}", "STUDENT (own enrolment)", call("DELETE", f"/api/v1/enrollments/{ids[0]}", student))
check("AC3 student withdraws self", 403, own[0])
instructor = token("INSTRUCTOR")
check("instructor enrol", 403, enroll(instructor, "INSTRUCTOR", uuid.uuid4(), open_batch)[0])
check("instructor withdraw", 403, call("DELETE", f"/api/v1/enrollments/{ids[0]}", instructor)[0])
mine = show("GET", f"/api/v1/enrollments?studentId={student_id}", "STUDENT", call("GET", f"/api/v1/enrollments?studentId={student_id}", student))
check("student still reads own, unchanged", (200, ["ACTIVE"]), (mine[0], [e["status"] for e in mine[1]]))
after = call("GET", f"/api/v1/batches/{open_batch}", admin)[1]
check("refused calls took no seat", 5, after["seatsLeft"])

full = batch(1)[1]["id"]
enroll(admin, "ADMIN", uuid.uuid4(), full)
over = enroll(admin, "ADMIN", uuid.uuid4(), full)
check("AC4 full batch", (409, "urn:dpp:batch-full"), (over[0], over[1]["type"]))
again = enroll(admin, "ADMIN", student_id, batch_id)
check("AC4 duplicate", (409, "urn:dpp:already-enrolled"), (again[0], again[1]["type"]))
check("full batch seatsLeft", 0, call("GET", f"/api/v1/batches/{full}", admin)[1]["seatsLeft"])

print(f"\nfailures={len(failures)} {failures}")
sys.exit(1 if failures else 0)
