package com.example.data

import android.content.Context
import android.graphics.BitmapFactory
import androidx.room.withTransaction
import java.io.File
import java.util.UUID

/** Caller holds the backup writer registration across file publication and Room commit. */
internal suspend fun importPropertyImage(context: Context, database: AppDatabase, property: PropertyMetadata, source: String) {
    val directory = File(context.filesDir, "property-images")
    check(directory.isDirectory || directory.mkdirs())
    val id = UUID.randomUUID()
    val staged = File(directory, "import-$id.tmp")
    val resolver = OfflineBackupResolver(context)
    try {
        val hash = resolver.copy(source, staged, "Objektbild", null, null, emptyList())
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(staged.path, options)
        require(options.outWidth > 0 && options.outHeight > 0)
        val detected = com.example.util.DatevOriginalAttachmentPolicy.detect(staged)
        val extension = detected?.takeIf { it.first.startsWith("image/") }?.second
            ?: requireNotNull(android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(options.outMimeType))
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1024) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        requireNotNull(BitmapFactory.decodeFile(staged.path, options)).recycle()
        check(resolver.observe(staged.absolutePath, "Objektbild").sha256 == hash)
        val target = File(directory, "$id.$extension")
        val reference = LocalOriginalPath.store(context, target)
        database.withTransaction {
            val dao = database.propertyDao()
            val current = requireNotNull(dao.getPropertyByPropertyId(property.propertyId))
            check(current.id == property.id && current.bildPfad == property.bildPfad)
            check(!target.exists() && staged.renameTo(target))
            dao.insertPropertyMetadata(current.copy(bildPfad = reference))
        }
    } finally {
        staged.delete()
    }
}
