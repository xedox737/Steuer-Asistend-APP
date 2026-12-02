import importlib.util
import pathlib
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

    def test_scoped_agent_markdown_is_allowed(self):
        self.assertEqual(selector.select('pull_request', ['.agents/skills/immopilot-workflow/SKILL.md']), 'DOCS')

    def test_diff_failure_and_nonregular_are_full(self):
        self.assertEqual(selector.select('pull_request', None), 'FULL')
        self.assertEqual(selector.select('pull_request', ['docs/ENGINEERING_SYSTEM.md'], regular=False), 'FULL')


if __name__ == '__main__':
    unittest.main()
