#!/usr/bin/env python3
"""Host-only planner regression checks; never auto-run Android tests."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('independent', Path(__file__).with_name('independent.py'))
ci = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci)
P = ci.PREFIX
INV = {P + x: {'skipped': False} for x in ('core.A#a', 'core.A#b', 'data.B#c', 'ui.C#d', 'ui.D#e')}

class PlannerTests(unittest.TestCase):
    def req(self, marker):
        return ci.request({'GITHUB_EVENT_NAME': 'push', 'HEAD_MESSAGE': marker})
    def plan(self, marker):
        return ci.make_plan(self.req(marker), INV, lambda names: {P + 'data.B#c'})
    def test_build_only(self):
        plan = self.plan('[ci build]')
        self.assertEqual([j['kind'] for j in plan['jobs']], ['build'])
        self.assertEqual(plan['test_count'], 0)
    def test_planner_only(self):
        plan = self.plan('[ci planner]')
        self.assertEqual([j['kind'] for j in plan['jobs']], ['planner'])
        self.assertEqual(plan['test_count'], 0)
    def test_parallel_groups(self):
        plan = self.plan('[ci build,core,app,ui shards=2 parallel=3]')
        self.assertEqual(plan['parallel'], 3)
        self.assertEqual(plan['test_count'], len(INV))
        self.assertEqual(len(plan['jobs']), 5)
    def test_targeted_union_deduplicates(self):
        plan = self.plan('[ci tests profiles=storage filters=data.B#c,ui.C#d shards=2]')
        self.assertEqual(plan['test_count'], 2)
        self.assertEqual(len(plan['jobs']), 2)
    def test_exact_method(self):
        plan = self.plan('[ci tests filters=core.A#a]')
        self.assertEqual(list(plan['selected'].values()), [[P + 'core.A#a']])
    def test_dispatch_default(self):
        self.assertEqual(ci.request({'GITHUB_EVENT_NAME':'workflow_dispatch'})[0], ['build'])
    def test_full_explicit(self):
        self.assertEqual(self.plan('[ci full]')['test_count'], len(INV))
    def test_bad_requests(self):
        for marker in ('normal commit', '[ci tests]', '[ci build filters=core.A]', '[ci tests,ui filters=core.A]', '[ci build shards=0]', '[ci build parallel=17]', '[ci build][ci lint]', '[ci tests filters=missing.Class]'):
            with self.subTest(marker=marker), self.assertRaises(ValueError):
                self.plan(marker)

if __name__ == '__main__':
    unittest.main()
