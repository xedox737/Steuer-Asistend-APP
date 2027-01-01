package com.example.ui

import androidx.compose.runtime.Composable

/**
 * Eingang des Moduls „Dokumente“. Andere Bereiche öffnen Dokumente nur hierüber; die Seiten und Bausteine kennen sie nicht.
 * Die Regeln stehen in `app/dokumente` und kommen ohne Oberfläche und ohne KI aus.
 */
internal object DokumenteModul {
    /** [nurImmobilie]: nur die Dokumente der gerade gewählten Immobilie. */
    @Composable fun Seite(viewModel: ReceiptViewModel, nurImmobilie: Boolean = false, onBack: (() -> Unit)? = null) =
        DocumentManagementScreen(viewModel, nurImmobilie, onBack)

    @Composable fun Details(viewModel: ReceiptViewModel, documentId: String, onBack: () -> Unit) = DocumentDetailRoute(viewModel, documentId, onBack)
}
