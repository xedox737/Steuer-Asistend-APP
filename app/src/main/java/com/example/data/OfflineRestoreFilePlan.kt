package com.example.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID

/** Read-only destination plan; it creates, changes and deletes no files. */
internal object OfflineRestoreFilePlan {
    data class Item(val version: OfflineBackupManifest.Version, val payload: OfflineBackupManifest.Reference, val destination: File, val reused: String? = null)
    data class Plan(val operationId: String, val items: List<Item>, val aliases: Map<String, File>, val ownedDirectories: Set<File>) {
        val installed = items.filter { it.reused == null }
        val reusedPaths = items.mapNotNull { item -> item.reused?.let { item.version.id to it } }.toMap()
    }

    /** Choose existing originals once under maintenance. Never coalesce two archive versions. */
    suspend fun planRestore(context: Context, operationId: String, manifest: OfflineBackupManifest.Checked): Plan {
        val initial = prepare(context, operationId, manifest)
        val originals = initial.items.filter { it.version.kind == OfflineBackupFileInventory.Kind.ORIGINAL }
        if (originals.isEmpty()) return initial
        val names = originals.mapTo(hashSetOf()) { it.destination.name to it.payload.size }
        val available = OfflineBackupFileInventory(context).available().filter {
            it.kind == OfflineBackupFileInventory.Kind.ORIGINAL && it.portablePath.startsWith("files/") &&
                it.portablePath.length <= 512 && (it.source.name to it.source.length()) in names
        }
        val resolver = OfflineBackupResolver(context)
        val matches = mutableMapOf<Pair<String, String>, MutableSet<String>>()
        for (candidate in available) {
            val proof = resolver.observe(candidate.source.absolutePath, "Vorhandenes Original")
            matches.getOrPut(candidate.source.name to proof.sha256) { linkedSetOf() }.add(candidate.portablePath)
        }
        val chosen = mutableMapOf<String, String>()
        // Prefer exact paths before looking for a prior restore on this device.
        for (exact in listOf(true, false)) for (item in originals) {
            if (item.version.id in chosen) continue
            val paths = matches[item.destination.name to item.payload.sha256] ?: continue
            val path = if (exact) item.version.portablePath?.takeIf { it in paths }
                else paths.firstOrNull { it.startsWith("files/offline-originals/offline-restore-") }
            if (path != null) {
                chosen[item.version.id] = path
                paths.remove(path)
            }
        }
        return prepare(context, operationId, manifest, reusedPaths = chosen)
    }

    fun prepare(context: Context, operationId: String, manifest: OfflineBackupManifest.Checked,
        requireUnused: Boolean = true, reusedPaths: Map<String, String> = emptyMap()): Plan {
        try {
            require(UUID.fromString(operationId).toString() == operationId)
            val payloads = manifest.payloads.associateBy { it.entry }
            require(payloads.size == manifest.payloads.size && manifest.versions.size <= 10_000)
            require(manifest.versions.map { it.id }.toSet().size == manifest.versions.size)
            val files = context.filesDir.canonicalFile; val cache = context.cacheDir.canonicalFile
            require(files.isDirectory && cache.isDirectory)
            val roots = mapOf(
                OfflineBackupFileInventory.Kind.ORIGINAL to File(files, "offline-originals/offline-restore-$operationId"),
                OfflineBackupFileInventory.Kind.SAVED_EXPORT to File(cache, "exports/offline-restore-$operationId")
            )
            require(reusedPaths.keys.all(manifest.versions.map { it.id }.toSet()::contains))
            val directories = manifest.versions.filterNot { it.id in reusedPaths }.map { roots.getValue(it.kind) }.toSet()
            directories.forEach { require(it.absoluteFile == it.canonicalFile && (if (requireUnused) !it.exists() else !it.exists() || it.isDirectory)) }
            val items = manifest.versions.mapIndexed { index, version ->
                val payload = requireNotNull(payloads[version.entry])
                require(payload.size >= 0 && payload.sha256.matches(Regex("[0-9a-f]{64}")))
                val path = version.portablePath
                if (path != null) require(version.id == path && OfflineBackupManifest.portableKind(path) == version.kind)
                else require(version.kind == OfflineBackupFileInventory.Kind.ORIGINAL && version.id.startsWith("external/"))
                val name = path?.substringAfterLast('/') ?: "original"
                reusedPaths[version.id]?.let { relative ->
                    require(version.kind == OfflineBackupFileInventory.Kind.ORIGINAL && relative.startsWith("files/"))
                    require(OfflineBackupManifest.portableKind(relative) == version.kind)
                    require(relative == path || relative.startsWith("files/offline-originals/offline-restore-"))
                    val existing = File(files, relative.removePrefix("files/"))
                    require(existing.name == name && existing == existing.canonicalFile)
                    require(!existing.path.startsWith(roots.getValue(version.kind).path + File.separator))
                    return@mapIndexed Item(version, payload, existing, relative)
                }
                val destination = File(roots.getValue(version.kind), "file-$index/$name").absoluteFile
                require(destination == destination.canonicalFile && (if (requireUnused) !destination.exists() else !destination.exists() || destination.isFile))
                Item(version, payload, destination)
            }
            require(items.map { it.destination }.toSet().size == items.size)
            val originalByEntry = items.filter { it.version.kind == OfflineBackupFileInventory.Kind.ORIGINAL }
                .groupBy { it.version.entry }
            val aliases = manifest.aliases.mapValues { (_, entry) -> requireNotNull(originalByEntry[entry]?.firstOrNull()).destination }
            // The rollback journal numbers only installed files. Missing aliases have no payload.
            val installed = if (manifest.missing.isEmpty()) aliases else
                aliases.values.mapIndexed { index, file -> "original-$index" to file }.toMap()
            return Plan(operationId, items, installed, directories)
        } catch (error: OfflineBackupValidationException) { throw error }
        catch (_: IOException) { invalid() }
        catch (_: IllegalArgumentException) { invalid() }
        catch (_: IllegalStateException) { invalid() }
        catch (_: NoSuchElementException) { invalid() }
        catch (_: SecurityException) { invalid() }
    }
    private fun invalid(): Nothing = throw OfflineBackupValidationException(
        "Die Wiederherstellungsdateien können nicht eindeutig und sicher zugeordnet werden. Der Bestand wurde nicht verändert."
    )
}
