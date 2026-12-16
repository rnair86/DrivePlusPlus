import base64, json, pathlib, subprocess, sys, tempfile, time, urllib.request, urllib.error, uuid

out = pathlib.Path(__file__).parent
jar = str(pathlib.Path("course-service/build/quarkus-app/quarkus-run.jar").resolve())
schema, port = "dpp_proof_44", 18081
base = f"http://127.0.0.1:{port}/api/v1"
keys = pathlib.Path(tempfile.mkdtemp())


def sql(statement):
    run = subprocess.run(["docker", "exec", "-e", "PGPASSWORD=course123", "dpp_postgres", "psql", "-h", "localhost",
                          "-U", "course", "-d", "course", "-tA", "-v", "ON_ERROR_STOP=1", "-c", statement],
                         capture_output=True, text=True)
    if run.returncode:
        raise RuntimeError(run.stderr)
    return run.stdout.strip()


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def token(role, subject):
    now = int(time.time())
    head = b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    body = b64(json.dumps({"iss": "user-service", "sub": str(subject), "upn": str(subject), "groups": [role],
                           "iat": now, "exp": now + 900}).encode())
    data = f"{head}.{body}".encode()
    sig = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(keys / "key.pem")], input=data,
                         capture_output=True, check=True).stdout
    return f"{head}.{body}.{b64(sig)}"


rows, log = [], []


def call(label, method, path, expected, auth=None, body=None):
    request = urllib.request.Request(base + path, method=method,
                                     data=None if body is None else json.dumps(body).encode())
    request.add_header("Content-Type", "application/json")
    if auth:
        request.add_header("Authorization", "Bearer " + auth)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            status, text = response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode()
    log.append(f"{label}\n  {method} {path} {json.dumps(body) if body else ''}\n  -> {status} {text[:400]}")
    record(label, expected, status)
    return json.loads(text) if text and text[0] in "[{" else None


def record(label, expected, observed):
    rows.append((label, expected, observed, "pass" if expected == observed else "fail"))


def outbox():
    return dict(line.split("|") for line in sql(
        f"SELECT event_type, count(*) FROM {schema}.outbox_events GROUP BY 1 ORDER BY 1").splitlines())


subprocess.run(["openssl", "genrsa", "-out", str(keys / "key.pem"), "2048"], check=True, capture_output=True)
subprocess.run(["openssl", "rsa", "-in", str(keys / "key.pem"), "-pubout", "-out", str(keys / "pub.pem")],
               check=True, capture_output=True)
