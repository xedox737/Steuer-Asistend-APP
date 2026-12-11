#!/usr/bin/env python3
"""Prepare pinned Robolectric SDK jars with a bounded Central mirror fallback."""

import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
from urllib.error import HTTPError, URLError
from urllib.request import urlopen


MAVEN_CENTRAL = "https://repo.maven.apache.org/maven2"
# Google-hosted Central mirror. Its contents are accepted only after matching
# the repository's independent SHA-512 pins; it is not a durable source of truth.
MAVEN_CENTRAL_MIRROR = "https://maven-central.storage-download.googleapis.com/maven2"
MAX_ARTIFACT_BYTES = 1024 * 1024 * 1024
SHA512_RE = re.compile(r"^[0-9a-f]{128}$")


class TransientDownloadError(Exception):
    """Upstream HTTP 429 or transport failure eligible for one mirror attempt."""


def load_manifest(path):
    manifest = json.loads(Path(path).read_text(encoding="utf-8"))
    if manifest.get("format") != 1 or not isinstance(manifest.get("artifacts"), list):
        raise ValueError("Unsupported Robolectric artifact manifest")
    if not manifest["artifacts"]:
        raise ValueError("Robolectric artifact manifest is empty")

    artifacts = []
    seen = set()
    for item in manifest["artifacts"]:
        if (set(item) != {"group", "artifact", "version", "sha512"}
                or item.get("group") != "org.robolectric"
                or item.get("artifact") != "android-all-instrumented"):
            raise ValueError("Manifest contains an unapproved Robolectric artifact")
        version = item.get("version")
        digest = item.get("sha512")
        if not isinstance(version, str) or not re.fullmatch(r"[A-Za-z0-9._-]+", version):
            raise ValueError("Invalid artifact version in manifest")
        if not isinstance(digest, str) or not SHA512_RE.fullmatch(digest):
            raise ValueError(f"Invalid pinned SHA-512 for {version}")
        if version in seen:
            raise ValueError(f"Duplicate artifact version: {version}")
        seen.add(version)
        artifacts.append((version, digest))
    return artifacts


def jar_name(version):
    return f"android-all-instrumented-{version}.jar"


def verify_cache(directory, artifacts):
    if not directory.is_dir() or directory.is_symlink():
        raise ValueError("Robolectric cache directory is missing or unsafe")
    entries = list(directory.iterdir())
    expected_names = {jar_name(version) for version, _ in artifacts}
    if any(entry.is_symlink() or not entry.is_file() for entry in entries):
        raise ValueError("Robolectric cache contains non-file or symlink entries")
    if {entry.name for entry in entries} != expected_names:
        raise ValueError("Robolectric cache is partial or contains unexpected files")
    for version, expected in artifacts:
        actual = sha512_file(directory / jar_name(version))
        if actual != expected:
            raise ValueError(f"SHA-512 mismatch in Robolectric cache for {version}")


def sha512_file(path):
    digest = hashlib.sha512()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_url(url, opener):
    with open_response(url, opener) as response:
        return read_response(response, 4096)


def open_response(url, opener):
    try:
        return opener(url, timeout=60)
    except HTTPError as error:
        if error.code == 429:
            raise TransientDownloadError(f"HTTP 429 from {url}") from error
        raise
    except (
        URLError, TimeoutError, ConnectionError, OSError, http.client.HTTPException
    ) as error:
        raise TransientDownloadError(f"Network error from {url}: {error}") from error


def read_response(response, size):
    try:
        return response.read(size)
    except HTTPError as error:
        if error.code == 429:
            raise TransientDownloadError("HTTP 429 while reading response") from error
        raise
    except (
        URLError, TimeoutError, ConnectionError, OSError, http.client.HTTPException
    ) as error:
        raise TransientDownloadError(f"Network error while reading response: {error}") from error


def download_from_source(base_url, version, expected_digest, destination, opener,
                         verify_central_checksum):
    artifact = f"android-all-instrumented-{version}"
    relative = f"org/robolectric/android-all-instrumented/{version}/{artifact}"
    artifact_url = f"{base_url}/{relative}.jar"
    if verify_central_checksum:
        advertised = read_url(f"{artifact_url}.sha512", opener).decode("ascii").strip()
        checksum_fields = advertised.split()
        advertised_digest = checksum_fields[0] if len(checksum_fields) == 1 else ""
        if advertised_digest != expected_digest:
            raise ValueError(
                f"Maven Central SHA-512 differs from pinned manifest for {version}"
            )

    digest = hashlib.sha512()
    total = 0
    partial = destination.with_name(destination.name + ".partial")
    try:
        with open_response(artifact_url, opener) as response, partial.open("xb") as output:
            while True:
                chunk = read_response(response, 1024 * 1024)
                if not chunk:
                    break
                total += len(chunk)
                if total > MAX_ARTIFACT_BYTES:
                    raise ValueError(f"Robolectric artifact exceeds size limit for {version}")
                digest.update(chunk)
                output.write(chunk)
        if total == 0 or digest.hexdigest() != expected_digest:
            raise ValueError(f"Downloaded Robolectric artifact failed SHA-512 for {version}")
        os.replace(partial, destination)
    except Exception:
        partial.unlink(missing_ok=True)
        raise


def download_verified_artifact(version, expected_digest, destination, opener):
    try:
        download_from_source(
            MAVEN_CENTRAL, version, expected_digest, destination, opener,
            verify_central_checksum=True,
        )
        print(f"Verified {version} from Maven Central.", file=sys.stderr)
    except TransientDownloadError:
        # Exactly one mirror attempt. Any digest mismatch or non-transient
        # upstream error remains fail-closed and must never select the mirror.
        print(
            f"Maven Central transient failure for {version}; trying Google GCS mirror once.",
            file=sys.stderr,
        )
        download_from_source(
            MAVEN_CENTRAL_MIRROR, version, expected_digest, destination, opener,
            verify_central_checksum=False,
        )
        print(f"Verified {version} from Google GCS Maven Central mirror.", file=sys.stderr)


def prepare(directory, artifacts, cache_hit, opener=urlopen):
    directory = Path(directory)
    if cache_hit:
        verify_cache(directory, artifacts)
        return

    if directory.exists():
        if directory.is_symlink() or not directory.is_dir() or any(directory.iterdir()):
            raise ValueError("Cache miss found an existing non-empty Robolectric directory")
        directory.rmdir()

    directory.parent.mkdir(parents=True, exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix="robolectric-runtime-", dir=directory.parent))
    try:
        for version, expected in artifacts:
            download_verified_artifact(version, expected, staging / jar_name(version), opener)
        # Publish only a complete, verified set. No staged partial files reach the cache path.
        os.replace(staging, directory)
    except Exception:
        shutil.rmtree(staging, ignore_errors=True)
        raise

    verify_cache(directory, artifacts)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--directory", required=True)
    parser.add_argument("--cache-hit", action="store_true")
    args = parser.parse_args()
    artifacts = load_manifest(args.manifest)
    prepare(args.directory, artifacts, args.cache_hit)
    print(f"Verified all {len(artifacts)} pinned Robolectric runtime artifacts.")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        raise SystemExit(f"Robolectric artifact preparation failed closed: {error}")
