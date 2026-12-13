package com.example.data

import android.content.Context
import android.net.Uri
import java.io.File

/** Device-independent reference to an original under the persistent private files directory. */
internal object LocalOriginalPath {
    private const val PREFIX = "appfile:"
    private val roots = setOf("managed_documents", "offline-originals", "property-images", "restored_receipts", "receipt_documents")
    @Volatile private var currentFilesDir: File? = null

    /** The process has one app-private files directory; initialize before reading Room paths. */
    fun initialize(context: Context) { currentFilesDir = context.filesDir.canonicalFile }

    fun resolveCurrent(reference: String): File {
        if (!isPortable(reference)) return legacyFile(reference)
        val root = requireNotNull(currentFilesDir) { "Der lokale Originalspeicher ist noch nicht initialisiert." }
        val relative = reference.removePrefix(PREFIX)
        validate(relative)
        val file = File(root, relative).canonicalFile
        require(file == File(root, relative) && file.path.startsWith(root.path + File.separator)) { "Ungültiger relativer Originalverweis." }
        return file
    }

    fun storeCurrent(file: File): String {
        val root = currentFilesDir ?: return file.absolutePath
        val source = file.canonicalFile
        return if (source.path.startsWith(root.path + File.separator)) {
            val relative = source.relativeTo(root).invariantSeparatorsPath
            if (allowed(relative)) PREFIX + relative else file.absolutePath
        } else file.absolutePath
    }

    fun store(context: Context, file: File): String {
        val root = context.filesDir.canonicalFile
        val source = file.canonicalFile
        require(source.path.startsWith(root.path + File.separator)) { "Original liegt außerhalb des dauerhaften App-Speichers." }
        val relative = source.relativeTo(root).invariantSeparatorsPath
        validate(relative)
        return PREFIX + relative
    }

    fun resolve(context: Context, reference: String): File {
        if (reference.startsWith(PREFIX)) {
            val relative = reference.removePrefix(PREFIX)
            validate(relative)
            val root = context.filesDir.canonicalFile
            val file = File(root, relative).canonicalFile
            require(file == File(root, relative) && file.path.startsWith(root.path + File.separator)) { "Ungültiger relativer Originalverweis." }
            return file
        }
        return legacyFile(reference)
    }

    private fun legacyFile(reference: String): File {
        if (reference.startsWith("/")) return File(reference)
        val uri = Uri.parse(reference)
        return when (uri.scheme) {
            null -> File(reference).also { require(it.isAbsolute) { "Ungültiger relativer Originalverweis." } }
            "file" -> {
                require(uri.authority.isNullOrEmpty() && uri.query == null && uri.fragment == null && !uri.path.isNullOrBlank()) {
                    "Ungültiger lokaler Originalverweis."
                }
                File(requireNotNull(uri.path))
            }
            else -> throw IllegalArgumentException("Der Originalverweis ist keine lokale Datei.")
        }
    }

    fun isPortable(reference: String): Boolean = reference.startsWith(PREFIX)

    private fun validate(relative: String) {
        require(relative.length in 3..512 && '\\' !in relative && '\u0000' !in relative) { "Ungültiger relativer Originalverweis." }
        val parts = relative.split('/')
        require(allowed(relative) && parts.all { it.isNotBlank() && it !in setOf(".", "..") }) {
            "Ungültiger relativer Originalverweis."
        }
    }

    private fun allowed(relative: String): Boolean {
        val parts = relative.split('/')
        return (parts.size >= 2 && parts.first() in roots) ||
            (parts.size == 1 && parts.single().startsWith("receipt_page_") && parts.single().length > "receipt_page_".length)
    }
}
