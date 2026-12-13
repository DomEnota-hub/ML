import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('focused', Path(__file__).parents[2]/'scripts/ci/focused.py')
focused = importlib.util.module_from_spec(spec)
spec.loader.exec_module(focused)

class FocusedTest(unittest.TestCase):
    def test_explicit_modes_and_risk_lint(self):
        self.assertEqual(focused.resolve_request('quick','archive,privacy','',[],'false'),(('archive','privacy'),True))
        self.assertEqual(focused.resolve_request('quick','baseline','ci:quick-navigation',['ci:quick-navigation'],'false'),(('navigation',),False))
        self.assertEqual(focused.resolve_request('verify','baseline','ci:verify',['ci:verify'],'false'),(('baseline',),False))
        self.assertEqual(focused.resolve_request('quick','baseline','',[],'true'),(('baseline',),True))
        for args in [('quick','unknown','',[],'false'),('quick','archive,archive','',[],'false'),
                     ('quick','archive,','',[],'false'),('verify','archive','',[],'false'),
                     ('quick','baseline','ci:quick-archive',['ci:quick-archive','ci:verify'],'false'),
                     ('verify','baseline','ci:quick-archive',['ci:quick-archive'],'false'),
                     ('quick','baseline','ci:quick-archive',[],'false')]:
            with self.assertRaises(ValueError):
                focused.resolve_request(*args)

    def test_real_inventory_profiles_preserve_baseline_and_isolation(self):
        runner = focused.load('runner', 'scripts/run-jvm-ci.py')
        base, _, _ = focused.make_plan(('baseline',), runner)
        self.assertTrue(base)
        for name in focused.PROFILES:
            selected, bulk, isolated = focused.make_plan((name,), runner)
            self.assertTrue(set(base) <= set(selected))
            self.assertEqual(set(selected), {k for k in selected if k.split('#')[0] in bulk} |
                             {c+'#'+m for c,m in isolated})
            self.assertTrue(set(bulk).isdisjoint(c for c,m in runner.expected_methods('full')))
        a, archive_bulk, archive_isolated = focused.make_plan(('archive',), runner)
        scan_cls = 'com.domenota.medialoader.ui.screens.music.MusicScanModeControlsTest'
        self.assertNotIn(scan_cls, archive_bulk)
        self.assertEqual({m for c, m in archive_isolated if c == scan_cls}, {
            'savedMatchingModeAlwaysContinuesInsteadOfOpeningScopePicker',
            'resultGroupsUseCorrectRussianGrammaticalForm',
            'pausedResultsFollowContinueAndOnlyPositiveSavedGroupsCanOpen',
            'changingModeDoesNotStartAndPauseIsNotFailure',
        })
        n, _, _ = focused.make_plan(('navigation',), runner)
        combined, _, _ = focused.make_plan(('archive','navigation'), runner)
        self.assertEqual(set(combined), set(a)|set(n))
        self.assertTrue(any('.DownloadGroupCardUiTest#archiveActionRunsDirectlyWithoutOpeningGroupOrConfirmation' in k for k in a))

    def test_missing_baseline_and_isolation_inventory_rejected(self):
        runner = focused.load('runner', 'scripts/run-jvm-ci.py')
        baseline = (focused.ROOT/'scripts/ci/focused-tests.txt').read_text().splitlines()
        import json
        inventory = json.loads((focused.ROOT/'docs/ci/required-jvm-tests.json').read_text())
        isolated = runner.expected_methods('full')
        with self.assertRaises(ValueError):
            focused.select(inventory, baseline+['missing.Test'], ('baseline',), isolated)
        selected, _, methods = focused.select(inventory, baseline, ('archive',), isolated)
        self.assertTrue(methods)
        c,m=methods[0]
        bad=dict(inventory)
        bad.pop(c+'#'+m)
        with self.assertRaises(ValueError):
            focused.select(bad, baseline, ('archive',), isolated)

    def test_qa_requests(self):
        self.assertEqual(focused.resolve_request('qa','chrome','',[],'false'),(('chrome',),False))
        self.assertEqual(focused.resolve_request('qa','baseline','ci:qa-storage',['ci:qa-storage'],'false'),(('storage',),True))
        self.assertEqual(focused.resolve_request('qa','chrome,collections','',[],'true'),(('chrome','collections'),True))
        for args in [('qa','baseline','',[],'false'),
                     ('qa','chrome','ci:quick-chrome',['ci:quick-chrome'],'false'),
                     ('qa','chrome','ci:qa-chrome',['ci:qa-chrome','ci:verify'],'false')]:
            with self.assertRaises(ValueError):
                focused.resolve_request(*args)

    def test_risk_and_split_profiles(self):
        runner = focused.load('runner', 'scripts/run-jvm-ci.py')
        chrome, _, isolated = focused.make_plan(('chrome',),runner)
        self.assertFalse(isolated)
        self.assertTrue(any('MediaNavigationDrawerTest#' in k for k in chrome))
        self.assertFalse(any('MusicDuplicate' in k for k in chrome))
        nav, _, nav_isolated = focused.make_plan(('navigation',),runner)
        self.assertFalse(any('MediaOrganizationScreenTest' in c or 'LastCollectionCoverPresentationTest' in c for c,m in nav_isolated))
        collection, _, methods = focused.make_plan(('collections',),runner)
        self.assertTrue(any('MediaOrganizationScreenTest' in c for c,m in methods))
        self.assertTrue(any('LastCollectionCoverPresentationTest' in c for c,m in methods))
        library, _, _ = focused.make_plan(('library',),runner)
        self.assertTrue(any('MusicDurationBackfillTest#' in k for k in library))
        media, _, _ = focused.make_plan(('media',), runner)
        for cls in ('ui.screens.PlaylistTracksScreenTest', 'ui.screens.PhotoEditorStageOneUiTest',
                    'data.editor.PhotoEditorIntegratedRegressionTest', 'ui.components.HitMozSearchPageGateTest',
                    'ui.components.HitMozSelectionGuardTest', 'ui.components.MuzmoDomProbePolicyTest'):
            self.assertTrue(any(k.startswith(focused.PREFIX+cls+'#') for k in media), cls)
        for name in focused.GUARDED_PROFILES:
            required, _, _ = focused.make_plan((name,),runner)
            self.assertTrue(all(any(k.startswith(focused.PREFIX+c+'#') for k in required) for c in focused.GUARDS))

    def test_worker_markers_reject_missing_duplicate_extra(self):
        methods=[('A','first'),('B','second')]
        good=['ML_CI_TEST_EXECUTED task=:app:testDebugUnitTest',
              'ML_CI_TEST_EXECUTED task=:app:mlCiIsolated000',
              'ML_CI_TEST_EXECUTED task=:app:mlCiIsolated001']
        focused.validate_markers(good, methods)
        focused.validate_markers(good[:1], [])
        for markers in [good[:-1],good+[good[0]],good+['ML_CI_TEST_EXECUTED task=:app:other']]:
            with self.assertRaises(ValueError):
                focused.validate_markers(markers, methods)

if __name__ == '__main__':
    unittest.main()
