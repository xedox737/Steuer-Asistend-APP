import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

MODULE = Path(__file__).resolve().parents[1] / "run-room-diagnostic-api35.py"
SPEC = importlib.util.spec_from_file_location("room_diagnostic_api35", MODULE)
room_diagnostic = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(room_diagnostic)

CLASS = room_diagnostic.EXPECTED_CLASS
METHOD = room_diagnostic.EXPECTED_METHOD

# Shape follows the real connected AndroidJUnitRunner report from run
# 48130242617, artifact path outputs/androidTest-results/connected/debug/
# TEST-emulator-5554 - 15-_app-.xml (testsuites > testsuite > testcase).
ANDROID_RUNNER_XML = f'''<?xml version="1.0" encoding="UTF-8"?>
<testsuites tests="1" failures="0" errors="0" skipped="0" time="0.032" timestamp="2026-12-08T19:02:48" hostname="localhost">
  <testsuite name="{CLASS}" tests="1" failures="0" errors="0" skipped="0" time="0.032" timestamp="2026-12-08T19:02:48" hostname="localhost">
    <properties><property name="device" value="api35-emulator" /></properties>
    <testcase name="{METHOD}" classname="{CLASS}" time="0.032" />
  </testsuite>
</testsuites>
'''


def report_for(xml_text):
    temp = tempfile.TemporaryDirectory()
    path = Path(temp.name) / "TEST-android-runner.xml"
    path.write_text(xml_text, encoding="utf-8")
    report = room_diagnostic.summarize(path.parent, 0, 0)
    temp.cleanup()
    return report


class RoomDiagnosticReportTest(unittest.TestCase):
    def test_accepts_real_android_runner_suite_structure(self):
        report = report_for(ANDROID_RUNNER_XML)
        self.assertTrue(report["passed"])
        self.assertEqual(report["expected_test_matches"], 1)
        self.assertEqual(report["xml_validation_errors"], [])

    def test_rejects_suite_failure_count_not_reflected_by_testcase(self):
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"')
        report = report_for(xml)
        self.assertFalse(report["passed"])
        self.assertIn("suite_counters_mismatch", report["xml_validation_errors"])

    def test_rejects_tests_counter_of_two_with_only_one_testcase(self):
        xml = ANDROID_RUNNER_XML.replace('tests="1"', 'tests="2"')
        report = report_for(xml)
        self.assertFalse(report["passed"])
        self.assertIn("suite_counters_mismatch", report["xml_validation_errors"])

    def test_rejects_root_total_that_disagrees_with_its_suite(self):
        xml = ANDROID_RUNNER_XML.replace('<testsuites tests="1"', '<testsuites tests="2"')
        report = report_for(xml)
        self.assertFalse(report["passed"])
        self.assertIn("root_counters_mismatch", report["xml_validation_errors"])

    def test_rejects_foreign_root_even_when_it_contains_expected_case(self):
        xml = ANDROID_RUNNER_XML.replace("<testsuites", "<test-results", 1).replace("</testsuites>", "</test-results>")
        report = report_for(xml)
        self.assertFalse(report["passed"])
        self.assertIn("root_not_testsuites", report["xml_validation_errors"])

    def test_rejects_additional_testcase(self):
        extra = '<testcase name="unexpected" classname="example.Other" />'
        xml = ANDROID_RUNNER_XML.replace('tests="1"', 'tests="2"').replace(
            f"</testsuite>", f"{extra}</testsuite>"
        )
        report = report_for(xml)
        self.assertFalse(report["passed"])
        self.assertEqual(report["unexpected_testcases"], 1)

    def test_failure_remains_counted_without_exporting_message(self):
        marker = "SENSITIVE" + "_SENTINEL"
        failure = f'<failure message="{marker}">private detail</failure>'
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"').replace(
            f"name=\"{METHOD}\" classname=\"{CLASS}\" time=\"0.032\" />",
            f"name=\"{METHOD}\" classname=\"{CLASS}\" time=\"0.032\">{failure}</testcase>",
        )
        report = report_for(xml)
        encoded = json.dumps(report)
        self.assertFalse(report["passed"])
        self.assertEqual(report["failures"], 1)
        self.assertNotIn(marker, encoded)
        self.assertNotIn("private detail", encoded)


if __name__ == "__main__":
    unittest.main()
