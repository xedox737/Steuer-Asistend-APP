#!/usr/bin/env python3
"""Run one pinned API 35 Room ATTACH test and retain only bounded evidence."""
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

EXPECTED_SHA = "8e965128022f2481f6edeecff66e9592b3b88142"
EXPECTED_CLASS = "com.example.e2e.RoomAttachConnectionEmulatorTest"
EXPECTED_METHOD = "recordsPrimaryConnectionStateAcrossAttachAndDetach"
EXPECTED_STAGES = ("before ATTACH", "after ATTACH / before DETACH", "after DETACH")
FAILURE_PHASE_STAGE_COUNTS = {
    "environment": (0, 0),
    "fixture_directory": (0, 0),
    "room_open": (0, 0),
    "fixture_insert": (0, 0),
    "create_temp_marker": (0, 0),
    "before_attach_snapshot": (0, 0),
    "baseline_wal": (1, 1),
    "baseline_room_tracking": (1, 1),
    "baseline_connection_marker": (1, 1),
    "baseline_attachment": (1, 1),
    "attach": (1, 1),
    "after_attach_snapshot": (1, 2),
    "check_attachment": (2, 2),
    "after_detach_snapshot": (2, 3),
    "check_detached": (3, 3),
    "integrity_check": (3, 3),
    "check_stable_property": (3, 3),
}
CLEANUP_PHASE_STAGE_COUNTS = {
    # DETACH is only entered after ATTACH succeeds, before the final snapshot.
    "detach": (1, 2),
    # Close and fixture cleanup may run while unwinding failures from any phase;
    # retain them as cleanup evidence, never as the underlying failure cause.
    "room_close": (0, 3),
    "fixture_cleanup": (0, 3),
}
FAILURE_CATEGORIES = frozenset({"sqlite", "assertion", "state", "other"})
MAIN_BUFFER_HEADER = "--------- beginning of main"
RESULTS = Path("app/build/outputs/androidTest-results/connected")
ARTIFACTS = Path("app/build/emulator-e2e")
SUMMARY = ARTIFACTS / "room-attach-diagnostic-summary.json"
LOGCAT = ARTIFACTS / "room-attach-experiment.log"
COUNTERS = ("tests", "failures", "errors", "skipped")
SUITE_CHILDREN = {"properties", "testcase", "system-out", "system-err"}
CASE_CHILDREN = {"failure", "error", "skipped", "system-out", "system-err"}
THREADTIME = re.compile(
    r"^\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}\s+\d+\s+\d+\s+I "
    r"(?P<tag>RoomAttachExperiment|RoomAttachFailure): (?P<message>.+)$"
)
STATE_MESSAGE = re.compile(
    r"^API (?P<api>\d+), (?P<stage>before ATTACH|after ATTACH / before DETACH|after DETACH): "
    r"ConnectionState\(journalMode=[A-Za-z_]+, tempStore=\d+, "
    r"hasRoomTracking=(?:true|false), hasConnectionMarker=(?:true|false), "
    r"hasAttachment=(?:true|false)\)$"
)
FAILURE_MESSAGE = re.compile(
    r"^API 35, phase=(?P<phase>[a-z_]+), category=(?P<category>[a-z]+)$"
)
SAFE_EXCEPTION_TYPE = re.compile(r"^(?:[A-Za-z_$][A-Za-z0-9_$]*\.)+[A-Za-z_$][A-Za-z0-9_$]*$")
APP_STACK_FRAME = re.compile(
    r"^\s*at\s+com\.example(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+\."
    r"[A-Za-z_$][A-Za-z0-9_$]*\((?P<file>[A-Za-z_$][A-Za-z0-9_$]*\.(?:kt|java)):(?P<line>[1-9]\d*)\)\s*$"
)


def _read_counters(element, scope: str, validation_errors: list[str]):
    values = {}
    for name in COUNTERS:
        try:
            value = int(element.get(name, ""))
        except ValueError:
            validation_errors.append(f"{scope}_counter_invalid")
            return None
        if value < 0:
            validation_errors.append(f"{scope}_counter_invalid")
            return None
        values[name] = value
    return values


