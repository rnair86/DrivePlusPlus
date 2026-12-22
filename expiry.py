# Lets a real access token expire (15 minutes), then makes one API call. No request is intercepted.
import datetime, pathlib, sys, time
from playwright.sync_api import sync_playwright, expect

env = dict(l.split('=', 1) for l in pathlib.Path(sys.argv[1]).read_text().splitlines() if '=' in l)
APP = 'http://office.localhost:5174'
now = lambda: datetime.datetime.now(datetime.timezone.utc).strftime('%H:%M:%SZ')

with sync_playwright() as p:
    page = p.chromium.launch(channel='chrome', headless=True).new_page()
    log = []
    page.on('response', lambda r: log.append((now(), r.request.method, r.url.split(':5174')[-1], r.status)) if '/api/' in r.url else None)
    page.goto(f'{APP}/sign-in')
    page.get_by_label('Email').fill(env['DPP_BOOTSTRAP_ADMIN_EMAIL'])
    page.get_by_label('Password').fill(env['DPP_BOOTSTRAP_ADMIN_PASSWORD'])
    page.get_by_role('button', name='Sign in').click()
    expect(page.get_by_role('heading', name='Students')).to_be_visible()
    print('signed in', now(), flush=True)
    time.sleep(17 * 60)
    start = len(log)
    status = page.evaluate("async () => (await (await import('/src/shared/api/clients.ts')).userApi.GET('/api/v1/students', {})).response.status")
    log[start:] = [e for e in log[start:] if e[2].startswith('/api/v1/')]
    for entry in log[start:]:
        print(*entry)
    ok = status == 200 and [e[3] for e in log[start:]] == [401, 200, 200]
    print(f"{'PASS' if ok else 'FAIL'} | call after expiry returned {status}")
