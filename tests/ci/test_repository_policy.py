import importlib.util
from pathlib import Path
import tempfile
import unittest

spec=importlib.util.spec_from_file_location('repository_policy',Path(__file__).resolve().parents[2]/'scripts/ci/repository_policy.py')
policy=importlib.util.module_from_spec(spec)
spec.loader.exec_module(policy)

class RepositoryPolicyTest(unittest.TestCase):
    def test_current_and_next_release_versions(self):
        for version,code in [('1.7.211',271),('1.7.212',272)]:
            self.assertEqual((version,code),policy.validate_version(f"versionCode {code}\nversionName '{version}'\nversionCode 100000 + number"))
    def test_invalid_versions_rejected(self):
        for value in ["versionCode 0\nversionName '1.7.212'", "versionCode 272\nversionName 'next'", "versionCode 272\nversionCode 273\nversionName '1.7.212'"]:
            with self.assertRaises(ValueError):policy.validate_version(value)
    def test_workflow_restoration_blocked(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            directory=root/'.github/workflows'
            directory.mkdir(parents=True)
            (directory/'ml-independent.yml').write_text('current')
            policy.validate_workflows(root,['ml-independent.yml'])
            (directory/'old.yml').write_text('retired')
            with self.assertRaises(ValueError):policy.validate_workflows(root,['ml-independent.yml'])
            (directory/'old.yml').unlink()
            (directory/'ml-independent.yml').unlink()
            with self.assertRaises(ValueError):policy.validate_workflows(root,['ml-independent.yml'])

    def test_retired_runner_or_archive_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            policy.validate_retired_paths(root)
            for rel in ['scripts/run-jvm-isolated-compose.py','scripts/ci/isolation_audit.py','docs/ci/archive/workflows-17211']:
                item=root/rel
                item.parent.mkdir(parents=True,exist_ok=True)
                item.write_text('retired')
                with self.assertRaises(ValueError):policy.validate_retired_paths(root)
                item.unlink()

    def test_ci_allows_only_explicit_dispatch_or_marker(self):
        text = """on:
  push:
    branches: ['research/ml-ci-optimization-20261126']
  workflow_dispatch:
permissions:
  contents: read
jobs:
  plan:
    if: github.event_name == 'workflow_dispatch' || contains(github.event.head_commit.message, '[ci ')
  checks:
    strategy:
      fail-fast: false
      max-parallel: 4
"""
        policy.validate_ci_trigger(text)
        for invalid in [text.replace('  push:', '  pull_request:'),
                        text.replace('  workflow_dispatch:', '  schedule:'),
                        text.replace("contains(github.event.head_commit.message, '[ci ')", 'true'),
                        text.replace('fail-fast: false', 'fail-fast: true'),
                        text.replace('max-parallel:', 'other:')]:
            with self.assertRaises(ValueError):
                policy.validate_ci_trigger(invalid)