def _case_status(case, validation_errors: list[str]) -> str:
    if {child.tag for child in case} - CASE_CHILDREN:
        validation_errors.append("testcase_child_not_allowed")
    markers = [child.tag for child in case if child.tag in {"failure", "error", "skipped"}]
    if len(markers) > 1:
        validation_errors.append("testcase_result_not_unique")
    return markers[0] if markers else "passed"


def _failure_location(case) -> dict:
    marker = next((child for child in case if child.tag in {"failure", "error"}), None)
    if marker is None:
        return {"exception_type": None, "source_locations": []}

    exception_type = marker.get("type", "")
    if not SAFE_EXCEPTION_TYPE.fullmatch(exception_type):
        exception_type = None
    locations = []
    for line in (marker.text or "").splitlines():
        match = APP_STACK_FRAME.fullmatch(line)
        if match:
            location = f"{match.group('file')}:{match.group('line')}"
            if location not in locations:
                locations.append(location)
        if len(locations) == 3:
            break
    return {"exception_type": exception_type, "source_locations": locations}


def summarize_xml(results: Path) -> dict:
    xml_files = sorted(results.rglob("TEST-*.xml")) if results.exists() else []
    validation_errors = []
    cases = []
    suites = []
    root_counters = []
    parse_errors = 0
    if len(xml_files) != 1:
        validation_errors.append("xml_file_count")

    for path in xml_files:
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError):
            parse_errors += 1
            continue
        if root.tag != "testsuites":
            validation_errors.append("root_not_testsuites")
            continue

        root_values = _read_counters(root, "root", validation_errors)
        if root_values is not None:
            root_counters.append(root_values)
        children = list(root)
        if not children or any(child.tag != "testsuite" for child in children):
            validation_errors.append("root_suites_invalid")
        if len(children) != 1:
            validation_errors.append("root_suite_count_unexpected")

        for suite in children:
            if suite.tag != "testsuite":
                continue
            suite_values = _read_counters(suite, "suite", validation_errors)
            suite_cases = []
            if suite.get("name") != EXPECTED_CLASS:
                validation_errors.append("suite_name_unexpected")
            if any(child.tag not in SUITE_CHILDREN for child in suite):
                validation_errors.append("suite_child_not_allowed")
            for case in suite:
                if case.tag != "testcase":
                    continue
                status = _case_status(case, validation_errors)
                suite_cases.append(status)
                cases.append({
                    "matches_expected": case.get("classname") == EXPECTED_CLASS and case.get("name") == EXPECTED_METHOD,
                    "result": status,
                    "failure_location": _failure_location(case),
                })

            actual_suite_values = {
                "tests": len(suite_cases),
                "failures": suite_cases.count("failure"),
                "errors": suite_cases.count("error"),
                "skipped": suite_cases.count("skipped"),
            }
            if suite_values is not None:
                if suite_values != actual_suite_values:
                    validation_errors.append("suite_counters_mismatch")
                suites.append(suite_values)

    if len(root_counters) != len(xml_files):
        validation_errors.append("root_counters_missing")
    elif len(root_counters) == 1:
        aggregate = {key: sum(suite[key] for suite in suites) for key in COUNTERS}
        if root_counters[0] != aggregate:
            validation_errors.append("root_counters_mismatch")
    if parse_errors:
        validation_errors.append("xml_parse_error")

    matches = [case for case in cases if case["matches_expected"]]
    expected_result = matches[0]["result"] if len(matches) == 1 else "missing-or-duplicate"
    failure_location = (
        matches[0]["failure_location"]
        if len(matches) == 1 and expected_result in {"failure", "error"}
        else {"exception_type": None, "source_locations": []}
    )
    exact_execution = (
        not validation_errors
        and len(cases) == 1
        and len(matches) == 1
        and expected_result == "passed"
    )
    return {
        "diagnostic_commit": EXPECTED_SHA,
        "expected_test": f"{EXPECTED_CLASS}#{EXPECTED_METHOD}",
        "expected_test_result": expected_result,
        "testcases": len(cases),
        "expected_test_matches": len(matches),
        "unexpected_testcases": len(cases) - len(matches),
        "failures": sum(case["result"] == "failure" for case in cases),
        "errors": sum(case["result"] == "error" for case in cases),
        "skipped": sum(case["result"] == "skipped" for case in cases),
        "xml_files": len(xml_files),
        "xml_parse_errors": parse_errors,
        "xml_validation_errors": sorted(set(validation_errors)),
        "failure_diagnostic": failure_location,
        "passed": exact_execution,
    }


