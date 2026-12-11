"""Synthetic four-artifact regression tests; never use the network."""
import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
from urllib.error import HTTPError

SCRIPT_DIR = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location('runtime_preparation', SCRIPT_DIR / 'prepare-robolectric-runtime.py')
runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runtime)
MANIFEST = SCRIPT_DIR.parents[0] / 'robolectric-runtime-artifacts.json'
EXPECTED_VERSIONS = {
    '16-robolectric-13921718-i7', '15-robolectric-13954326-i7',
    '7.0.0_r1-robolectric-r1-i7', '14-robolectric-10818077-i7',
}


class Response:
    def __init__(self, content):
        self.content = content
        self.offset = 0

    def __enter__(self):
        return self

    def __exit__(self, *_args):
        return False

    def read(self, size):
        chunk = self.content[self.offset:self.offset + size]
        self.offset += len(chunk)
        return chunk


class FourArtifactTest(unittest.TestCase):
    def setUp(self):
        manifest = runtime.load_manifest(MANIFEST)
        self.assertEqual(len(manifest), 4)
        self.assertEqual({version for version, _ in manifest}, EXPECTED_VERSIONS)
        self.payloads = {version: ('synthetic-' + version).encode() for version, _ in manifest}
        self.artifacts = [(version, hashlib.sha512(self.payloads[version]).hexdigest())
                          for version, _ in manifest]
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.cache = self.root / 'cache'

    def put_cache(self):
        self.cache.mkdir()
        for version, _ in self.artifacts:
            (self.cache / runtime.jar_name(version)).write_bytes(self.payloads[version])

    def test_complete_cache_hit_is_offline_and_verified(self):
        self.put_cache()
        calls = []

        def no_network(url, timeout):
            calls.append(url)
            raise AssertionError('network must not be used on cache hit')

        runtime.prepare(self.cache, self.artifacts, True, opener=no_network)
        self.assertEqual(calls, [])
        self.assertEqual(len(list(self.cache.iterdir())), 4)

    def test_each_missing_or_corrupted_cache_artifact_fails_before_network(self):
        for version, _ in self.artifacts:
            for failure in ('missing', 'corrupted'):
                with self.subTest(version=version, failure=failure), tempfile.TemporaryDirectory() as folder:
                    cache = Path(folder) / 'cache'
                    cache.mkdir()
                    for v, _ in self.artifacts:
                        (cache / runtime.jar_name(v)).write_bytes(self.payloads[v])
                    target = cache / runtime.jar_name(version)
                    if failure == 'missing':
                        target.unlink()
                    else:
                        target.write_bytes(b'corrupted')
                    calls = []
                    def no_network(url, timeout):
                        calls.append(url)
                        raise AssertionError('unexpected network')
                    with self.assertRaises(ValueError):
                        runtime.prepare(cache, self.artifacts, True, opener=no_network)
                    self.assertEqual(calls, [])

    def test_cache_miss_downloads_and_verifies_all_four(self):
        calls = []
        def opener(url, timeout):
            calls.append(url)
            for version, digest in self.artifacts:
                if url.endswith(runtime.jar_name(version) + '.sha512'):
                    return Response(digest.encode())
                if url.endswith(runtime.jar_name(version)):
                    return Response(self.payloads[version])
            self.fail('unexpected URL')
        runtime.prepare(self.cache, self.artifacts, False, opener=opener)
        self.assertEqual(len(calls), 8)
        self.assertEqual({p.name for p in self.cache.iterdir()},
                         {runtime.jar_name(v) for v, _ in self.artifacts})
        for version, digest in self.artifacts:
            self.assertEqual(runtime.sha512_file(self.cache / runtime.jar_name(version)), digest)

    def test_http_429_at_each_upstream_request_uses_one_verified_mirror_response(self):
        for failed_version, _ in self.artifacts:
            for fail_checksum in (True, False):
                with self.subTest(version=failed_version, checksum=fail_checksum), tempfile.TemporaryDirectory() as folder:
                    root = Path(folder)
                    cache = root / 'cache'
                    calls = []
                    def opener(url, timeout):
                        calls.append(url)
                        if url.startswith(runtime.MAVEN_CENTRAL_MIRROR + '/'):
                            for version, _ in self.artifacts:
                                if url.endswith(runtime.jar_name(version)):
                                    return Response(self.payloads[version])
                            self.fail('unexpected mirror URL')
                        for version, digest in self.artifacts:
                            checksum = url.endswith(runtime.jar_name(version) + '.sha512')
                            jar = url.endswith(runtime.jar_name(version))
                            if checksum or jar:
                                if version == failed_version and checksum == fail_checksum:
                                    error = HTTPError(url, 429, 'rate limited', None, None)
                                    error.close()
                                    raise error
                                return Response(digest.encode() if checksum else self.payloads[version])
                        self.fail('unexpected URL')
                    runtime.prepare(cache, self.artifacts, False, opener=opener)
                    failed_index = [v for v, _ in self.artifacts].index(failed_version)
                    self.assertEqual(len(calls), 8 if fail_checksum else 9)
                    self.assertEqual(
                        sum(url.startswith(runtime.MAVEN_CENTRAL_MIRROR + '/') for url in calls),
                        1,
                    )
                    self.assertEqual(len(list(cache.iterdir())), 4)
                    for version, digest in self.artifacts:
                        self.assertEqual(
                            runtime.sha512_file(cache / runtime.jar_name(version)), digest
                        )

    def test_missing_or_corrupt_download_never_publishes_partial_set(self):
        for failed_version, _ in self.artifacts:
            for failure in ('missing', 'corrupt'):
                with self.subTest(version=failed_version, failure=failure), tempfile.TemporaryDirectory() as folder:
                    root = Path(folder)
                    cache = root / 'cache'
                    calls = []
                    def opener(url, timeout):
                        calls.append(url)
                        for version, digest in self.artifacts:
                            checksum = url.endswith(runtime.jar_name(version) + '.sha512')
                            jar = url.endswith(runtime.jar_name(version))
                            if checksum:
                                return Response(digest.encode())
                            if jar:
                                if version == failed_version:
                                    if failure == 'missing':
                                        raise HTTPError(url, 404, 'missing', None, None)
                                    return Response(b'corrupted')
                                return Response(self.payloads[version])
                        self.fail('unexpected URL')
                    with self.assertRaises((ValueError, HTTPError)) as error:
                        runtime.prepare(cache, self.artifacts, False, opener=opener)
                    if failure == 'missing':
                        self.assertIsInstance(error.exception, HTTPError)
                        self.assertEqual(error.exception.code, 404)
                        error.exception.close()
                    else:
                        self.assertIsInstance(error.exception, ValueError)
                        self.assertIn('failed SHA-512', str(error.exception))
                    failed_index = [v for v, _ in self.artifacts].index(failed_version)
                    self.assertEqual(len(calls), failed_index * 2 + 2)
                    self.assertFalse(cache.exists())
                    self.assertEqual(list(root.iterdir()), [])


if __name__ == '__main__':
    unittest.main()
