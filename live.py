# Live check of DPP-69 in Chrome against the local stack. Run:
#   uv run --no-project --with playwright python live.py <local/.env> <output dir>
import pathlib, sys, time, uuid
from playwright.sync_api import sync_playwright, expect

env = dict(l.split('=', 1) for l in pathlib.Path(sys.argv[1]).read_text().splitlines() if '=' in l and not l.startswith('#'))
ADMIN = env['DPP_BOOTSTRAP_ADMIN_EMAIL'].strip().strip('"')
PASSWORD = env['DPP_BOOTSTRAP_ADMIN_PASSWORD'].strip().strip('"')
OUT = pathlib.Path(sys.argv[2])
APP = 'http://office.localhost:5174'
API = 'http://localhost:18080'
results = []

def check(criterion, scenario, ok, observed):
    results.append(ok)
    print(f"{'PASS' if ok else 'FAIL'} | {criterion} | {scenario} | {observed}", flush=True)

def watch(context, log):
    def seen(response):
        if '/api/' in response.url:
            h = response.request.headers
            log.append((response.request.method, response.url.split(':5174')[-1], response.status, h.get('x-dpp-csrf'), 'authorization' in h))
    context.on('response', seen)

def auth(log, path):
    return [e for e in log if e[1] == f'/api/v1/auth/{path}']

def sign_in(page, email, password):
    page.get_by_label('Email').fill(email)
    page.get_by_label('Password').fill(password)
    page.get_by_role('button', name='Sign in').click()

def shot(page, name):
    page.screenshot(path=str(OUT / f'{name}.png'))