def summarize_room_logs(text: str, clear_status: int, logcat_status: int) -> dict:
    validation_errors = []
    raw_line_count = 0
    parsed_line_count = 0
    sanitized_lines = []
    failure_record = None
    cleanup_record = None
    stop_accepting = False
    for line in text.splitlines():
        if line == MAIN_BUFFER_HEADER:
            continue
        raw_line_count += 1
        match = THREADTIME.fullmatch(line)
        if match is None:
            validation_errors.append("log_line_format_invalid")
            stop_accepting = True
            continue
        parsed_line_count += 1
        if stop_accepting:
            continue
        message = match.group("message")
        if match.group("tag") == "RoomAttachFailure":
            failure = FAILURE_MESSAGE.fullmatch(message)
            if failure is None or failure.group("category") not in FAILURE_CATEGORIES:
                validation_errors.append("failure_log_format_invalid")
                stop_accepting = True
                continue
            if failure_record is not None or cleanup_record is not None:
                validation_errors.append("failure_log_duplicate")
                stop_accepting = True
                continue
            phase = failure.group("phase")
            stage_count = sum(line.startswith("RoomAttachExperiment:") for line in sanitized_lines)
            if phase in FAILURE_PHASE_STAGE_COUNTS:
                minimum, maximum = FAILURE_PHASE_STAGE_COUNTS[phase]
                if not minimum <= stage_count <= maximum:
                    validation_errors.append("failure_phase_sequence_unexpected")
                    stop_accepting = True
                    continue
                failure_record = {"phase": phase, "category": failure.group("category")}
            elif phase in CLEANUP_PHASE_STAGE_COUNTS:
                minimum, maximum = CLEANUP_PHASE_STAGE_COUNTS[phase]
                if not minimum <= stage_count <= maximum:
                    validation_errors.append("cleanup_phase_sequence_unexpected")
                    stop_accepting = True
                    continue
                cleanup_record = {"phase": phase, "category": failure.group("category")}
            else:
                validation_errors.append("failure_phase_unrecognized")
                stop_accepting = True
                continue
            sanitized_lines.append(
                f"RoomAttachFailure: API 35, phase={phase}, category={failure.group('category')}"
            )
            continue

        if failure_record is not None or cleanup_record is not None:
            validation_errors.append("state_after_failure_log")
            stop_accepting = True
            continue
        state = STATE_MESSAGE.fullmatch(message)
        if state is None:
            validation_errors.append("log_state_format_invalid")
            stop_accepting = True
            continue
        stage_count = sum(line.startswith("RoomAttachExperiment:") for line in sanitized_lines)
        if stage_count >= len(EXPECTED_STAGES):
            validation_errors.append("log_line_count_unexpected")
            stop_accepting = True
            continue
        stage = EXPECTED_STAGES[stage_count]
        if state.group("api") != "35" or state.group("stage") != stage:
            validation_errors.append("log_stage_or_api_unexpected")
            stop_accepting = True
            continue
        sanitized_lines.append(f"RoomAttachExperiment: {message}")

    stage_count = sum(line.startswith("RoomAttachExperiment:") for line in sanitized_lines)
    diagnostic_present = failure_record is not None or cleanup_record is not None
    complete = stage_count == len(EXPECTED_STAGES) and not diagnostic_present
    if stage_count != len(EXPECTED_STAGES) and not diagnostic_present:
        validation_errors.append("log_line_count_unexpected")
    if stage_count != len(EXPECTED_STAGES) and not diagnostic_present:
        validation_errors.append("log_stage_sequence_unexpected")
    if clear_status != 0:
        validation_errors.append("logcat_clear_failed")
        sanitized_lines = []
        failure_record = None
        cleanup_record = None
    if logcat_status != 0:
        validation_errors.append("logcat_read_failed")

    valid = not validation_errors
    return {
        "raw_line_count": raw_line_count,
        "line_count": parsed_line_count,
        "validated_phase_count": stage_count if clear_status == 0 else 0,
        "stages": list(EXPECTED_STAGES[:stage_count]) if clear_status == 0 else [],
        "failure_record": failure_record,
        "cleanup_record": cleanup_record,
        "validation_errors": sorted(set(validation_errors)),
        "evidence_valid": valid,
        "passed": valid and complete,
        "sanitized_lines": sanitized_lines,
    }


