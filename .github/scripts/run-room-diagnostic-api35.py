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


def summarize(results: Path, gradle_status: int, logcat_status: int) -> dict:
    xml_files = sorted(results.rglob("TEST-*.xml")) if results.exists() else []
    cases = []
    parse_errors = 0
    for path in xml_files:
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            parse_errors += 1
            continue
        for case in root.iter("testcase"):
            failed = case.find("failure") is not None
            errored = case.find("error") is not None
            skipped = case.find("skipped") is not None
            cases.append({
                "matches_expected": case.get("classname") == EXPECTED_CLASS and case.get("name") == EXPECTED_METHOD,
                "result": "failed" if failed else "error" if errored else "skipped" if skipped else "passed",
            })

    expected = f"{EXPECTED_CLASS}#{EXPECTED_METHOD}"
    matches = [case for case in cases if case["matches_expected"]]
    expected_result = matches[0]["result"] if len(matches) == 1 else "missing-or-duplicate"
    exact_execution = (
        len(xml_files) > 0
        and parse_errors == 0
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
        "failures": sum(case["result"] == "failed" for case in cases),
        "errors": sum(case["result"] == "error" for case in cases),
        "skipped": sum(case["result"] == "skipped" for case in cases),
        "xml_files": len(xml_files),
        "xml_parse_errors": parse_errors,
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
