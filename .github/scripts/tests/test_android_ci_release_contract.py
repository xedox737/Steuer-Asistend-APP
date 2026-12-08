from pathlib import Path
import re
import unittest


WORKFLOW = Path(__file__).resolve().parents[2] / "workflows" / "android-ci.yml"


def job_block(workflow, job_name):
    lines = workflow.splitlines()
    start = lines.index(f"  {job_name}:")
    end = next(
        (index for index in range(start + 1, len(lines))
         if lines[index].startswith("  ") and not lines[index].startswith("    ")),
        len(lines),
    )
    return "\n".join(lines[start:end])


class AndroidCiReleaseContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.workflow = WORKFLOW.read_text(encoding="utf-8")
        cls.verify = job_block(cls.workflow, "verify")
        cls.release = job_block(cls.workflow, "release-build")

    def test_release_secrets_are_isolated_to_main_push_job(self):
        self.assertNotRegex(self.verify, r"\$\{\{\s*secrets\.")
        self.assertNotIn("PRODUCTION_DEBUG_KEYSTORE_BASE64", self.verify)
        self.assertIn("permissions:\n  contents: read", self.workflow)
        self.assertNotIn("contents: write", self.workflow)
        self.assertIn("github.event_name == 'push'", self.release)
        self.assertIn("github.ref == 'refs/heads/main'", self.release)
        self.assertIn("needs: [verify, android-emulator-e2e]", self.release)
        self.assertIn("permissions:\n      contents: read", self.release)
        self.assertIn("name: Prepare CI-only debug signing identity", self.verify)
        self.assertIn("keytool -genkeypair", self.verify)

    def test_pull_requests_keep_required_jobs_without_duplicate_agent_push_runs(self):
        self.assertIn("branches: [main]\n  pull_request:\n    branches: [main]", self.workflow)
        self.assertNotIn('"agent/**"', self.workflow)
        self.assertIn("  verify:\n", self.workflow)
        self.assertIn("  android-emulator-e2e:\n    needs: verify", self.workflow)
        self.assertIn(
            "group: android-ci-${{ github.event_name }}-${{ github.event.pull_request.head.ref || github.ref_name }}",
            self.workflow,
        )

    def test_signed_release_build_and_artifact_are_preserved(self):
        self.assertIn("gradle assembleRelease --stacktrace --no-daemon", self.release)
        self.assertIn("name: app-release", self.release)
        self.assertIn("app/build/outputs/apk/release/*.apk", self.release)
        self.assertRegex(self.release, r"if: success\(\) && env\.RELEASE_SIGNING_AVAILABLE == 'true'")

    def test_robolectric_cache_is_reverified_before_save_and_jvm_tests(self):
        steps = [
            "Run lint",
            "Verify Robolectric artifacts before cache save",
            "Save verified Robolectric runtime artifacts",
            "Compile unit test sources",
            "Verify Robolectric artifacts before JVM tests",
            "Run unit tests",
            "Run scoped backup JVM tests",
        ]
        positions = [self.verify.index(f"      - name: {step}") for step in steps]
        self.assertEqual(positions, sorted(positions))
        step_names = re.findall(r"^      - name: (.+)$", self.verify, re.MULTILINE)
        self.assertEqual(
            step_names[step_names.index("Verify Robolectric artifacts before cache save") + 1],
            "Save verified Robolectric runtime artifacts",
        )
        jvm_verify_index = step_names.index("Verify Robolectric artifacts before JVM tests")
        self.assertEqual(step_names[jvm_verify_index + 1:jvm_verify_index + 3], steps[5:7])

        verify_command_parts = (
            "python3 .github/scripts/prepare-robolectric-runtime.py",
            "--manifest .github/robolectric-runtime-artifacts.json",
            '--directory "$HOME/.cache/robolectric-runtime" --cache-hit',
        )
        for step in steps[1:2] + steps[4:5]:
            start = self.verify.index(f"      - name: {step}")
            end = self.verify.find("      - name:", start + 1)
            block = self.verify[start:end if end >= 0 else None]
            for command_part in verify_command_parts:
                self.assertIn(command_part, block)

        save_start = self.verify.index("      - name: Save verified Robolectric runtime artifacts")
        save_end = self.verify.find("      - name:", save_start + 1)
        save_block = self.verify[save_start:save_end if save_end >= 0 else None]
        self.assertNotIn("always()", save_block)
        self.assertNotIn("failure()", save_block)


if __name__ == "__main__":
    unittest.main()