def main() -> int:
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    private_gradle_output = ARTIFACTS / ".room-attach-gradle-output.private"
    private_logcat_output = ARTIFACTS / ".room-attach-logcat-output.private"
    clear_status = 127
    try:
        clear_status = subprocess.run(
            ["adb", "logcat", "-c"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False
        ).returncode
    except OSError:
        pass

    test_started = clear_status == 0
    gradle_status = None
    if test_started:
        try:
            with private_gradle_output.open("wb") as output:
                gradle_status = subprocess.run(
                    [
                        "gradle",
                        "connectedDebugAndroidTest",
                        f"-Pandroid.testInstrumentationRunnerArguments.class={EXPECTED_CLASS}#{EXPECTED_METHOD}",
                        "-Pandroid.testInstrumentationRunnerArguments.immopilotDisposableEmulator=true",
                        "--stacktrace",
                        "--no-daemon",
                    ],
                    stdout=output,
                    stderr=subprocess.STDOUT,
                    check=False,
                ).returncode
        except OSError:
            gradle_status = 127

    try:
        with private_logcat_output.open("w", encoding="utf-8") as output:
            logcat_status = subprocess.run(
                [
                    "adb", "logcat", "-d", "-v", "threadtime",
                    "RoomAttachExperiment:I", "RoomAttachFailure:I", "*:S",
                ],
                stdout=output,
                stderr=subprocess.DEVNULL,
                check=False,
                text=True,
            ).returncode
        raw_logcat = private_logcat_output.read_text(encoding="utf-8", errors="replace")
    except OSError:
        logcat_status = 127
        raw_logcat = ""

    try:
        xml_report = summarize_xml(RESULTS)
        log_report = summarize_room_logs(raw_logcat, clear_status, logcat_status)
        sanitized_lines = log_report.pop("sanitized_lines")
        LOGCAT.write_text("\n".join(sanitized_lines) + ("\n" if sanitized_lines else ""), encoding="utf-8")
        report = {
            **xml_report,
            "test_started": test_started,
            "gradle_exit_code": gradle_status,
            "logcat_clear_exit_code": clear_status,
            "logcat_exit_code": logcat_status,
            "room_attach_logs": log_report,
        }
        report["passed"] = (
            report["passed"]
            and test_started
            and gradle_status == 0
            and log_report["passed"]
        )
        SUMMARY.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(report, separators=(",", ":")), flush=True)
        if report["passed"] is not True:
            print("The one-test Room ATTACH diagnostic or its bounded evidence failed validation.", file=sys.stderr)
            return gradle_status if isinstance(gradle_status, int) and gradle_status != 0 else 1
        return 0
    finally:
        private_gradle_output.unlink(missing_ok=True)
        private_logcat_output.unlink(missing_ok=True)


if __name__ == "__main__":
    sys.exit(main())