with sync_playwright() as p:
    browser = p.chromium.launch(channel='chrome', headless=True)
    print('Chrome', browser.version)

    # A synthetic instructor to be refused.
    api = p.request.new_context()
    token = api.post(f'{API}/api/v1/auth/login', data={'email': ADMIN, 'password': PASSWORD}).json()['token']
    other = f'dpp69-{uuid.uuid4().hex[:8]}@example.test'
    other_password = uuid.uuid4().hex
    created = api.post(f'{API}/api/v1/instructors', headers={'Authorization': f'Bearer {token}'}, data={
        'email': other, 'password': other_password, 'firstName': 'Proof', 'lastName': 'Instructor', 'phone': '+1 555 0100',
        'licenseCertNumber': f'PROOF-{uuid.uuid4().hex[:8]}', 'yearsExperience': 1, 'specialties': [], 'vehicleAssigned': 'none'})
    print('created synthetic instructor:', created.status)

    context = browser.new_context(viewport={'width': 1280, 'height': 800}, color_scheme='light')
    log = []
    watch(context, log)
    page = context.new_page()

    page.goto(f'{APP}/students?q=ada')
    expect(page.get_by_role('heading', name='Sign in')).to_be_visible()
    check('Guard', 'visit /students?q=ada signed out', page.url.endswith('/sign-in?next=%2Fstudents%3Fq%3Dada'), page.url.replace(APP, ''))
    shot(page, '01-sign-in')

    page.get_by_role('button', name='Sign in').click()
    expect(page.get_by_text('Enter your password.')).to_be_visible()
    focused = page.evaluate('document.activeElement.id')
    check('Form', 'submit empty', focused == 'email' and not auth(log, 'login'), f'field errors shown, focus on {focused}, no login request')
    shot(page, '02-field-errors')

    sign_in(page, 'nobody@example.test', 'wrong-password')
    expect(page.get_by_role('alert')).to_have_text('Invalid email or password.')
    check('AC2', 'wrong password', auth(log, 'login')[-1][2] == 422 and page.get_by_label('Email').input_value() == 'nobody@example.test',
          f"login {auth(log, 'login')[-1][2]}, banner shown, fields still filled")
    shot(page, '03-invalid-credentials')

    sign_in(page, other, other_password)
    expect(page.get_by_role('alert')).to_have_text('This account cannot use this app.')
    logout = auth(log, 'logout')[-1]
    cookies = [c['name'] for c in context.cookies(f'{APP}/api/v1/auth/refresh')]
    check('AC3', 'instructor signs in', logout[2] == 204 and logout[3] == '1' and not logout[4] and 'dpp_refresh' not in cookies,
          f'logout {logout[2]}, CSRF header {logout[3]}, Authorization sent {logout[4]}, refresh cookie left: {"dpp_refresh" in cookies}')
    shot(page, '04-wrong-role')

    page.route('**/api/v1/auth/login', lambda route: route.abort())
    sign_in(page, 'nobody@example.test', 'x')
    expect(page.get_by_role('alert')).to_have_text('Could not sign in. Check your connection and try again.')
    check('Errors', 'network failure (request aborted in browser)', True, 'connection banner shown')
    shot(page, '05-network-error')
    page.unroute('**/api/v1/auth/login')

    for target in ['https://evil.example', '/.//evil.example']:
        context.clear_cookies()
        page.goto(f'{APP}/sign-in?next={target}')
        sign_in(page, ADMIN, PASSWORD)
        expect(page.get_by_role('heading', name='Students')).to_be_visible()
        check('AC5', f'next={target}', page.url == f'{APP}/students', f'landed on {page.url.replace(APP, "")} on the app origin')

    context.clear_cookies()
    page.goto(f'{APP}/sign-in?next=%2Fstudents%3Fq%3Dada')
    sign_in(page, ADMIN, PASSWORD)
    expect(page.get_by_role('heading', name='Students')).to_be_visible()
    storage = page.evaluate('JSON.stringify([Object.keys(localStorage), Object.values(localStorage), Object.values(sessionStorage), document.cookie])')
    cookie = next(c for c in context.cookies(f'{APP}/api/v1/auth/refresh') if c['name'] == 'dpp_refresh')
    check('AC1', 'admin signs in with next', auth(log, 'login')[-1][2] == 200 and page.url == f'{APP}/students?q=ada' and 'eyJ' not in storage,
          f'login {auth(log, "login")[-1][2]}, on {page.url.replace(APP, "")}, no token in localStorage, sessionStorage or document.cookie')
    check('Cookie', 'Secure cookie on http://office.localhost', cookie['secure'] and cookie['httpOnly'] and cookie['sameSite'] == 'Strict',
          f"stored: Secure={cookie['secure']} HttpOnly={cookie['httpOnly']} SameSite={cookie['sameSite']} Path={cookie['path']}")
    shot(page, '06-signed-in')

    before = len(auth(log, 'refresh'))
    page.reload()
    expect(page.get_by_role('heading', name='Students')).to_be_visible()
    check('Session', 'reload keeps the user signed in', [e[2] for e in auth(log, 'refresh')[before:]] == [200],
          f"one refresh, status {[e[2] for e in auth(log, 'refresh')[before:]]}")

    # Two simultaneous 401s: the API answers 401 to the first two calls, everything else is real.
    def reject_first_two(tab):
        state = {'left': 2}
        def handle(route):
            if state['left']:
                state['left'] -= 1
                route.fulfill(status=401)
            else:
                route.continue_()
        tab.route('**/api/v1/students*', handle)

    two_calls = """async () => {
        const { userApi } = await import('/src/shared/api/clients.ts')
        const results = await Promise.all([1, 2].map(() => userApi.GET('/api/v1/students', {})))
        return results.map((r) => r.response.status)
    }"""
    reject_first_two(page)
    before = len(auth(log, 'refresh'))
    statuses = page.evaluate(two_calls)
    made = auth(log, 'refresh')[before:]
    check('AC4', 'two calls get 401 at once', statuses == [200, 200] and len(made) == 1 and made[0][3] == '1' and not made[0][4],
          f'retried statuses {statuses}, refresh calls {len(made)}, CSRF {made[0][3]}, Authorization sent {made[0][4]}')
    page.unroute('**/api/v1/students*')

    # Two tabs refreshing together must not replay a cookie, which would end the session.
    second = context.new_page()
    second.goto(f'{APP}/students')
    expect(second.get_by_role('heading', name='Students')).to_be_visible()
    start = """() => { window.proof = (async () => {
        const { userApi } = await import('/src/shared/api/clients.ts')
        return (await userApi.GET('/api/v1/students', {})).response.status
    })() }"""
    def reject_once(tab):
        state = {'left': 1}
        def handle(route):
            if state['left']:
                state['left'] = 0
                route.fulfill(status=401)
            else:
                route.continue_()
        tab.route('**/api/v1/students*', handle)
    for tab in (page, second):
        reject_once(tab)
    before = len(auth(log, 'refresh'))
    for tab in (page, second):
        tab.evaluate(start)
    statuses = [tab.evaluate('window.proof') for tab in (page, second)]
    made = [e[2] for e in auth(log, 'refresh')[before:]]
    second.reload()
    expect(second.get_by_role('heading', name='Students')).to_be_visible()
    check('AC4', 'two tabs refresh at once', statuses == [200, 200] and all(s == 200 for s in made),
          f'both calls {statuses}, refresh statuses {made}, session still alive after reload')

    page.goto(f'{APP}/nowhere')
    expect(page.get_by_role('heading', name='Page not found')).to_be_visible()
    check('Errors', 'unknown address while signed in', True, 'not-found block with a link to students')
    shot(page, '11-not-found')
    page.goto(f'{APP}/students')
    expect(page.get_by_role('heading', name='Students')).to_be_visible()

    page.evaluate("async () => (await import('/src/shared/api/session.ts')).session.logout()")
    expect(second.get_by_role('heading', name='Sign in')).to_be_visible()
    check('Tabs', 'sign out in one tab', second.url.endswith('/sign-in?next=%2Fstudents'), f'other tab reloaded to {second.url.replace(APP, "")}')
    context.close()

    for name, size, scheme in [('07-dark', (1280, 800), 'dark'), ('08-phone', (390, 844), 'light')]:
        c = browser.new_context(viewport={'width': size[0], 'height': size[1]}, color_scheme=scheme)
        tab = c.new_page()
        tab.goto(f'{APP}/sign-in')
        sign_in(tab, 'nobody@example.test', 'wrong-password')
        expect(tab.get_by_role('alert')).to_be_visible()
        shot(tab, name)
        if name == '07-dark':
            tab.get_by_label('Email').focus()
            tab.keyboard.press('Tab')
            tab.wait_for_timeout(500)  # outline colour is part of the 150ms colour transition
            ring = tab.evaluate('(s => [s.outlineWidth, s.outlineColor])(getComputedStyle(document.activeElement))')
            check('A11y', 'keyboard focus ring in dark mode', ring == ['2px', 'rgb(108, 199, 200)'], f'focused {tab.evaluate("document.activeElement.id")}, outline {ring}')
            shot(tab, '09-focus')
        else:
            wide = tab.evaluate('document.documentElement.scrollWidth')
            check('Layout', '390px wide', wide <= 390, f'scroll width {wide}')
        c.close()
    browser.close()

print(f'{sum(results)}/{len(results)} passed')
