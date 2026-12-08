"""Keep the verified CI cache wired to Robolectric's offline resolver."""

from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[3]


class RobolectricOfflineContractTest(unittest.TestCase):
    def test_dependency_directory_enables_offline_runtime_resolution(self):
        build_file = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn(
            'providers.environmentVariable("ROBOLECTRIC_DEPENDENCY_DIR").orNull?.let {',
            build_file,
        )
        self.assertIn('systemProperty("robolectric.dependency.dir", it)', build_file)
        self.assertIn('systemProperty("robolectric.offline", "true")', build_file)

    def test_workflow_verifies_full_cache_before_unit_tests(self):
        workflow = (ROOT / ".github/workflows/android-ci.yml").read_text(
            encoding="utf-8"
        )
        restore = "name: Restore pinned Robolectric runtime artifacts"
        prepare = "name: Prepare and verify pinned Robolectric runtime artifacts"
        lint = "name: Run lint"
        verify_before_save = "name: Verify Robolectric artifacts before cache save"
        save = "name: Save verified Robolectric runtime artifacts"
        compile_tests = "name: Compile unit test sources"
        verify_before_tests = "name: Verify Robolectric artifacts before JVM tests"
        run_tests = "name: Run unit tests"
        self.assertIn("--cache-hit", workflow)
        self.assertIn("actions/cache/restore@v4", workflow)
        self.assertIn("actions/cache/save@v4", workflow)
        self.assertIn("if: steps.robolectric-cache.outputs.cache-hit != 'true'", workflow)
        self.assertEqual(
            [
                workflow.index(step)
                for step in (
                    restore,
                    prepare,
                    lint,
                    verify_before_save,
                    save,
                    compile_tests,
                    verify_before_tests,
                    run_tests,
                )
            ],
            sorted(
                workflow.index(step)
                for step in (
                    restore,
                    prepare,
                    lint,
                    verify_before_save,
                    save,
                    compile_tests,
                    verify_before_tests,
                    run_tests,
                )
            ),
        )


if __name__ == "__main__":
    unittest.main()
