# Robolectric runtime artifact preparation

Each JVM shard and the scoped backup JVM path prepare the four pinned
`android-all-instrumented` SDK JARs before unit-test compilation. A valid cache hit is checked for the exact four-file set
and each SHA-512; the test tasks then use `robolectric.dependency.dir`, so these
SDK JARs are available without Robolectric making per-SDK network requests.
This does not make the entire Gradle build offline: Gradle plugins and other
dependencies still use their configured repositories.

On a cache miss, the preparer first uses the canonical Maven Central endpoint
`repo.maven.apache.org`. It may make one request for the same JAR from Google's
existing GCS Maven Central mirror only when the primary endpoint returns HTTP
429 or a transport/network error. Other HTTP errors, malformed or mismatched
Central checksum sidecars, and any JAR SHA-512 mismatch fail closed without
switching sources. The mirror response is checked against the repository's
independent manifest pin. A successful response is staged; only a complete,
verified four-artifact directory is published to the existing Actions cache.
Only the first full-suite shard saves a cache miss, after its tests and a
fresh verification of all four files.
There are no automatic retries.

## Mirror evidence and limits

On 2026-12-07, all four complete JARs were streamed from
`https://maven-central.storage-download.googleapis.com/maven2/` and their
SHA-512 digests matched `.github/robolectric-runtime-artifacts.json`:

| Android API | Bytes |
| --- | ---: |
| 16 (`16-robolectric-13921718-i7`) | 213,431,622 |
| 15 (`15-robolectric-13954326-i7`) | 200,643,142 |
| 7 (`7.0.0_r1-robolectric-r1-i7`) | 88,212,080 |
| 14 (`14-robolectric-10818077-i7`) | 151,142,227 |
| **Total** | **653,429,071** |

This confirms the mirror served the pinned bytes at that time; it does not give
the mirror a durability or availability guarantee. It is a fallback source,
not the source of truth. If both endpoints fail, preparation fails before any
test class runs. The [mirror information page](https://maven-central.storage.googleapis.com/index.html)
describes scheduled synchronization and states that the service is not an
officially supported Google product. Sonatype lists only
[`repo1.maven.org` and `repo.maven.apache.org` as supported Maven Central TLS
endpoints](https://central.sonatype.org/faq/ssl/).

## Release asset status

No Robolectric JARs are published as GitHub Release assets. A future release
asset could be fetched by fork PR workflows while this repository is public,
but it would be publicly downloadable and mixed into the application's release
surface. The Maven POMs declare Apache 2.0 and identify Android's manifest
repository as the source; these JARs do not contain `LICENSE` or `NOTICE`
entries. [AOSP's licensing guidance](https://source.android.com/docs/setup/contribute/licenses)
states that most, but not all, Android software uses Apache 2.0.
The exact per-file license/attribution inventory and the trust policy for a
permanent copy in this application's public releases have not been established.
Do not treat a release asset as an approved durable store until those questions
are resolved.
