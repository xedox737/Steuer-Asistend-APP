"""Focused tests for the narrowly scoped Robolectric mirror fallback."""

import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
from urllib.error import HTTPError, URLError


SCRIPT = Path(__file__).resolve().parents[1] / "prepare-robolectric-runtime.py"
SPEC = importlib.util.spec_from_file_location("prepare_robolectric_runtime", SCRIPT)
prepare_runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(prepare_runtime)

REPO_ROOT = Path(__file__).resolve().parents[3]
MANIFEST_PATH = REPO_ROOT / ".github/robolectric-runtime-artifacts.json"


class RobolectricMirrorFallbackTest(unittest.TestCase):
    def setUp(self):
        self.artifacts = prepare_runtime.load_manifest(MANIFEST_PATH)
        self.payloads = {
            version: f"verified synthetic jar for {version}".encode()
            for version, _digest in self.artifacts
        }
        self.synthetic_artifacts = [
            (version, hashlib.sha512(self.payloads[version]).hexdigest())
            for version, _digest in self.artifacts
        ]

    def bases(self, version):
        relative = (
            "org/robolectric/android-all-instrumented/"
            f"{version}/android-all-instrumented-{version}"
        )
        return (
            f"{prepare_runtime.MAVEN_CENTRAL}/{relative}",
            f"{prepare_runtime.MAVEN_CENTRAL_MIRROR}/{relative}",
        )

    def test_upstream_429_falls_back_once_for_each_of_four_pinned_artifacts(self):
        attempts = []

        def opener(url, timeout):
            attempts.append((url, timeout))
            if url.startswith(prepare_runtime.MAVEN_CENTRAL + "/"):
                error = HTTPError(url, 429, "Too Many Requests", hdrs=None, fp=None)
                error.close()
                raise error
            for version, _digest in self.synthetic_artifacts:
                central, mirror = self.bases(version)
                if url == f"{mirror}.jar":
                    return _Response(self.payloads[version])
            self.fail(f"unexpected mirror request: {url}")

        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            prepare_runtime.prepare(cache, self.synthetic_artifacts, False, opener)

            self.assertEqual(len(attempts), 2 * len(self.artifacts))
            for (version, digest), (central, mirror) in zip(
                self.synthetic_artifacts, [self.bases(v) for v, _ in self.artifacts]
            ):
                self.assertEqual(
                    attempts.count((f"{central}.jar.sha512", 60)), 1
                )
                self.assertEqual(attempts.count((f"{mirror}.jar", 60)), 1)
                self.assertEqual(
                    prepare_runtime.sha512_file(cache / prepare_runtime.jar_name(version)),
                    digest,
                )

    def test_upstream_network_error_falls_back_but_upstream_hash_mismatch_does_not(self):
        version, digest = self.synthetic_artifacts[0]
        central, mirror = self.bases(version)
        attempted = []

        def network_error(url, timeout):
            attempted.append(url)
            if url == f"{central}.jar.sha512":
                raise URLError("temporary connection failure")
            if url == f"{mirror}.jar":
                return _Response(self.payloads[version])
            self.fail(f"unexpected network request: {url}")

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "jar"
            prepare_runtime.download_verified_artifact(version, digest, target, network_error)
            self.assertEqual(attempted, [f"{central}.jar.sha512", f"{mirror}.jar"])
            self.assertEqual(prepare_runtime.sha512_file(target), digest)

        attempted.clear()

        def mismatched_upstream(url, timeout):
            attempted.append(url)
            if url == f"{central}.jar.sha512":
                return _Response(b"0" * 128)
            self.fail(f"hash mismatch must not request fallback: {url}")

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "jar"
            with self.assertRaisesRegex(ValueError, "differs from pinned manifest"):
                prepare_runtime.download_verified_artifact(
                    version, digest, target, mismatched_upstream
                )
            self.assertEqual(attempted, [f"{central}.jar.sha512"])
            self.assertFalse(target.exists())

    def test_upstream_stream_failure_discards_partial_file_before_fallback(self):
        version, digest = self.synthetic_artifacts[0]
        central, mirror = self.bases(version)
        attempts = []

        def drops_during_download(url, timeout):
            attempts.append(url)
            if url == f"{central}.jar.sha512":
                return _Response(digest.encode())
            if url == f"{central}.jar":
                return _PartialNetworkFailureResponse(self.payloads[version])
            if url == f"{mirror}.jar":
                return _Response(self.payloads[version])
            self.fail(f"unexpected network request: {url}")

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "jar"
            prepare_runtime.download_verified_artifact(version, digest, target, drops_during_download)
            self.assertEqual(
                attempts,
                [f"{central}.jar.sha512", f"{central}.jar", f"{mirror}.jar"],
            )
            self.assertEqual(prepare_runtime.sha512_file(target), digest)
            self.assertEqual(list(Path(folder).iterdir()), [target])

    def test_mirror_hash_mismatch_fails_closed_without_partial_cache(self):
        attempts = []

        def corrupt_mirror(url, timeout):
            attempts.append(url)
            if url.startswith(prepare_runtime.MAVEN_CENTRAL + "/"):
                error = HTTPError(url, 429, "Too Many Requests", hdrs=None, fp=None)
                error.close()
                raise error
            return _Response(b"not the pinned jar")

        with tempfile.TemporaryDirectory() as folder:
            cache = Path(folder) / "cache"
            with self.assertRaisesRegex(ValueError, "failed SHA-512"):
                prepare_runtime.prepare(cache, self.synthetic_artifacts, False, corrupt_mirror)
            self.assertFalse(cache.exists())
            self.assertEqual(len(attempts), 2)
            self.assertTrue(attempts[1].startswith(prepare_runtime.MAVEN_CENTRAL_MIRROR))
            self.assertEqual(list(Path(folder).iterdir()), [])

    def test_mirror_429_is_not_retried(self):
        version, _digest = self.synthetic_artifacts[0]
        central, mirror = self.bases(version)
        attempts = []

        def unavailable_sources(url, timeout):
            attempts.append(url)
            error = HTTPError(url, 429, "Too Many Requests", hdrs=None, fp=None)
            error.close()
            raise error

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "jar"
            with self.assertRaises(prepare_runtime.TransientDownloadError):
                prepare_runtime.download_verified_artifact(
                    version, self.synthetic_artifacts[0][1], target, unavailable_sources
                )
            self.assertEqual(attempts, [f"{central}.jar.sha512", f"{mirror}.jar"])
            self.assertFalse(target.exists())

    def test_non_429_http_error_does_not_use_mirror(self):
        version, digest = self.synthetic_artifacts[0]
        central, mirror = self.bases(version)
        attempts = []

        def service_unavailable(url, timeout):
            attempts.append(url)
            error = HTTPError(url, 503, "Service Unavailable", hdrs=None, fp=None)
            error.close()
            raise error

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "jar"
            with self.assertRaises(HTTPError) as raised:
                prepare_runtime.download_verified_artifact(
                    version, digest, target, service_unavailable
                )
            self.assertEqual(raised.exception.code, 503)
            self.assertEqual(attempts, [f"{central}.jar.sha512"])
            self.assertNotIn(f"{mirror}.jar", attempts)
            self.assertFalse(target.exists())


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


class _PartialNetworkFailureResponse(_Response):
    def read(self, size=-1):
        if self.offset:
            raise TimeoutError("connection dropped during artifact transfer")
        return super().read(size)


if __name__ == "__main__":
    unittest.main()
