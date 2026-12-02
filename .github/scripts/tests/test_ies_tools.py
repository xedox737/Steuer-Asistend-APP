import importlib.util
import pathlib
import tempfile
import unittest
from unittest.mock import patch
import subprocess
import sys

MODULE = pathlib.Path(__file__).resolve().parents[1] / 'ies-tools.py'
SPEC = importlib.util.spec_from_file_location('ies_tools', MODULE)
tools = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(tools)


class IesToolsTest(unittest.TestCase):
    def test_search_is_bounded_and_literal(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            subprocess.run(['git', 'init', '-q', str(root)], check=True)
            source = root / 'app/src/A.kt'
            source.parent.mkdir(parents=True)
            source.write_text('a.b\naxb\na.b\n')
            subprocess.run(['git', 'add', '.'], cwd=root, check=True)
            with patch.object(tools, 'ROOT', root):
                self.assertEqual(tools.index('a.b', 1),
                                 {'matches': 2, 'results': ['app/src/A.kt:1:a.b']})
                self.assertEqual(tools.index('not found', 1), {'matches': 0, 'results': []})

    def test_search_error_is_not_empty_success(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(tools, 'ROOT', pathlib.Path(directory)):
            with self.assertRaises(RuntimeError):
                tools.index('foo', 1)

    def test_reports_distinguish_missing_failed_skipped_and_success(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertEqual(tools.reports(directory)['tests'], 0)
            path = pathlib.Path(directory) / 'TEST-example.xml'
            path.write_text('<testsuite><testcase classname="T" name="ok"/><testcase classname="T" name="bad"><failure/></testcase><testcase classname="T" name="skip"><skipped/></testcase></testsuite>')
            result = tools.reports(directory)
            self.assertEqual((result['tests'], result['failures'], result['skipped']), (3, 1, 1))

    def test_reports_reject_suite_placeholders(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / 'TEST-placeholder.xml'
            path.write_text('<testsuite><testcase classname="T" name="ok"/>'
                            '<testcase classname="Gradle Test Run :app:testDebugUnitTest" '
                            'name="Unexecuted"/></testsuite>')
            result = tools.reports(directory)
            self.assertEqual((result['tests'], result['placeholders']), (1, 1))
            cli = subprocess.run([sys.executable, str(MODULE), 'reports', directory], capture_output=True, text=True)
            self.assertNotEqual(cli.returncode, 0)

    def test_critical_route_preserves_independent_review(self):
        self.assertIn('independent-reviewer-if-available', tools.route('CRITICAL'))
        self.assertEqual(tools.route('FAST'), ['implementer'])
