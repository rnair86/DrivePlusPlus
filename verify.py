"""DPP-99 live check. Usage: python verify.py <path to .env holding ADMIN_USER_NAME/ADMIN_PASSWORD>"""

import json
import sys
import time
import urllib.error
import urllib.request
import uuid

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
        call(NEW, "GET", "/api/v1/instructors")
        break
    except OSError:
        time.sleep(1)

admin = login(NEW, env["ADMIN_USER_NAME"].strip("\"'"), env["ADMIN_PASSWORD"].strip("\"'"))
email = f"dpp99-{uuid.uuid4().hex[:8]}@example.com"
password = uuid.uuid4().hex
status, created = call(NEW, "POST", "/api/v1/instructors", {
    "email": email, "password": password, "firstName": "Proof", "lastName": "Instructor",
    "licenseCertNumber": "CERT-OLD", "yearsExperience": 3, "specialties": ["city"],
}, admin)
assert status == 201, (status, created)
path = f"/api/v1/instructors/{created['userId']}"
own = login(NEW, email, password)

failures = 0


def scenario(name, base, token, extra, want_status, want_stored):
    """PUT the base profile plus extra fields, then read the stored values back."""
    global failures
    first = f"Proof {uuid.uuid4().hex[:4]}"
    before_name = call(base, "GET", path, token=admin)[1]["firstName"]
    body = {"firstName": first, "lastName": "Instructor", "specialties": ["city"], **extra}
    status, response = call(base, "PUT", path, body, token)
    _, stored = call(base, "GET", path, token=admin)
    got = (stored["licenseCertNumber"], stored["yearsExperience"])
    want_name = first if status == 200 else before_name
    ok = status == want_status and got == want_stored and stored["firstName"] == want_name
    if status == 200:
        ok = ok and (response["licenseCertNumber"], response["yearsExperience"]) == want_stored
        ok = ok and response["firstName"] == first
    failures += not ok
    print(f"{'PASS' if ok else 'FAIL'} | {name}")
    print(f"  PUT {extra} -> {status}; stored (license, years) = {got}; expected {want_status} {want_stored}")
    print(f"  other fields: firstName {'saved' if stored['firstName'] == first else 'unchanged'}")
    if status >= 400:
        print(f"  body: {response}")


new_values = {"licenseCertNumber": "CERT-NEW", "yearsExperience": 4}
scenario("BEFORE (old build): admin fields are ignored", OLD, admin, new_values, 200, ("CERT-OLD", 3))
scenario("AC1 admin changes both", NEW, admin, new_values, 200, ("CERT-NEW", 4))
scenario("AC2 owner changes license", NEW, own, {"licenseCertNumber": "CERT-MINE"}, 403, ("CERT-NEW", 4))
scenario("AC2 owner changes years", NEW, own, {"yearsExperience": 40}, 403, ("CERT-NEW", 4))
scenario("AC2 owner blanks license", NEW, own, {"licenseCertNumber": ""}, 403, ("CERT-NEW", 4))
scenario("AC3 owner omits both", NEW, own, {}, 200, ("CERT-NEW", 4))
scenario("AC3 owner sends nulls", NEW, own, {"licenseCertNumber": None, "yearsExperience": None}, 200, ("CERT-NEW", 4))
scenario("Edge owner resends stored values", NEW, own, new_values, 200, ("CERT-NEW", 4))
scenario("AC4 admin sends -1", NEW, admin, {"yearsExperience": -1}, 422, ("CERT-NEW", 4))
scenario("Edge admin sends 0", NEW, admin, {"yearsExperience": 0}, 200, ("CERT-NEW", 0))
scenario("Edge admin clears license with empty string", NEW, admin, {"licenseCertNumber": ""}, 200, ("", 0))
negative = {
    "email": f"dpp99-neg-{uuid.uuid4().hex[:8]}@example.com", "password": password, "firstName": "Neg",
    "lastName": "Years", "yearsExperience": -1, "specialties": [],
}
status, response = call(NEW, "POST", "/api/v1/instructors", negative, admin)
failures += status != 422
print(f"{'PASS' if status == 422 else 'FAIL'} | Edge register with -1 -> {status}: {response['detail']}")
print(f"instructor: {created['userId']}; failures: {failures}")
sys.exit(1 if failures else 0)
