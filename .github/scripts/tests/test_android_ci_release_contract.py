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

    def test_robolectric_cache_is_reverified_before_save_and_jvm_tests(self):
        shards = job_block(self.workflow, "unit-tests")
        prepare = "Prepare and verify pinned Robolectric runtime artifacts"
        compile_sources = "Compile unit test sources"
        reverify = "Verify Robolectric artifacts before JVM tests"
        verify_save = "Verify Robolectric artifacts before cache save"
        save = "Save verified Robolectric runtime artifacts"
        scoped = "Run scoped backup JVM tests"
        run_shard = "Run unit tests (shard ${{ matrix.shard }})"

        def step_names(block):
            return re.findall(r"^      - name: (.+)$", block, re.MULTILINE)

        def step_block(block, name):
            start = block.index(f"      - name: {name}\n")
            end = block.find("      - name:", start + 1)
            return block[start:end if end >= 0 else None]

        for block, run in ((shards, run_shard), (self.verify, scoped)):
            names = step_names(block)
            positions = [names.index(name) for name in (prepare, compile_sources, reverify, run)]
            self.assertEqual(positions, sorted(positions))
            self.assertEqual(names[positions[-2] + 1], run)
            self.assertIn("ROBOLECTRIC_DEPENDENCY_DIR", step_block(block, prepare))

        names = step_names(shards)
        self.assertGreater(names.index(verify_save), names.index(run_shard))
        self.assertEqual(names[names.index(verify_save) + 1], save)
        self.assertNotIn(save, step_names(self.verify))

        for block, step in ((shards, reverify), (shards, verify_save), (self.verify, reverify)):
            command = step_block(block, step)
            self.assertIn("python3 .github/scripts/prepare-robolectric-runtime.py", command)
            self.assertIn("--manifest .github/robolectric-runtime-artifacts.json", command)
            self.assertIn('--directory "$HOME/.cache/robolectric-runtime" --cache-hit', command)

        for step in (verify_save, save):
            block = step_block(shards, step)
            self.assertIn("matrix.shard == 1 && steps.robolectric-cache.outputs.cache-hit != 'true'", block)
            self.assertNotIn("always()", block)
            self.assertNotIn("failure()", block)


if __name__ == "__main__":
    unittest.main()
