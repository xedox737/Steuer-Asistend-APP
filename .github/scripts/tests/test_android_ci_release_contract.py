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
        self.assertNotRegex(self.verify, r"secrets\.RELEASE_(?:KEYSTORE_BASE64|STORE_PASSWORD|KEY_PASSWORD|KEY_ALIAS)")
        self.assertIn("github.event_name == 'push'", self.release)
        self.assertIn("github.ref == 'refs/heads/main'", self.release)
        self.assertIn("needs: [verify, android-emulator-e2e]", self.release)
        self.assertIn("permissions:\n      contents: read", self.release)

    def test_signed_release_build_and_artifact_are_preserved(self):
        self.assertIn("gradle assembleRelease --stacktrace --no-daemon", self.release)
        self.assertIn("name: app-release", self.release)
        self.assertIn("app/build/outputs/apk/release/*.apk", self.release)
        self.assertRegex(self.release, r"if: success\(\) && env\.RELEASE_SIGNING_AVAILABLE == 'true'")


if __name__ == "__main__":
    unittest.main()
