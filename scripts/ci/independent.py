#!/usr/bin/env python3
"""Independent CI planner and worker. No implicit qualification or test expansion."""
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import shutil
import importlib.util
from collections import defaultdict

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / 'ci-output'
PLAN = OUT / 'independent-plan.json'
PREFIX = 'com.domenota.medialoader.'
STAGES = ('build', 'lint', 'core', 'app', 'ui', 'tests', 'guards', 'device', 'planner')
GROUPS = ('core', 'app', 'ui')

def load(name, path):
    spec = importlib.util.spec_from_file_location(name, ROOT / path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

def csv(raw):
    if not raw:
        return []
    parts = [x.strip() for x in raw.split(',')]
    if not all(parts) or len(set(parts)) != len(parts):
        raise ValueError('Empty or duplicate selection: ' + raw)
    return parts

def bounded(raw, minimum, maximum):
    if not re.fullmatch(r'[0-9]+', raw or '') or not minimum <= int(raw) <= maximum:
        raise ValueError('Invalid numeric selection: ' + str(raw))
    return int(raw)

def request(env):
    defaults = dict(stages='build', profiles='', filters='', shards='2', parallel='4')
    if env.get('GITHUB_EVENT_NAME') == 'workflow_dispatch':
        raw = {key: env.get('REQUEST_' + key.upper()) or val for key, val in defaults.items()}
    else:
        matches = re.findall(r'\[ci ([^\]\n]+)\]', env.get('HEAD_MESSAGE', ''))
        if len(matches) != 1:
            raise ValueError('Require exactly one [ci ...] marker')
        args = shlex.split(matches[0])
        if not args:
            raise ValueError('Missing stage selection')
        raw = dict(defaults, stages=args[0])
        seen = set()
        for token in args[1:]:
            key, sep, val = token.partition('=')
            if not sep or key not in ('profiles', 'filters', 'shards', 'parallel') or key in seen or not val:
                raise ValueError('Invalid CI option: ' + token)
            raw[key] = val
            seen.add(key)
    stages = csv(raw['stages'])
    if stages == ['full']:
        stages = ['build', 'lint', 'core', 'app', 'ui', 'guards', 'device']
    if not stages or set(stages) - set(STAGES):
        raise ValueError('Unknown stage: ' + str(stages))
    if 'tests' in stages and set(stages) & set(GROUPS):
        raise ValueError('Use targeted tests OR grouped core/app/ui, not both')
    if 'tests' not in stages and (raw['profiles'] or raw['filters']):
        raise ValueError('Profiles and filters require the tests stage')
    if 'tests' in stages and not (raw['profiles'] or raw['filters']):
        raise ValueError('Targeted tests require profiles or exact filters; use core/app/ui for groups')
    return stages, csv(raw['profiles']), csv(raw['filters']), bounded(raw['shards'], 1, 8), bounded(raw['parallel'], 1, 16)

def group(key):
    cls = key.split('#', 1)[0]
    if cls.startswith(PREFIX + 'core.'):
        return 'core'
    if cls.startswith(PREFIX + 'ui.'):
        return 'ui'
    return 'app'

def select_filters(inventory, filters):
    selected = set()
    for f in filters:
        target = f if f.startswith(PREFIX) else PREFIX + f
        found = {key for key in inventory if key == target or key.split('#', 1)[0] == target}
        if not found:
            raise ValueError('Unknown exact test class/method: ' + f)
        selected.update(found)
    return selected

def split_ids(ids, count):
    by_class = defaultdict(list)
    for key in sorted(ids):
        by_class[key.split('#', 1)[0]].append(key)
    if not by_class:
        raise ValueError('Empty test group')
    bins = [[] for _ in range(min(count, len(by_class)))]
    for cls, keys in sorted(by_class.items(), key=lambda item: (-len(item[1]), item[0])):
        min(bins, key=len).extend(keys)
    return [sorted(items) for items in bins]

def make_plan(req, inventory, profile_selector):
    stages, profiles, filters, shards, parallel = req
    jobs, selected = [], {}
    for stage in stages:
        if stage in GROUPS or stage == 'tests':
            ids = {key for key in inventory if group(key) == stage} if stage != 'tests' else set()
            if stage == 'tests':
                if profiles:
                    ids.update(profile_selector(profiles))
                ids.update(select_filters(inventory, filters))
            if not ids or not ids <= set(inventory):
                raise ValueError('Empty or invalid selected inventory')
            for n, keys in enumerate(split_ids(ids, shards), 1):
                job_id = f'{stage}-{n:02d}'
                jobs.append({'id': job_id, 'kind': 'tests', 'name': f'{stage} {n} ({len(keys)} tests)'})
                selected[job_id] = keys
        else:
            jobs.append({'id': stage, 'kind': stage, 'name': stage})
    flat = [key for keys in selected.values() for key in keys]
    if len(flat) != len(set(flat)):
        raise ValueError('Overlapping test shards')
    return {'jobs': jobs, 'selected': selected, 'parallel': parallel, 'stages': stages,
            'profiles': profiles, 'filters': filters, 'test_count': len(flat)}

def inventory():
    return json.loads((ROOT / 'docs/ci/required-jvm-tests.json').read_text())

def plan():
    gate = load('ml_gate', 'scripts/ci/gate.py')
    gate.clean_inputs()
    policy = load('ml_policy', 'scripts/ci/repository_policy.py')
    policy.main()
    req = request(os.environ)
    def profile_selector(names):
        focused = load('ml_focused', 'scripts/ci/focused.py')
        runner = load('ml_runner', 'scripts/run-jvm-ci.py')
        return focused.make_plan(focused.profiles(','.join(names)), runner)[0]
    data = make_plan(req, inventory(), profile_selector)
    data['sha'] = gate.exact_sha()
    OUT.mkdir(exist_ok=True)
    PLAN.write_text(json.dumps(data, indent=2) + '\n')
    with open(os.environ['GITHUB_OUTPUT'], 'a') as f:
        f.write('matrix=' + json.dumps(data['jobs'], separators=(',', ':')) + '\n')
        f.write('parallel=' + str(data['parallel']) + '\n')
    summary = 'Selected jobs: ' + ', '.join(j['name'] for j in data['jobs']) + '\nExact selected tests: ' + str(data['test_count']) + '\nMax parallel: ' + str(data['parallel']) + '\n'
    print(summary)
    if os.getenv('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as f:
            f.write(summary)

def check():
    gate = load('ml_gate', 'scripts/ci/gate.py')
    gate.clean_inputs()
    data = json.loads(PLAN.read_text())
    job = json.loads(os.environ['CI_JOB'])
    if data['sha'] != gate.exact_sha() or job not in data['jobs']:
        raise ValueError('Job not selected for this exact source')
    return gate, data, job

def run_tests(gate, ids):
    runner = load('ml_runner', 'scripts/run-jvm-ci.py')
    inv = inventory()
    wanted = {k: inv[k] for k in ids}
    expected = {tuple(key.split('#', 1)) for key in wanted}
    isolated_all = runner.expected_methods('full')
    isolated = [key for key in isolated_all if key in expected]
    bulk = expected - set(isolated)
    isolated_classes = {cls for cls, _ in isolated_all}
    if any(cls in isolated_classes for cls, _ in bulk):
        raise ValueError('Stale isolated test inventory')
    root = runner.SHARDS / 'independent'
    shutil.rmtree(root, ignore_errors=True)
    root.mkdir(parents=True)
    cases = {}
    if bulk:
        args = ['-PmlIsolatedComposeBulk=full', '--console=plain']
        classes = defaultdict(set)
        all_methods = defaultdict(set)
        for cls, method in bulk:
            classes[cls].add(method)
        for key in inv:
            cls, method = key.split('#', 1)
            all_methods[cls].add(method)
        for cls, methods in sorted(classes.items()):
            # Exact class selector for a complete class, exact methods otherwise.
            selectors = [cls] if methods == all_methods[cls] else [cls + '.' + method for method in sorted(methods)]
            for selector in selectors:
                args.extend(['--tests', selector])
        code, observed = runner.run_shard('bulk', args, root)
        if code or set(observed) != bulk:
            raise ValueError('Bulk exit or test identity mismatch: missing=%s extra=%s' %
                             (sorted(bulk - set(observed)), sorted(set(observed) - bulk)))
        cases.update(observed)
    if isolated:
        for label, key, code, observed in runner.run_batch(isolated, root):
            if code or set(observed) != {key} or key in cases:
                raise ValueError('Isolated test result mismatch: ' + label)
            cases.update(observed)
    if set(cases) != expected:
        raise ValueError('Incomplete selected test coverage')
    runner.merge_cases(cases)
    return gate.validate_cases(runner.RESULTS, wanted)

def run():
    gate, data, job = check()
    kind = job['kind']
    result = {'sha': data['sha'], 'job': job, 'qualification': False}
    if kind == 'tests':
        result.update(run_tests(gate, data['selected'][job['id']]))
    elif kind == 'planner':
        subprocess.run([sys.executable, 'scripts/ci/test_independent.py'], cwd=ROOT, check=True)
    elif kind == 'guards':
        subprocess.run(['bash', 'scripts/ci/source-guards.sh'], cwd=ROOT, check=True)
    else:
        tasks = {'build': [':app:assembleRelease'], 'lint': [':app:lintDebug'],
                 'device': [':app:compileDebugAndroidTestKotlin', ':app:compileDebugAndroidTestJavaWithJavac']}
        cmd = [os.environ['ML_GRADLE'], *tasks[kind], '-Parm64Release=true', '--console=plain', '--stacktrace']
        if gate.stage(kind, cmd):
            raise RuntimeError('Selected Gradle stage failed')
        if kind == 'build':
            subprocess.run([sys.executable, 'scripts/ci/candidate.py'], cwd=ROOT, check=True)
    (OUT / 'independent-result.json').write_text(json.dumps(result, indent=2) + '\n')

if __name__ == '__main__':
    {'plan': plan, 'check': check, 'run': run}[sys.argv[1]]()
