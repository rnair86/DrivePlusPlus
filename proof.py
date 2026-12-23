"""DPP-74 live proof against an isolated payment-service instance.

usage: python proof.py <private-key.pem> <output.log>
"""
import base64
import json
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

BASE = "http://localhost:18084/api/v1/invoices"
KEY, OUT = sys.argv[1], sys.argv[2]
log = open(OUT, "w", encoding="utf-8")
results = []


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def token():
    now = int(time.time())
    head = b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    body = b64(json.dumps({"iss": "user-service", "sub": str(uuid.uuid4()), "groups": ["ADMIN"],
                           "iat": now, "exp": now + 900}).encode())
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", KEY],
                               input=f"{head}.{body}".encode(), capture_output=True, check=True).stdout
    return f"{head}.{body}.{b64(signature)}"


TOKEN = token()


def emit(text):
    print(text)
    log.write(text + "\n")


def call(method, path, body=None, key=None, quiet=False):
    headers = {"Authorization": f"Bearer {TOKEN}", "Content-Type": "application/json"}
    if key:
        headers["Idempotency-Key"] = key
    request = urllib.request.Request(BASE + path, method=method, headers=headers,
                                     data=json.dumps(body).encode() if body else None)
    try:
        with urllib.request.urlopen(request) as response:
            status, raw = response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        status, raw = error.code, error.read().decode()
    if not quiet:
        emit(f"> {method} /api/v1/invoices{path}"
             + (f"  Idempotency-Key: {key}" if key else "")
             + (f"  {json.dumps(body)}" if body else ""))
        emit(f"< {status} {raw}")
    return status, json.loads(raw) if raw else None


def sql(query):
    done = subprocess.run(["docker", "exec", "dpp74_proof_pg", "psql", "-U", "payment", "-d", "payment",
                           "-tAc", query], capture_output=True, text=True, check=True)
    emit(f"sql> {query}\n{done.stdout.strip()}")
    return done.stdout.strip()


def payments(invoice):
    return int(sql(f"SELECT count(*) FROM payments WHERE invoice_id = '{invoice}'"))


def check(name, ok):
    results.append(ok)
    emit(f"{'PASS' if ok else 'FAIL'}: {name}\n")


def invoice(student, amount=250.00):
    status, body = call("POST", "", {"studentId": student, "enrollmentId": None, "amount": amount,
                                     "dueDate": "2027-01-31"})
    assert status == 201, body
    return body


def pay(invoice_id, amount, method="CASH", key=None, quiet=False):
    return call("POST", f"/{invoice_id}/payments", {"amount": amount, "method": method}, key, quiet)


student = str(uuid.uuid4())

emit("== AC1 balances")
first = invoice(student)
check("create returns amountPaid 0 and balance = amount", first["amountPaid"] == 0 and first["balance"] == 250)
pay(first["id"], 100.00)
_, listed = call("GET", f"?studentId={student}")
check("AC1 amountPaid 100.00 and balance 150.00",
      listed[0]["amountPaid"] == 100 and listed[0]["balance"] == 150)

emit("== AC2 replay")
replayed = invoice(student)["id"]
key = str(uuid.uuid4())
one = pay(replayed, 100.00, key=key)
two = pay(replayed, 100.00, key=key)
check("AC2 both calls return the first payment", one == two and one[0] == 201)
check("AC2 one payments row", payments(replayed) == 1)
events = sql("SELECT count(*) FROM outbox_events WHERE event_type = 'payment.received' "
             f"AND payload->>'invoiceId' = '{replayed}'")
check("replay publishes payment.received once", events == "1")

emit("== AC3 conflicts")
other = invoice(student)["id"]
for name, response in [("different amount", pay(replayed, 50.00, key=key)),
                       ("different method", pay(replayed, 100.00, "CARD", key)),
                       ("different invoice", pay(other, 100.00, key=key))]:
    status, body = response
    check(f"AC3 {name} is 409 idempotency-conflict",
          status == 409 and body["type"] == "urn:dpp:idempotency-conflict")
check("AC3 nothing extra stored", payments(replayed) == 1 and payments(other) == 0)

emit("== AC4 no header")
status, _ = pay(other, 100.00)
status_again, _ = pay(other, 100.00)
check("AC4 records normally, no dedup without a key",
      status == status_again == 201 and payments(other) == 2)

emit("== AC5 error codes")
status, body = pay(other, 100.00)
check("AC5 overpayment 422", status == 422 and body["type"] == "urn:dpp:overpayment")
settle = str(uuid.uuid4())
settled = pay(other, 50.00, key=settle)
status, body = pay(other, 1.00)
check("AC5 paid invoice 409", status == 409 and body["type"] == "urn:dpp:invoice-already-paid")
check("replay of the settling payment still returns it", pay(other, 50.00, key=settle) == settled)
cancelled = invoice(student)["id"]
call("DELETE", f"/{cancelled}")
status, body = pay(cancelled, 1.00)
check("AC5 cancelled invoice 409", status == 409 and body["type"] == "urn:dpp:invoice-cancelled")

emit("== edge cases")
raced = invoice(student)["id"]
status, _ = pay(raced, 10.00, key="retry-1")
check("non-UUID key is 400 and stores nothing", status == 400 and payments(raced) == 0)

key = str(uuid.uuid4())
with ThreadPoolExecutor(12) as pool:
    answers = list(pool.map(lambda _: pay(raced, 10.00, key=key, quiet=True), range(12)))
statuses = [s for s, _ in answers]
ids = {b["id"] for _, b in answers}
emit(f"12 concurrent retries, same invoice: statuses {statuses}, distinct payment ids {len(ids)}")
check("concurrent retries record one payment", statuses == [201] * 12 and len(ids) == 1 and payments(raced) == 1)

many = [invoice(student)["id"] for _ in range(12)]
key = str(uuid.uuid4())
with ThreadPoolExecutor(12) as pool:
    answers = list(pool.map(lambda i: pay(i, 10.00, key=key, quiet=True), many))
statuses = sorted(s for s, _ in answers)
emit(f"12 concurrent requests, same key, 12 invoices: statuses {statuses}")
stored = sql(f"SELECT count(*) FROM payments WHERE idempotency_key = '{key}'")
check("one key across invoices records one payment", statuses == [201] + [409] * 11 and stored == "1")

emit(f"TOTAL: {sum(results)} passed, {len(results) - sum(results)} failed")
sys.exit(0 if all(results) else 1)
