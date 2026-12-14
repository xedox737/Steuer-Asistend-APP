package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/** Tracks only automatic archives created and verified by this installation. */
internal class OfflineBackupRetention(private val context: Context) {
    internal data class Entry(val tree: String, val uri: String, val archiveId: String, val date: LocalDate,
        val bytes: Long, val sha256: String)

    private val catalog = AtomicFile(File(File(context.noBackupFilesDir, "offline-backup-state").apply { mkdirs() }, "automatic-archive-ownership.json"))

    /** Called by the sole claimed schedule occurrence, after durable local verification. */
    suspend fun recordAndPrune(tree: Uri, published: OfflineBackupArchiveEngine.Published, date: LocalDate) {
        val existing = load().toMutableList()
        val entry = Entry(tree.toString(), published.uri.toString(), published.backupId, date, published.bytes, published.sha256)
        require(existing.none { it.uri == entry.uri || it.archiveId == entry.archiveId })
        existing += entry
        store(existing)
        val eligible = existing.filter { it.tree == entry.tree }
        val keep = retained(eligible) + entry
        for (old in eligible.filterNot(keep::contains)) {
            currentCoroutineContext().ensureActive()
            if (matchesOwnedFile(old, tree)) {
                if (!DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(old.uri))) continue
                existing.remove(old)
                store(existing)
            }
        }
    }

    private suspend fun matchesOwnedFile(entry: Entry, tree: Uri): Boolean {
        val uri = Uri.parse(entry.uri)
        if (uri.scheme != "content" || uri.authority != tree.authority || !DocumentsContract.isTreeUri(uri) ||
            DocumentsContract.getTreeDocumentId(uri) != DocumentsContract.getTreeDocumentId(tree)) return false
        val resolver = context.contentResolver
        // Some providers reuse document IDs. An ID alone does not establish ownership.
        val headerAndHash = try {
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                val header = OfflineBackupArchiveHeader.read(input)
                if (header.dataKey.archiveId != entry.archiveId) return false
                val digest = MessageDigest.getInstance("SHA-256")
                digest.update(header.authenticatedBytes)
                val buffer = ByteArray(64 * 1024)
                var size = header.authenticatedBytes.size.toLong()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > entry.bytes) return false
                    digest.update(buffer, 0, count)
                }
                size == entry.bytes && digest.digest().joinToString("") { "%02x".format(it) } == entry.sha256
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        return headerAndHash == true
    }

    private fun load(): List<Entry> {
        val raw = try { catalog.openRead().bufferedReader().use { it.readText() } }
        catch (_: FileNotFoundException) { return emptyList() }
        val json = JSONObject(raw)
        require(json.getInt("version") == 1)
        val archives = json.getJSONArray("archives")
        return (0 until archives.length()).map { index ->
            val item = archives.getJSONObject(index)
            Entry(item.getString("tree"), item.getString("uri"), UUID.fromString(item.getString("id")).toString(),
                LocalDate.parse(item.getString("date")), item.getLong("size"), item.getString("hash"))
        }
    }

    private fun store(entries: List<Entry>) {
        val items = JSONArray()
        for (entry in entries) {
            items.put(JSONObject().put("tree", entry.tree).put("uri", entry.uri).put("id", entry.archiveId)
                .put("date", entry.date.toString()).put("size", entry.bytes).put("hash", entry.sha256))
        }
        val output = catalog.startWrite()
        try {
            output.write(JSONObject().put("version", 1).put("archives", items).toString().toByteArray(Charsets.UTF_8))
            catalog.finishWrite(output)
        } catch (error: Exception) {
            catalog.failWrite(output)
            throw error
        }
    }

    companion object {
        internal fun retained(entries: List<Entry>): Set<Entry> {
            // Prefer the last published archive if several were produced on the same local date.
            val newest = entries.asReversed().sortedByDescending { it.date }
            val days = newest.distinctBy { it.date }.take(7)
            val weeks = newest.distinctBy { it.date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.take(4)
            val months = newest.distinctBy { YearMonth.from(it.date) }.take(3)
            return (days + weeks + months).toSet()
        }
    }
}
