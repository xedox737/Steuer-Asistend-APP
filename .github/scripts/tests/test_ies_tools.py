import importlib.util
import pathlib
import tempfile
import unittest
from unittest.mock import patch
import subprocess

MODULE = pathlib.Path(__file__).resolve().parents[1] / 'ies-tools.py'
SPEC = importlib.util.spec_from_file_location('ies_tools', MODULE)
tools = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(tools)


class IesToolsTest(unittest.TestCase):
    def test_search_is_bounded_and_literal(self):
        with patch.object(tools.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, 'a:1:foo\nb:2:foo\n', '')) as run:
            self.assertEqual(tools.index('foo', 1), {'matches': 2, 'results': ['a:1:foo']})
            self.assertIn('-F', run.call_args.args[0])

    def test_search_error_is_not_empty_success(self):
        with patch.object(tools.subprocess, 'run', return_value=subprocess.CompletedProcess([], 2, '', 'fatal')):
            with self.assertRaises(RuntimeError):
                tools.index('foo', 1)

    def test_reports_distinguish_missing_failed_skipped_and_success(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertEqual(tools.reports(directory)['tests'], 0)
            path = pathlib.Path(directory) / 'TEST-example.xml'
            path.write_text('<testsuite><testcase classname="T" name="ok"/><testcase classname="T" name="bad"><failure/></testcase><testcase classname="T" name="skip"><skipped/></testcase></testsuite>')
            result = tools.reports(directory)
            self.assertEqual((result['tests'], result['failures'], result['skipped']), (3, 1, 1))

    def test_critical_route_preserves_independent_review(self):
        self.assertIn('independent-reviewer-if-available', tools.route('CRITICAL'))
        self.assertEqual(tools.route('FAST'), ['implementer'])
