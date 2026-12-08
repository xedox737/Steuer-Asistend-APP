#!/usr/bin/env python3
"""Run one pinned emulator diagnostic and emit only non-sensitive result metadata."""
import json
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

EXPECTED_SHA = "b579c37d6801e9dd32a342b93d7241dc48527a65"
EXPECTED_CLASS = "com.example.e2e.OfflineBackupRestoreEmulatorTest"
EXPECTED_METHOD = "encryptedArchiveRestoresStablePropertyWithoutSourceKeyState"
RESULTS = Path("app/build/outputs/androidTest-results/connected")
ARTIFACTS = Path("app/build/emulator-e2e")
SUMMARY = ARTIFACTS / "room-diagnostic-summary.json"
LOGCAT = ARTIFACTS / "room-diagnostic-logcat.txt"
COUNTERS = ("tests", "failures", "errors", "skipped")
SUITE_CHILDREN = {"properties", "testcase", "system-out", "system-err"}
CASE_CHILDREN = {"failure", "error", "skipped", "system-out", "system-err"}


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
    unknown = {child.tag for child in case} - CASE_CHILDREN
    if unknown:
        validation_errors.append("testcase_child_not_allowed")
    markers = [child.tag for child in case if child.tag in {"failure", "error", "skipped"}]
    if len(markers) > 1:
        validation_errors.append("testcase_result_not_unique")
    return markers[0] if markers else "passed"


def summarize(results: Path, gradle_status: int, logcat_status: int) -> dict:
    xml_files = sorted(results.rglob("TEST-*.xml")) if results.exists() else []
    validation_errors = []
    cases = []
    parse_errors = 0
    suites = []
    root_counters = []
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
        aggregate = {
            key: sum(suite[key] for suite in suites)
            for key in COUNTERS
        }
        if root_counters[0] != aggregate:
            validation_errors.append("root_counters_mismatch")

    if parse_errors:
        validation_errors.append("xml_parse_error")

    expected = f"{EXPECTED_CLASS}#{EXPECTED_METHOD}"
    matches = [case for case in cases if case["matches_expected"]]
    expected_result = matches[0]["result"] if len(matches) == 1 else "missing-or-duplicate"
    exact_execution = (
        not validation_errors
        and len(cases) == 1
        and len(matches) == 1
        and expected_result == "passed"
    )
    return {
        "diagnostic_commit": EXPECTED_SHA,
        "expected_test": expected,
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
        "gradle_exit_code": gradle_status,
        "logcat_exit_code": logcat_status,
        "passed": exact_execution and gradle_status == 0 and logcat_status == 0,
    }


def main() -> int:
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    private_gradle_output = ARTIFACTS / ".gradle-output-private.txt"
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
        with LOGCAT.open("w", encoding="utf-8") as output:
            logcat = subprocess.run(
                ["adb", "logcat", "-d", "-v", "threadtime", "RestoreRoomDiagnostic:I", "*:S"],
                stdout=output,
                stderr=subprocess.DEVNULL,
                check=False,
                text=True,
            )
        logcat_status = logcat.returncode
    except OSError:
        LOGCAT.write_text("", encoding="utf-8")
        logcat_status = 127

    report = summarize(RESULTS, gradle_status, logcat_status)
    SUMMARY.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    private_gradle_output.unlink(missing_ok=True)
    print(json.dumps(report, separators=(",", ":")), flush=True)

    if gradle_status != 0:
        print("The selected Gradle test failed; detailed output was withheld from upload.", file=sys.stderr)
        return gradle_status
    if report["passed"] is not True:
        print("Expected exactly one successful test XML case and a successful diagnostic log read.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
