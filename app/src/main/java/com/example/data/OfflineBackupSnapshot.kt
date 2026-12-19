package com.example.data

import com.example.api.AiProviderSettings
import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.JsonWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Owns the immutable private input to the later encrypted archive engine. */
internal class OfflineBackupSnapshot private constructor(
    private val directory: File,
    private val fixed: List<FixedFile>,
    val summary: Summary,
    val archiveInfo: OfflineBackupArchiveInfo,
    val originalCount: Int,
    val unreferencedOriginals: List<String>,
    val cleanupCandidates: List<UnusedImage>,
    private val boundary: OfflineBackupCoordinator.Capture
) : AutoCloseable {
    data class UnusedImage(val path: String, val sha256: String, val bytes: Long, val source: File)

    // Require a fresh strict snapshot after confirmation. A changed owner, changed bytes
    // or a concurrent writer invalidates the selection before any unlink.
    suspend fun removeConfirmedImage(context: Context, selected: UnusedImage) {
        if (selected !in cleanupCandidates) throw OfflineBackupValidationException("Bild geändert oder wieder zugeordnet. Bitte erneut prüfen.")
        OfflineBackupCoordinator.shared.beginCleanup(boundary).use {
            val file = cleanupCandidates.single { it == selected }.source
            if (file != file.canonicalFile) throw OfflineBackupValidationException("Ungültiger Bildpfad.")
            val proof = OfflineBackupResolver(context).observe(file.absolutePath, "Scan")
            currentCoroutineContext().ensureActive()
            if (proof.sha256 != selected.sha256 || proof.bytes != selected.bytes ||
                file != file.canonicalFile || !file.isFile || !file.delete())
                throw OfflineBackupValidationException("Bild konnte nicht sicher entfernt werden.")
        }
    }

    enum class Stage { METADATA_CAPTURED, ORIGINALS_FIXED, SNAPSHOT_FIXED }
    data class Progress(val stage: Stage, val completed: Int, val total: Int)
    data class Summary(val rowCounts: Map<String, Long>, val files: Int, val payloads: Int, val bytes: Long, val incomplete: Boolean = false)
    internal data class CredentialCapture(val generation: OfflineBackupKeyEnvelope.Generation,
        val consent: OfflineBackupCredentialSection.Consent, val trigger: OfflineBackupCredentialSection.Trigger)
    private data class FixedFile(val entry: String, val file: File, val sha256: String, val bytes: Long)
    private data class Version(val id: String, val portablePath: String?, val kind: OfflineBackupFileInventory.Kind, val payload: FixedFile)
    internal val metadataBytes: Long get() = fixed.filterNot { it.entry.startsWith("files/") }.sumOf { it.bytes }
    private var closed = false

    suspend fun writeArchive(output: OutputStream): Unit = withContext(Dispatchers.IO) {
        if (closed) invalid("Der vorbereitete Snapshot ist bereits geschlossen.")
        try {
            ZipOutputStream(output).use { zip ->
                fixed.forEach { source ->
                    currentCoroutineContext().ensureActive()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    zip.putNextEntry(ZipEntry(source.entry))
                    source.file.inputStream().use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            size += count
                            if (size > source.bytes) invalid("Ein fixierter Snapshot-Bestandteil wurde verändert.")
                            digest.update(buffer, 0, count)
                            zip.write(buffer, 0, count)
                        }
                    }
                    if (size != source.bytes || hex(digest.digest()) != source.sha256) invalid("Ein fixierter Snapshot-Bestandteil stimmt nicht mit seinem Nachweis überein.")
                    zip.closeEntry()
                }
            }
        } catch (_: IOException) {
            invalid("Der fixierte Snapshot konnte nicht vollständig archiviert werden. Bitte Speicher und Zugriff prüfen.")
        } catch (_: SecurityException) {
            invalid("Der Zugriff auf den fixierten Snapshot wurde verweigert.")
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            try {
                if (!directory.deleteRecursively()) invalid("Temporäre Snapshot-Dateien konnten nicht vollständig entfernt werden.")
            } catch (_: SecurityException) {
                invalid("Temporäre Snapshot-Dateien konnten wegen fehlender Zugriffsrechte nicht entfernt werden.")
            }
        }
    }

    companion object {
        private const val UUID_NAME = "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"
        private const val PAGE_NAME = "receipt_page_[0-9]+_[0-9]+"
        // Restore keeps the filename but assigns each version its own numbered directory.
        private val scanImage = Regex(
            "files/($PAGE_NAME|managed_documents/$UUID_NAME|" +
                "offline-originals/offline-restore-$UUID_NAME/file-(0|[1-9][0-9]{0,3})/($PAGE_NAME|$UUID_NAME))[.]jpg"
        )
        private const val MAX_METADATA = 64L * 1024 * 1024
        private const val MAX_PAYLOAD = 2L * 1024 * 1024 * 1024 - MAX_METADATA
        private const val MAX_FILES = 10_000

        suspend fun capture(
            context: Context,
            database: AppDatabase,
            maximumPayloadBytes: Long = MAX_PAYLOAD,
            maximumFiles: Int = MAX_FILES,
            credentials: CredentialCapture? = null, rescue: Boolean = false,
            progress: (Progress) -> Unit = {}
        ): OfflineBackupSnapshot = withContext(Dispatchers.IO) {
            try {
                require(maximumPayloadBytes in 1..MAX_PAYLOAD && maximumFiles in 1..MAX_FILES)
                database.openHelper.writableDatabase
                OfflineBackupCoordinator.shared.awaitInitialization()
                val capture = OfflineBackupCoordinator.shared.beginCapture()
                val parent = File(context.filesDir, "offline-backup-staging")
                if (!parent.isDirectory && !parent.mkdirs()) invalid("Privates Snapshot-Staging ist nicht verfügbar.")
                val directory = File(parent, "snapshot-${UUID.randomUUID()}")
                if (!directory.mkdir()) invalid("Ein eindeutiger Snapshot-Arbeitsplatz konnte nicht angelegt werden.")
                var complete = false
                try {
                    val credentialFile = credentials?.let { configuration ->
                        AiProviderSettings.exportBackupCredentials(context, configuration.generation,
                            configuration.consent, configuration.trigger)?.let { sealed ->
                            val file = File(directory, "credentials.bin")
                            FileOutputStream(file).use { output -> output.write(sealed); output.fd.sync() }
                            FixedFile("credentials.bin", file, hex(MessageDigest.getInstance("SHA-256").digest(sealed)), sealed.size.toLong())
                        }
                    }
                    val credentialBytes = credentialFile?.bytes ?: 0L
                    require(!rescue || credentials == null)
                    LocalOriginalPath.initialize(context)
                    val mode = if (rescue) OfflineBackupMetadataWriter.ReferenceMode.RESCUE else OfflineBackupMetadataWriter.ReferenceMode.STRICT_BACKUP
                    val metadata = OfflineBackupMetadataWriter(context, database, referenceMode = mode).write(File(directory, "metadata.json"))
                    val inventory = OfflineBackupFileInventory(context, maximumFiles)
                    val available = inventory.available()
                    val byCanonical = available.associateBy { it.source.canonicalPath }
                    val resolver = OfflineBackupResolver(context)
                    val ownAuthority = "${context.packageName}.provider"
                    val ownOriginalUris by lazy {
                        available.filter { it.kind == OfflineBackupFileInventory.Kind.ORIGINAL &&
                            (it.portablePath.startsWith("cache/") || it.portablePath.startsWith("files/managed_documents/"))
                        }.map { androidx.core.content.FileProvider.getUriForFile(context, ownAuthority, it.source) }.toSet()
                    }
                    // Room and preferences remain bound to this generation. Observe every unversioned
                    // external source before the common cut, then verify it again while staging.
                    val missing = linkedMapOf<String, String>()
                    val references = metadata.references.mapNotNull { reference ->
                        val file = localFile(context, reference.path)
                        if (rescue && file != null && !file.isAbsolute) {
                            missing[reference.key] = reference.owner
                            return@mapNotNull null
                        }
                        if (rescue && (reference.path.startsWith("offline-original:") ||
                                file != null && (!file.isAbsolute || !file.isFile) ||
                                reference.path.startsWith("content:")) &&
                            (listOf(reference.path) + reference.verifiedCandidates).none { candidate ->
                                try {
                                    val proof = resolver.observe(candidate, reference.owner)
                                    reference.expectedSha256 == null || proof.sha256 == reference.expectedSha256
                                } catch (_: OfflineBackupValidationException) { false }
                            }) {
                            missing[reference.key] = reference.owner
                            return@mapNotNull null
                        }
                        if (reference.expectedSha256 != null || inventory.isCoordinated(reference.path)) reference
                        else {
                            val local = localFile(context, reference.path)
                            if (local != null && !local.isAbsolute) invalid("${reference.owner}: Es ist nur ein relativer Dateiverweis gespeichert. Bitte den Beleg öffnen und das Original lokal laden.")
                            if (local != null && local.canonicalPath !in byCanonical && !inventory.isSharedStorage(local))
                                invalid("${reference.owner}: Der Verweis liegt außerhalb des Belegspeichers. Bitte das Original im Beleg erneut bereitstellen.")
                            val uri = Uri.parse(reference.path)
                            if (uri.scheme == "content" && uri.authority == ownAuthority &&
                                uri.buildUpon().clearQuery().fragment(null).build() !in ownOriginalUris)
                                invalid("${reference.owner}: Der interne Dateiverweis gehört zu keinem verfügbaren Original.")
                            val observed = resolver.observe(reference.path, reference.owner)
                            reference.copy(expectedSha256 = observed.sha256,
                                expectedSize = reference.expectedSize ?: observed.bytes, verifiedCandidates = emptyList())
                        }
                    }
                    if (rescue && missing.isEmpty() && metadata.omissions.isEmpty())
                        invalid("Keine fehlenden Originale erkannt. Bitte eine Vollsicherung erstellen.")
                    val archiveInfo = OfflineBackupArchiveInfo.create()
                    progress(Progress(Stage.METADATA_CAPTURED, 0, 0))
                    OfflineBackupResourceBudget.checkCapture(directory, metadata.copy(references = references), available, credentialBytes)
                    val payloads = linkedMapOf<String, FixedFile>()
                    val versions = linkedMapOf<String, Version>()
                    val aliases = linkedMapOf<String, String>()
                    var payloadBytes = 0L
                    var candidateNumber = 0
                    suspend fun pin(path: String, owner: String, hash: String?, size: Long?, candidates: List<String>): FixedFile {
                        currentCoroutineContext().ensureActive()
                        val staged = File(directory, "copy-${candidateNumber++}")
                        val sha = resolver.copy(path, staged, owner, hash, size, candidates)
                        val bytes = staged.length()
                        val existing = payloads[sha]
                        if (existing != null) {
                            if (existing.bytes != bytes) invalid("Widersprüchliche Inhaltsnachweise im Snapshot.")
                            if (!staged.delete()) invalid("Eine eigene doppelte Snapshot-Kopie konnte nicht entfernt werden.")
                            return existing
                        }
                        if (bytes > maximumPayloadBytes - payloadBytes) invalid("Die Snapshot-Originale überschreiten die Grenze von $maximumPayloadBytes Byte.")
                        payloadBytes += bytes
                        return FixedFile("files/${payloads.size}", staged, sha, bytes).also { payloads[sha] = it }
                    }
                    fun version(id: String, path: String?, kind: OfflineBackupFileInventory.Kind, payload: FixedFile) {
                        val old = versions[id]
                        if (old != null) {
                            if (old.payload.sha256 != payload.sha256) invalid("Eine Dateiversion besitzt widersprüchliche fixierte Inhalte.")
                        } else {
                            if (versions.size >= maximumFiles) invalid("Zu viele Dateiversionen im vollständigen Snapshot (maximal $maximumFiles).")
                            versions[id] = Version(id, path, kind, payload)
                        }
                    }
                    references.forEach { reference ->
                        val owned = localFile(context, reference.path)?.canonicalPath?.let(byCanonical::get)
                        val id = owned?.portablePath ?: "external/${reference.key}"
                        val payload = versions[id]?.payload ?: pin(reference.path, reference.owner, reference.expectedSha256,
                            reference.expectedSize, reference.verifiedCandidates)
                        if (reference.expectedSha256 != null && payload.sha256 != reference.expectedSha256) invalid("${reference.owner}: Der fixierte Inhalt passt nicht zur gespeicherten Prüfsumme.")
                        if (reference.expectedSize != null && payload.bytes != reference.expectedSize) invalid("${reference.owner}: Der fixierte Inhalt passt nicht zur gespeicherten Größe.")
                        version(id, owned?.portablePath, owned?.kind ?: OfflineBackupFileInventory.Kind.ORIGINAL, payload)
                        aliases[reference.key] = payload.entry
                    }
                    val protectedEntries = aliases.values.toSet()
                    val unreferenced = available.filter { it.kind == OfflineBackupFileInventory.Kind.ORIGINAL && it.portablePath !in versions }
                    available.forEach { entry ->
                        if (entry.portablePath !in versions) {
                            val payload = pin(entry.source.absolutePath, "Erhaltene Datei „${entry.portablePath}“", null, null, emptyList())
                            version(entry.portablePath, entry.portablePath, entry.kind, payload)
                        }
                    }
                    progress(Progress(Stage.ORIGINALS_FIXED, versions.size, versions.size))
                    if (inventory.available().map { it.portablePath to it.kind } != available.map { it.portablePath to it.kind }) {
                        invalid("Verfügbare Original- oder Exportdateien wurden während der Erfassung entfernt oder verändert.")
                    }
                    val metadataFile = FixedFile("metadata.json", metadata.file, metadata.sha256, metadata.bytes)
                    val manifest = File(directory, "manifest.json")
                    val manifestDigest = MessageDigest.getInstance("SHA-256")
                    var manifestBytes = 0L
                    FileOutputStream(manifest).use { output ->
                        val bounded = object : OutputStream() {
                            private val digest = DigestOutputStream(output, manifestDigest)
                            override fun write(value: Int) { write(byteArrayOf(value.toByte()), 0, 1) }
                            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                                if (length.toLong() > MAX_METADATA - metadata.bytes - credentialBytes - manifestBytes) invalid("Snapshot-Metadaten überschreiten die Grenze von 64 MiB.")
                                digest.write(bytes, offset, length); manifestBytes += length
                            }
                            override fun flush() = digest.flush()
                            override fun close() = flush()
                        }
                        JsonWriter(OutputStreamWriter(bounded, Charsets.UTF_8)).use { writer ->
                            writer.beginObject().name("format").value("ImmoPilotSnapshot").name("version").value(2L)
                            if (rescue) {
                                writer.name("incomplete").beginObject().name("missing").beginObject()
                                missing.forEach { (key, owner) -> writer.name(key).value(owner.take(2048)) }
                                writer.endObject().name("omissions").beginArray()
                                metadata.omissions.forEach { writer.value(it.take(2048)) }
                                writer.endArray().endObject()
                            }
                            writer.name("archive").beginObject().name("createdAt").value(archiveInfo.createdAt)
                                .name("appVersionCode").value(archiveInfo.appVersionCode).name("appVersionName").value(archiveInfo.appVersionName).endObject()
                            writer.name("metadata").beginObject().name("entry").value(metadataFile.entry)
                                .name("sha256").value(metadataFile.sha256).name("size").value(metadataFile.bytes).endObject()
                            writer.name("credentials")
                            if (credentialFile == null) writer.nullValue() else writer.beginObject()
                                .name("entry").value(credentialFile.entry).name("sha256").value(credentialFile.sha256)
                                .name("size").value(credentialFile.bytes).endObject()
                            writer.name("rowCounts").beginObject()
                            metadata.rowCounts.forEach { (name, count) -> writer.name(name).value(count) }
                            writer.endObject().name("aliases").beginObject()
                            aliases.forEach { (alias, entry) -> writer.name(alias).value(entry) }
                            writer.endObject().name("files").beginArray()
                            versions.values.forEach { file -> writer.beginObject().name("id").value(file.id)
                                .name("portablePath").value(file.portablePath).name("kind").value(file.kind.name)
                                .name("entry").value(file.payload.entry).endObject() }
                            writer.endArray().name("payloads").beginArray()
                            payloads.values.forEach { file -> writer.beginObject().name("entry").value(file.entry)
                                .name("sha256").value(file.sha256).name("size").value(file.bytes).endObject() }
                            writer.endArray().endObject()
                        }
                        output.fd.sync()
                    }
                    val manifestFile = FixedFile("manifest.json", manifest, hex(manifestDigest.digest()), manifestBytes)
                    OfflineBackupCoordinator.shared.completeCapture(capture)
                    val result = OfflineBackupSnapshot(directory, listOf(manifestFile, metadataFile) + listOfNotNull(credentialFile) + payloads.values,
                        Summary(metadata.rowCounts, versions.size, payloads.size, metadata.bytes + manifestBytes + credentialBytes + payloadBytes, rescue), archiveInfo,
                        versions.values.count { it.kind == OfflineBackupFileInventory.Kind.ORIGINAL }, unreferenced.map { it.portablePath },
                        if (rescue) emptyList() else unreferenced.mapNotNull { item ->
                            val path = item.portablePath
                            val payload = versions.getValue(path).payload
                            if (payload.entry in protectedEntries || !scanImage.matches(path)) null
                            else UnusedImage(path, payload.sha256, payload.bytes, item.source)
                        }, capture)
                    progress(Progress(Stage.SNAPSHOT_FIXED, versions.size, versions.size))
                    complete = true
                    result
                } catch (_: IOException) {
                    invalid("Der Snapshot konnte nicht vollständig fixiert werden. Bitte Speicher und Zugriff prüfen.")
                } catch (_: SecurityException) {
                    invalid("Der Zugriff auf Snapshot-Quellen oder Staging wurde verweigert.")
                } finally {
                    if (!complete) directory.deleteRecursively()
                }
            } catch (_: SQLiteException) {
                invalid("Die Datenbank konnte vor der Snapshot-Erfassung nicht vollständig geöffnet werden.")
            } catch (_: IOException) {
                invalid("Snapshot-Quellen oder privates Staging konnten nicht vollständig geöffnet werden.")
            } catch (_: SecurityException) {
                invalid("Der Zugriff auf Snapshot-Quellen oder privates Staging wurde verweigert.")
            }
        }

        private fun localFile(context: Context, path: String): File? {
            if (LocalOriginalPath.isPortable(path)) return LocalOriginalPath.resolve(context, path)
            val uri = Uri.parse(path)
            return when (uri.scheme) {
                null -> File(path)
                "file" -> if (uri.authority.isNullOrEmpty() && uri.query == null && uri.fragment == null) uri.path?.let(::File) else null
                else -> null
            }
        }
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        private fun invalid(message: String): Nothing = throw OfflineBackupValidationException(message)
    }
}
