import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

MODULE = Path(__file__).resolve().parents[1] / "run-room-attach-api35.py"
SPEC = importlib.util.spec_from_file_location("room_attach_api35", MODULE)
room_attach = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(room_attach)

CLASS = room_attach.EXPECTED_CLASS
METHOD = room_attach.EXPECTED_METHOD

# This fixture mirrors the actual connected AndroidJUnitRunner structure in
# run 48130242617, artifact outputs/androidTest-results/connected/debug/
# TEST-emulator-5554 - 15-_app-.xml: testsuites > testsuite > testcase.
ANDROID_RUNNER_XML = f'''<?xml version="1.0" encoding="UTF-8"?>
<testsuites tests="1" failures="0" errors="0" skipped="0" time="0.032" timestamp="2026-12-08T19:02:48" hostname="localhost">
  <testsuite name="{CLASS}" tests="1" failures="0" errors="0" skipped="0" time="0.032" timestamp="2026-12-08T19:02:48" hostname="localhost">
    <properties><property name="device" value="api35-emulator" /></properties>
    <testcase name="{METHOD}" classname="{CLASS}" time="0.032" />
  </testsuite>
</testsuites>
'''


def xml_report(text):
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "TEST-android-runner.xml"
        path.write_text(text, encoding="utf-8")
        return room_attach.summarize_xml(path.parent)


def log_text(messages):
    return "\n".join(
        f"12-08 19:02:48.123  1234  1234 I RoomAttachExperiment: {message}"
        for message in messages
    )


def failure_log(phase="attach", category="sqlite"):
    return (
        f"12-08 19:02:48.123  1234  1234 I RoomAttachFailure: "
        f"API 35, phase={phase}, category={category}"
    )


def expected_messages():
    states = (False, True, False)
    return [
        f"API 35, {stage}: ConnectionState(journalMode=wal, tempStore=2, "
        f"hasRoomTracking=true, hasConnectionMarker=true, hasAttachment={str(attached).lower()})"
        for stage, attached in zip(room_attach.EXPECTED_STAGES, states)
    ]


