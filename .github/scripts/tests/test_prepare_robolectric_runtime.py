import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


MODULE = Path(__file__).resolve().parents[1] / "prepare-robolectric-runtime.py"
SPEC = importlib.util.spec_from_file_location("prepare_robolectric_runtime", MODULE)
prepare_robolectric_runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(prepare_robolectric_runtime)


class RobolectricRuntimePreparationTest(unittest.TestCase):
    def setUp(self):
        self.payload = b"verified synthetic Robolectric jar"
        self.digest = hashlib.sha512(self.payload).hexdigest()
        self.version = "test-version"
        self.artifacts = [(self.version, self.digest)]
        self.artifact_base = (
            f"{prepare_robolectric_runtime.MAVEN_CENTRAL}/"
            "org/robolectric/android-all-instrumented/"
            f"{self.version}/android-all-instrumented-{self.version}"
        )

    def opener(self, checksum=None, jar=None):
        responses = {
            f"{self.artifact_base}.jar.sha512": (checksum or self.digest).encode("ascii"),
            f"{self.artifact_base}.jar": jar if jar is not None else self.payload,
        }

        def open_url(url, timeout):
            self.assertEqual(timeout, 60)
            self.assertIn(url, responses)
            return _Response(responses[url])

        return open_url

    def test_downloads_complete_set_only_after_hash_validation(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            prepare_robolectric_runtime.prepare(
                cache, self.artifacts, False, self.opener()
            )
            self.assertEqual(
                {path.name for path in cache.iterdir()},
                {prepare_robolectric_runtime.jar_name(self.version)},
            )
            self.assertEqual(
                hashlib.sha512(next(cache.iterdir()).read_bytes()).hexdigest(),
                self.digest,
            )

    def test_bad_upstream_checksum_does_not_publish_partial_cache(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            with self.assertRaisesRegex(ValueError, "differs from pinned manifest"):
                prepare_robolectric_runtime.prepare(
                    cache, self.artifacts, False,
                    self.opener(checksum="0" * 128),
                )
            self.assertFalse(cache.exists())
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_malformed_upstream_checksum_fails_closed(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            with self.assertRaisesRegex(ValueError, "differs from pinned manifest"):
                prepare_robolectric_runtime.prepare(
                    cache, self.artifacts, False,
                    self.opener(checksum=f"{self.digest} untrusted"),
                )
            self.assertFalse(cache.exists())

    def test_bad_jar_hash_does_not_publish_partial_cache(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            with self.assertRaisesRegex(ValueError, "failed SHA-512"):
                prepare_robolectric_runtime.prepare(
                    cache, self.artifacts, False,
                    self.opener(jar=b"tampered jar"),
                )
            self.assertFalse(cache.exists())
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_failure_on_later_artifact_does_not_publish_earlier_verified_file(self):
        second_payload = b"second synthetic jar"
        second_digest = hashlib.sha512(second_payload).hexdigest()
        second_version = "second-version"
        artifacts = self.artifacts + [(second_version, second_digest)]
        second_base = (
            f"{prepare_robolectric_runtime.MAVEN_CENTRAL}/"
            "org/robolectric/android-all-instrumented/"
            f"{second_version}/android-all-instrumented-{second_version}"
        )

        def open_url(url, timeout):
            responses = {
                f"{self.artifact_base}.jar.sha512": self.digest.encode(),
                f"{self.artifact_base}.jar": self.payload,
                f"{second_base}.jar.sha512": second_digest.encode(),
                f"{second_base}.jar": b"tampered second jar",
            }
            return _Response(responses[url])

        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            with self.assertRaisesRegex(ValueError, "failed SHA-512"):
                prepare_robolectric_runtime.prepare(cache, artifacts, False, open_url)
            self.assertFalse(cache.exists())
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_cache_hit_requires_every_pinned_file_and_hash(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            cache.mkdir()
            (cache / prepare_robolectric_runtime.jar_name(self.version)).write_bytes(self.payload)
            with patch.object(prepare_robolectric_runtime, "urlopen", side_effect=AssertionError):
                prepare_robolectric_runtime.prepare(cache, self.artifacts, True)

    def test_partial_or_tampered_cache_fails_closed(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            cache.mkdir()
            with self.assertRaisesRegex(ValueError, "partial or contains unexpected"):
                prepare_robolectric_runtime.prepare(cache, self.artifacts, True)
            (cache / prepare_robolectric_runtime.jar_name(self.version)).write_bytes(b"bad")
            with self.assertRaisesRegex(ValueError, "SHA-512 mismatch"):
                prepare_robolectric_runtime.prepare(cache, self.artifacts, True)

    def test_manifest_rejects_non_robolectric_artifact(self):
        with tempfile.TemporaryDirectory() as folder:
            manifest = Path(folder) / "manifest.json"
            manifest.write_text(json.dumps({
                "format": 1,
                "artifacts": [{
                    "group": "untrusted.example",
                    "artifact": "android-all-instrumented",
                    "version": self.version,
                    "sha512": self.digest,
                }],
            }))
            with self.assertRaisesRegex(ValueError, "unapproved"):
                prepare_robolectric_runtime.load_manifest(manifest)

    def test_repository_url_is_fixed_to_canonical_maven_central(self):
        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            seen = []

            def open_url(url, timeout):
                seen.append(url)
                return _Response(self.digest.encode() if url.endswith("sha512") else self.payload)

            prepare_robolectric_runtime.prepare(cache, self.artifacts, False, open_url)
            self.assertEqual(len(seen), 2)
            self.assertTrue(all(url.startswith("https://repo.maven.apache.org/maven2/") for url in seen))


class _Response:
    def __init__(self, value):
        self.value = value
        self.offset = 0

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False

    def read(self, size=-1):
        if size < 0:
            size = len(self.value) - self.offset
        result = self.value[self.offset:self.offset + size]
        self.offset += len(result)
        return result


if __name__ == "__main__":
    unittest.main()
