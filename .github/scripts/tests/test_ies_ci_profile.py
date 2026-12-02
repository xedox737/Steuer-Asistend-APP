import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest

MODULE = pathlib.Path(__file__).resolve().parents[1] / 'ies-ci-profile.py'
SPEC = importlib.util.spec_from_file_location('ies_ci_profile', MODULE)
selector = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(selector)


class CiProfileTest(unittest.TestCase):
    def test_docs_only_pr(self):
        self.assertEqual(selector.select('pull_request', ['docs/ENGINEERING_SYSTEM.md', 'AGENTS.md']), 'DOCS')

    def test_main_manual_unknown_and_empty_are_full(self):
        for event, paths in [('push', ['docs/ENGINEERING_SYSTEM.md']), ('workflow_dispatch', ['AGENTS.md']), ('pull_request', []), ('other', ['AGENTS.md']), ('pull_request', ['unknown.md'])]:
            with self.subTest(event=event, paths=paths):
                self.assertEqual(selector.select(event, paths), 'FULL')

    def test_mixed_and_sensitive_changes_are_full(self):
        for path in ['app/src/main/java/X.kt', '.github/workflows/android-ci.yml', '.github/scripts/ies-ci-profile.py', 'app/build.gradle.kts', 'docs/../app/X.md', 'docs/bad\nname.md', '.agents/skills/foo/run.py', 'docs/guide.md.exe', 'docs/backup-persistence-inventory.md', 'docs/unknown.md']:
            with self.subTest(path=path):
                self.assertEqual(selector.select('pull_request', ['AGENTS.md', path]), 'FULL')

    def test_engineering_allowlist_and_full_fallback(self):
        helper = '.github/scripts/ies-tools.py'
        self.assertEqual(selector.select('pull_request', [helper]), 'ENGINEERING')
        self.assertEqual(selector.select('pull_request', [helper, 'docs/IES_EVIDENCE.md',
                         '.github/scripts/tests/test_ies_tools.py']), 'ENGINEERING')
        self.assertEqual(selector.select('pull_request', ['docs/IES_EVIDENCE.md']), 'DOCS')
        for path in ('.github/scripts/ies-ci-profile.py', '.github/scripts/tests/test_ies_ci_profile.py',
                     '.github/workflows/android-ci.yml', '.github/scripts/verify-test-execution.py',
                     'docs/VERIFY_CHANGES.md', 'app/build.gradle.kts', 'app/src/test/java/X.kt',
                     '.github/scripts/unknown.py'):
            with self.subTest(path=path):
                self.assertEqual(selector.select('pull_request', [helper, path]), 'FULL')
        for event in ('push', 'workflow_dispatch', 'pull_request_target'):
            self.assertEqual(selector.select(event, [helper]), 'FULL')
        self.assertEqual(selector.select('pull_request', [helper], regular=False), 'FULL')

    def test_real_git_diff_is_fail_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            def git(*args, input=None):
                return subprocess.check_output(['git', *args], cwd=root, stderr=subprocess.PIPE,
                                               input=input, text=True).strip()
            git('init', '-q', '-b', 'main')
            git('config', 'user.name', 'IES test')
            git('config', 'user.email', 'ies@example.invalid')
            doc = root / 'AGENTS.md'
            helper = root / '.github/scripts/ies-tools.py'
            helper.parent.mkdir(parents=True)
            doc.write_text('base\n')
            helper.write_text('base\n')
            git('add', '.')
            git('commit', '-qm', 'base')
            base = git('rev-parse', 'HEAD')
            def classify(base_sha=base):
                return subprocess.check_output([sys.executable, str(MODULE), '--event', 'pull_request',
                                                '--base', base_sha], cwd=root,
                                               stderr=subprocess.PIPE, text=True).strip()
            self.assertEqual(classify(), 'FULL')
            # Stage file-mode changes in the Git index so the fixture also works on Windows.
            relative = '.github/scripts/ies-tools.py'
            link_blob = git('hash-object', '-w', '--stdin', input='AGENTS.md')
            for change, staged, expected in (
                (lambda: doc.write_text('docs\n'), None, 'DOCS'),
                (lambda: helper.write_text('helper\n'), None, 'ENGINEERING'),
                (lambda: helper.unlink(), None, 'FULL'),
                (lambda: helper.rename(root / 'unknown.py'), None, 'FULL'),
                (lambda: None, lambda: git('update-index', '--chmod=+x', relative), 'FULL'),
                (lambda: None, lambda: git('update-index', '--cacheinfo', f'120000,{link_blob},{relative}'), 'FULL'),
                (lambda: (root / 'new.py').write_text('unknown\n'), None, 'FULL'),
            ):
                git('reset', '--hard', base)
                change()
                git('add', '-A')
                if staged:
                    staged()
                git('commit', '-qm', 'change')
                with self.subTest(expected=expected, diff=git('diff', '--name-status', base, 'HEAD')):
                    self.assertEqual(classify(), expected)
            git('reset', '--hard', base)
            doc.write_text('unrelated\n')
            git('add', '.')
            git('commit', '-qm', 'unrelated')
            unrelated = git('rev-parse', 'HEAD')
            git('reset', '--hard', base)
            doc.write_text('new docs\n')
            git('add', '.')
            git('commit', '-qm', 'docs')
            self.assertEqual(classify(unrelated), 'FULL')
            self.assertEqual(classify('0' * 40), 'FULL')
            self.assertEqual(classify('not-a-sha'), 'FULL')

    def test_scoped_agent_markdown_is_allowed(self):
        self.assertEqual(selector.select('pull_request', ['.agents/skills/immopilot-workflow/SKILL.md']), 'DOCS')

    def test_diff_failure_and_nonregular_are_full(self):
        self.assertEqual(selector.select('pull_request', None), 'FULL')
        self.assertEqual(selector.select('pull_request', ['docs/ENGINEERING_SYSTEM.md'], regular=False), 'FULL')


if __name__ == '__main__':
    unittest.main()