sql(f"CREATE SCHEMA {schema}")
server = None
try:
    with open(out / "course-service.log", "w") as server_log:
        server = subprocess.Popen(
            ["java", f"-Dquarkus.http.port={port}",
             f"-Dquarkus.datasource.jdbc.url=jdbc:postgresql://localhost:5432/course?currentSchema={schema}",
             f"-Dmp.jwt.verify.publickey.location={(keys / 'pub.pem').as_uri()}",
             "-Dquarkus.otel.sdk.disabled=true", "-Ddpp.outbox.relay.enabled=false",
             "-Ddpp.outbox.cleanup.enabled=false", "-jar", jar],
            stdout=server_log, stderr=subprocess.STDOUT)
        for _ in range(60):
            try:
                urllib.request.urlopen(f"http://127.0.0.1:{port}/q/openapi", timeout=1)
                break
            except Exception:
                time.sleep(1)

        student, other, instructor = uuid.uuid4(), uuid.uuid4(), uuid.uuid4()
        admin, stu, oth = token("ADMIN", uuid.uuid4()), token("STUDENT", student), token("STUDENT", other)
        course = {"title": "Proof", "description": "Proof course", "courseType": "THEORY", "durationHours": 12,
                  "price": 100.00}

        call("auth: anonymous create course", "POST", "/courses", 401, body=course)
        call("auth: student create course", "POST", "/courses", 403, stu, course)
        course_id = call("course: create", "POST", "/courses", 201, admin, course)["id"]
        call("course: get", "GET", f"/courses/{course_id}", 200, stu)
        call("course: list", "GET", "/courses", 200, stu)
        updated = call("course: update", "PUT", f"/courses/{course_id}", 200, admin, course | {"title": "Proof 2"})
        record("course: update persisted", "Proof 2", updated["title"])
        call("course: get missing", "GET", f"/courses/{uuid.uuid4()}", 404, admin)

        batch = {"courseId": course_id, "instructorId": str(instructor), "startDate": "2027-03-01",
                 "endDate": "2027-04-01", "capacity": 1}
        call("batch: create for missing course", "POST", "/batches", 404, admin, batch | {"courseId": str(uuid.uuid4())})
        batch_id = call("batch: create", "POST", "/batches", 201, admin, batch)["id"]
        other_batch = call("batch: create second", "POST", "/batches", 201, admin, batch)["id"]
        call("batch: list", "GET", f"/batches?courseId={course_id}", 200, admin)

        enroll = {"studentId": str(student), "batchId": batch_id}
        call("enrollment: other student enrolls someone else", "POST", "/enrollments", 403, oth, enroll)
        enrollment_id = call("enrollment: self enroll", "POST", "/enrollments", 201, stu, enroll)["id"]
        call("enrollment: full batch", "POST", "/enrollments", 409, oth, {"studentId": str(other), "batchId": batch_id})
        call("enrollment: list own", "GET", f"/enrollments?studentId={student}", 200, stu)
        call("enrollment: other student lists", "GET", f"/enrollments?studentId={student}", 403, oth)

        sessions = f"/batches/{batch_id}/sessions"
        slot = {"sessionDate": "2027-03-10", "startTime": "09:00:00", "endTime": "11:00:00", "location": "Room 1"}
        move = {"sessionDate": "2027-03-11", "startTime": "10:00:00", "endTime": "12:00:00"}
        call("session: schedule outside batch range", "POST", sessions, 422, admin, slot | {"sessionDate": "2027-05-01"})
        session_id = call("session: schedule", "POST", sessions, 201, admin, slot)["id"]
        call("session: list", "GET", sessions, 200, stu)
        call("session: reschedule via other batch", "PUT", f"/batches/{other_batch}/sessions/{session_id}", 404, admin, move)
        call("session: cancel via other batch", "DELETE", f"/batches/{other_batch}/sessions/{session_id}", 404, admin)
        call("session: reschedule", "PUT", f"{sessions}/{session_id}", 200, admin, move)

        call("enrollment: other student withdraws", "DELETE", f"/enrollments/{enrollment_id}", 403, oth)

        # Atomicity: make every outbox insert fail, then check the business write rolls back with it.
        before = sql(f"SELECT (SELECT count(*) FROM {schema}.class_batches) || ',' || "
                     f"(SELECT string_agg(status, ';' ORDER BY id) FROM {schema}.enrollments) || ',' || "
                     f"(SELECT string_agg(status || ' ' || session_date, ';' ORDER BY id) FROM {schema}.class_sessions)")
        sql(f"ALTER TABLE {schema}.outbox_events ADD CONSTRAINT proof_block CHECK (false) NOT VALID")
        call("rollback: batch create", "POST", "/batches", 500, admin, batch)
        call("rollback: enroll", "POST", "/enrollments", 500, oth, {"studentId": str(other), "batchId": other_batch})
        call("rollback: withdraw", "DELETE", f"/enrollments/{enrollment_id}", 500, stu)
        call("rollback: schedule", "POST", sessions, 500, admin, slot)
        call("rollback: reschedule", "PUT", f"{sessions}/{session_id}", 500, admin, slot)
        call("rollback: cancel", "DELETE", f"{sessions}/{session_id}", 500, admin)
        after = sql(f"SELECT (SELECT count(*) FROM {schema}.class_batches) || ',' || "
                    f"(SELECT string_agg(status, ';' ORDER BY id) FROM {schema}.enrollments) || ',' || "
                    f"(SELECT string_agg(status || ' ' || session_date, ';' ORDER BY id) FROM {schema}.class_sessions)")
        record("rollback: business rows unchanged", before, after)
        sql(f"ALTER TABLE {schema}.outbox_events DROP CONSTRAINT proof_block")

        call("session: cancel", "DELETE", f"{sessions}/{session_id}", 204, admin)
        call("session: cancel again", "DELETE", f"{sessions}/{session_id}", 409, admin)
        call("enrollment: withdraw", "DELETE", f"/enrollments/{enrollment_id}", 204, stu)

        expected_events = {"class.batch.created": "2", "class.session.cancelled": "1", "class.session.rescheduled": "1",
                           "class.session.scheduled": "1", "course.enrollment.created": "1",
                           "course.enrollment.withdrawn": "1"}
        record("outbox: one row per successful change, none for rejected or rolled back", expected_events, outbox())
finally:
    if server:
        server.kill()
        server.wait()
    sql(f"DROP SCHEMA {schema} CASCADE")
    for file in keys.iterdir():
        file.unlink()
    keys.rmdir()
    (out / "requests.log").write_text("\n".join(log), encoding="utf-8")
    table = ["| Scenario | Expected | Observed | Status |", "|---|---|---|---|"]
    table += [f"| {a} | {b} | {c} | {d} |" for a, b, c, d in rows]
    (out / "results.md").write_text("\n".join(table), encoding="utf-8")
    print("\n".join(table))
    print("total", len(rows), "failed", sum(r[3] == "fail" for r in rows))
