import subprocess, os, re, sys, tempfile
wf = open(sys.argv[1], encoding='utf-8').read().replace('\r\n', '\n')
block = wf.split('        run: |\n', 1)[1].split('\n  build:\n', 1)[0]
script = '\n'.join(line[10:] for line in block.split('\n'))
script, n = re.subn(r'git diff --name-only.*?> "\$RUNNER_TEMP/changed-paths"', 'printf "%s\\\\0" $PATHS > "$RUNNER_TEMP/changed-paths"', script)
assert n == 1
open('filter.sh', 'w', newline='\n').write(script)
for paths in ['frontend/office/src/main.tsx', 'frontend/AGENTS.md', 'contracts/openapi/user-service.json',
              '.github/workflows/ci.yml', 'README.md', 'user-service/build.gradle.kts', 'docs/design/DESIGN.md']:
    out = os.path.abspath('filter.out'); open(out, 'w').close()
    env = dict(os.environ, EVENT_NAME='pull_request', PATHS=paths, RUNNER_TEMP='.', GITHUB_OUTPUT='filter.out')
    subprocess.run(['C:/Program Files/Git/bin/bash.exe', 'filter.sh'], cwd=sys.argv[2], env=dict(env, RUNNER_TEMP=os.path.abspath('.').replace('\\', '/'), GITHUB_OUTPUT=out.replace('\\', '/')) , check=False, capture_output=True) if False else subprocess.run(['C:/Program Files/Git/bin/bash.exe', os.path.abspath('filter.sh').replace('\\', '/')], cwd=sys.argv[2], env=dict(env, RUNNER_TEMP=os.path.abspath('.').replace('\\', '/'), GITHUB_OUTPUT=out.replace('\\', '/')), check=True, capture_output=True)
    res = dict(l.split('=', 1) for l in open(out).read().split('\n') if '=' in l)
    print(f"{paths:40} frontend_changed={res['frontend_changed']:5} services=[{res['services']}]")
