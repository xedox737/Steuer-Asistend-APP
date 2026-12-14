package com.example.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalOriginalPathTest {
    @Test fun portableReferenceResolvesUnderCurrentAppFilesDirectory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = File(context.filesDir, "managed_documents/portable.pdf")
        assertEquals("appfile:managed_documents/portable.pdf", LocalOriginalPath.store(context, original))
        assertEquals(original.canonicalFile, LocalOriginalPath.resolve(context, "appfile:managed_documents/portable.pdf"))
        val otherFiles = File(context.cacheDir, "other-device-files")
        val otherDevice = object : ContextWrapper(context) { override fun getFilesDir(): File = otherFiles }
        assertEquals(File(otherFiles, "managed_documents/portable.pdf").canonicalFile,
            LocalOriginalPath.resolve(otherDevice, "appfile:managed_documents/portable.pdf"))
        assertEquals("appfile:receipt_page_1.jpg", LocalOriginalPath.store(context,
            File(context.filesDir, "receipt_page_1.jpg")))
    }

    @Test fun pathTraversalAndOutsideStorageAreRejected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertThrows(IllegalArgumentException::class.java) {
            LocalOriginalPath.resolve(context, "appfile:managed_documents/../backups/private")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalOriginalPath.store(context, File(context.cacheDir, "thumbnail.jpg"))
        }
    }
}