class RoomAttachApi35EvidenceTest(unittest.TestCase):
    def test_accepts_real_android_runner_xml_shape(self):
        report = xml_report(ANDROID_RUNNER_XML)
        self.assertTrue(report["passed"])
        self.assertEqual(report["expected_test_matches"], 1)
        self.assertEqual(report["xml_validation_errors"], [])

    def test_rejects_suite_failure_counter_not_reflected_by_case(self):
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"')
        report = xml_report(xml)
        self.assertFalse(report["passed"])
        self.assertIn("suite_counters_mismatch", report["xml_validation_errors"])

    def test_rejects_tests_counter_two_with_one_case(self):
        xml = ANDROID_RUNNER_XML.replace('tests="1"', 'tests="2"')
        report = xml_report(xml)
        self.assertFalse(report["passed"])
        self.assertIn("suite_counters_mismatch", report["xml_validation_errors"])

    def test_rejects_foreign_root(self):
        xml = ANDROID_RUNNER_XML.replace("<testsuites", "<test-results", 1).replace(
            "</testsuites>", "</test-results>"
        )
        report = xml_report(xml)
        self.assertFalse(report["passed"])
        self.assertIn("root_not_testsuites", report["xml_validation_errors"])

    def test_rejects_extra_case_even_with_consistent_counters(self):
        extra = '<testcase name="unexpected" classname="example.Other" />'
        xml = ANDROID_RUNNER_XML.replace('tests="1"', 'tests="2"').replace(
            "</testsuite>", f"{extra}</testsuite>"
        )
        report = xml_report(xml)
        self.assertFalse(report["passed"])
        self.assertEqual(report["testcases"], 2)
        self.assertEqual(report["unexpected_testcases"], 1)

    def test_failure_remains_counted_without_exporting_message(self):
        marker = "SENSITIVE" + "_SENTINEL"
        failure = f'<failure message="{marker}">private detail</failure>'
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"').replace(
            f'name="{METHOD}" classname="{CLASS}" time="0.032" />',
            f'name="{METHOD}" classname="{CLASS}" time="0.032">{failure}</testcase>',
        )
        report = xml_report(xml)
        encoded = json.dumps(report)
        self.assertFalse(report["passed"])
        self.assertEqual(report["failures"], 1)
        self.assertNotIn(marker, encoded)
        self.assertNotIn("private detail", encoded)

    def test_failure_exports_only_safe_exception_type_and_project_location(self):
        failure = f'''<failure message="private fixture value" type="android.database.sqlite.SQLiteException">
android.database.sqlite.SQLiteException: private fixture value
    at com.example.e2e.RoomAttachConnectionEmulatorTest.{METHOD}(RoomAttachConnectionEmulatorTest.kt:58)
    at android.database.sqlite.SQLiteConnection.execute(SQLiteConnection.java:999)
</failure>'''
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"').replace(
            f'name="{METHOD}" classname="{CLASS}" time="0.032" />',
            f'name="{METHOD}" classname="{CLASS}" time="0.032">{failure}</testcase>',
        )
        report = xml_report(xml)
        diagnostic = report["failure_diagnostic"]
        encoded = json.dumps(report)
        self.assertEqual(diagnostic["exception_type"], "android.database.sqlite.SQLiteException")
        self.assertEqual(diagnostic["source_locations"], ["RoomAttachConnectionEmulatorTest.kt:58"])
        self.assertNotIn("private fixture value", encoded)
        self.assertNotIn("SQLiteConnection.java:999", encoded)

    def test_failure_location_omits_unapproved_type_and_absolute_path(self):
        failure = '''<failure message="private value" type="/home/runner/Secret">
    at com.example.e2e.RoomAttachConnectionEmulatorTest.recordsPrimaryConnectionStateAcrossAttachAndDetach(/home/runner/Secret.kt:58)
</failure>'''
        xml = ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"').replace(
            f'name="{METHOD}" classname="{CLASS}" time="0.032" />',
            f'name="{METHOD}" classname="{CLASS}" time="0.032">{failure}</testcase>',
        )
        diagnostic = xml_report(xml)["failure_diagnostic"]
        self.assertIsNone(diagnostic["exception_type"])
        self.assertEqual(diagnostic["source_locations"], [])

    def test_accepts_exact_three_api35_room_attach_lines_in_order(self):
        report = room_attach.summarize_room_logs(log_text(expected_messages()), 0, 0)
        self.assertTrue(report["passed"])
        self.assertEqual(report["line_count"], 3)
        self.assertEqual(report["stages"], list(room_attach.EXPECTED_STAGES))
        self.assertEqual(len(report["sanitized_lines"]), 3)

    def test_skips_only_main_buffer_header_and_does_not_export_it(self):
        text = f"--------- beginning of main\n{log_text(expected_messages())}"
        report = room_attach.summarize_room_logs(text, 0, 0)
        self.assertTrue(report["passed"])
        self.assertEqual(report["line_count"], 3)
        self.assertEqual(len(report["sanitized_lines"]), 3)
        self.assertNotIn("beginning of main", "\n".join(report["sanitized_lines"]))

    def test_preserves_valid_phase_prefix_when_test_stops_early(self):
        report = room_attach.summarize_room_logs(log_text(expected_messages()[:1]), 0, 0)
        self.assertFalse(report["passed"])
        self.assertEqual(report["validated_phase_count"], 1)
        self.assertEqual(report["stages"], ["before ATTACH"])
        self.assertEqual(len(report["sanitized_lines"]), 1)
        self.assertIn("log_line_count_unexpected", report["validation_errors"])

    def test_preserves_valid_failure_phase_after_partial_room_state(self):
        report = room_attach.summarize_room_logs(
            f"{log_text(expected_messages()[:1])}\n{failure_log()}", 0, 0
        )
        self.assertFalse(report["passed"])
        self.assertTrue(report["evidence_valid"])
        self.assertEqual(report["validated_phase_count"], 1)
        self.assertEqual(report["failure_record"], {"phase": "attach", "category": "sqlite"})
        self.assertEqual(len(report["sanitized_lines"]), 2)

    def test_rejects_and_redacts_unrecognized_failure_payload(self):
        secret = "private" + "_failure_detail"
        bad_line = (
            "12-08 19:02:48.123  1234  1234 I RoomAttachFailure: "
            f"API 35, phase=attach, category=sqlite; {secret}"
        )
        report = room_attach.summarize_room_logs(bad_line, 0, 0)
        self.assertFalse(report["evidence_valid"])
        self.assertIsNone(report["failure_record"])
        self.assertEqual(report["sanitized_lines"], [])
        self.assertNotIn(secret, json.dumps(report))

    def test_rejects_attach_failure_after_all_measurements(self):
        report = room_attach.summarize_room_logs(
            f"{log_text(expected_messages())}\n{failure_log('attach', 'sqlite')}", 0, 0
        )
        self.assertFalse(report["evidence_valid"])
        self.assertIsNone(report["failure_record"])
        self.assertEqual(report["sanitized_lines"], [
            f"RoomAttachExperiment: {message}" for message in expected_messages()
        ])

    def test_rejects_stable_property_failure_without_all_measurements(self):
        report = room_attach.summarize_room_logs(
            f"{log_text(expected_messages()[:1])}\n"
            f"{failure_log('check_stable_property', 'assertion')}", 0, 0
        )
        self.assertFalse(report["evidence_valid"])
        self.assertIsNone(report["failure_record"])
        self.assertEqual(report["validated_phase_count"], 1)

    def test_classifies_cleanup_failure_separately_and_checks_its_phase(self):
        valid = room_attach.summarize_room_logs(
            f"{log_text(expected_messages()[:1])}\n{failure_log('room_close', 'other')}", 0, 0
        )
        self.assertTrue(valid["evidence_valid"])
        self.assertIsNone(valid["failure_record"])
        self.assertEqual(valid["cleanup_record"], {"phase": "room_close", "category": "other"})

        invalid_detach = room_attach.summarize_room_logs(
            failure_log("detach", "sqlite"), 0, 0
        )
        self.assertFalse(invalid_detach["evidence_valid"])
        self.assertIsNone(invalid_detach["cleanup_record"])

    def test_main_saves_failure_location_and_phase_before_returning_failure(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            artifacts = root / "artifacts"
            results = root / "results"
            results.mkdir()
            (results / "TEST-android-runner.xml").write_text(
                ANDROID_RUNNER_XML.replace('failures="0"', 'failures="1"').replace(
                    f'name="{METHOD}" classname="{CLASS}" time="0.032" />',
                    f'name="{METHOD}" classname="{CLASS}" time="0.032">'
                    f'<failure type="android.database.sqlite.SQLiteException">'
                    f'at com.example.e2e.RoomAttachConnectionEmulatorTest.{METHOD}'
                    f'(RoomAttachConnectionEmulatorTest.kt:58)</failure></testcase>',
                ),
                encoding="utf-8",
            )
            log_text_one_phase = f"{log_text(expected_messages()[:1])}\n{failure_log()}"
            real_run = room_attach.subprocess.run

            def fake_run(command, **kwargs):
                if command[:3] == ["adb", "logcat", "-c"]:
                    return mock.Mock(returncode=0)
                if command and command[0] == "gradle":
                    kwargs["stdout"].write(b"private gradle details")
                    return mock.Mock(returncode=1)
                if command[:4] == ["adb", "logcat", "-d", "-v"]:
                    kwargs["stdout"].write(log_text_one_phase)
                    return mock.Mock(returncode=0)
                return real_run(command, **kwargs)

            with mock.patch.object(room_attach, "ARTIFACTS", artifacts), \
                    mock.patch.object(room_attach, "RESULTS", results), \
                    mock.patch.object(room_attach, "SUMMARY", artifacts / "summary.json"), \
                    mock.patch.object(room_attach, "LOGCAT", artifacts / "room.log"), \
                    mock.patch.object(room_attach.subprocess, "run", side_effect=fake_run), \
                    mock.patch.object(room_attach.sys, "stdout"), \
                    mock.patch.object(room_attach.sys, "stderr"):
                self.assertEqual(room_attach.main(), 1)

            report = json.loads((artifacts / "summary.json").read_text(encoding="utf-8"))
            self.assertEqual(report["failure_diagnostic"]["source_locations"], [
                "RoomAttachConnectionEmulatorTest.kt:58"
            ])
            self.assertEqual(report["room_attach_logs"]["validated_phase_count"], 1)
            self.assertEqual(report["room_attach_logs"]["failure_record"], {
                "phase": "attach", "category": "sqlite"
            })
            self.assertEqual((artifacts / "room.log").read_text(encoding="utf-8").count("\n"), 2)
            self.assertNotIn("private gradle details", json.dumps(report))
            self.assertFalse((artifacts / ".room-attach-gradle-output.private").exists())
            self.assertFalse((artifacts / ".room-attach-logcat-output.private").exists())

    def test_does_not_skip_other_buffer_headers(self):
        text = f"--------- beginning of system\n{log_text(expected_messages())}"
        report = room_attach.summarize_room_logs(text, 0, 0)
        self.assertFalse(report["passed"])
        self.assertIn("log_line_format_invalid", report["validation_errors"])

    def test_rejects_extra_room_attach_log_line(self):
        messages = expected_messages() + [expected_messages()[-1]]
        report = room_attach.summarize_room_logs(log_text(messages), 0, 0)
        self.assertFalse(report["passed"])
        self.assertEqual(report["line_count"], 4)
        self.assertIn("log_line_count_unexpected", report["validation_errors"])
        self.assertEqual(report["validated_phase_count"], 3)

    def test_rejects_non_api35_or_wrong_stage_log(self):
        messages = expected_messages()
        messages[1] = messages[1].replace("API 35", "API 34")
        report = room_attach.summarize_room_logs(log_text(messages), 0, 0)
        self.assertFalse(report["passed"])
        self.assertIn("log_stage_or_api_unexpected", report["validation_errors"])

    def test_rejects_unexpected_state_payload_without_preserving_it(self):
        messages = expected_messages()
        messages[0] = messages[0].replace("journalMode=wal", "journalMode=unexpected-value")
        report = room_attach.summarize_room_logs(log_text(messages), 0, 0)
        self.assertFalse(report["passed"])
        self.assertIn("log_state_format_invalid", report["validation_errors"])
        self.assertEqual(report["sanitized_lines"], [])


if __name__ == "__main__":
    unittest.main()
