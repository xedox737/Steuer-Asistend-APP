package com.example.app.belege

import com.example.data.Receipt
import com.example.data.ReceiptOriginalChain
import java.io.File

/** Wo die Originaldatei eines Belegs liegt. */
enum class OriginalStatus { LOKAL, DRIVE, FEHLT }

/** Prüft, ob zu jedem Beleg eine Originaldatei erreichbar ist. Liest nur, ändert nichts. */
object OriginalPruefung {
    /**
     * @param nichtAbrufbar der letzte Abruf aus Drive ist gescheitert
     * @param unlesbar die Datei wurde gefunden, ihr Format wird aber nicht unterstützt
     */
    fun status(liegtLokal: Boolean, driveFileId: String?, nichtAbrufbar: Boolean = false, unlesbar: Boolean = false): OriginalStatus = when {
        unlesbar -> OriginalStatus.FEHLT
        liegtLokal -> OriginalStatus.LOKAL
        driveFileId.isNullOrBlank() || nichtAbrufbar -> OriginalStatus.FEHLT
        else -> OriginalStatus.DRIVE
    }

    /** Dateizugriff: nicht im Hauptthread aufrufen. */
    fun liegtLokal(receipt: Receipt): Boolean =
        runCatching { ReceiptOriginalChain.paths(receipt.imageUrl) }.getOrDefault(emptyList())
            .any { path -> File(path).let { it.isFile && it.length() > 0 } }
}
