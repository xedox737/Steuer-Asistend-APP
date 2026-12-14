package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Dialogs have their own window outside Espresso's activity root. Run on the UI thread. */
internal fun captureBackupDialog(name: String) {
    val view = ShadowDialog.getLatestDialog().window!!.decorView
    val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    try {
        view.draw(Canvas(image))
        val output = File("build/reports/backup-screens/$name.png")
        output.parentFile!!.mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally { image.recycle() }
}
