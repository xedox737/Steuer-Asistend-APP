package com.example.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Rechnet außerhalb des Hauptthreads und gibt das Ergebnis im Hauptthread zurück. Seiten schreiben es danach in
 * Compose-Zustand; käme es von einem Hintergrund-Thread, kann eine gleichzeitige Neuzeichnung verloren gehen.
 */
internal suspend fun <T> calculateInBackground(block: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.Main.immediate) { withContext(Dispatchers.Default, block) }
