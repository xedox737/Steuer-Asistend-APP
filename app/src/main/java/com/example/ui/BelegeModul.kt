package com.example.ui

import androidx.compose.runtime.Composable

/** Das Belegmodul meldet hier seine Seiten an; Regeln und Aktionen stehen in `app/belege`. Andere Bereiche öffnen Belege nur hierüber. */
internal object BelegeModul {
    @Composable
    fun Seite(viewModel: ReceiptViewModel) = ReceiptsListScreen(viewModel)

    @Composable
    fun Details(viewModel: ReceiptViewModel, receiptId: Int, onBack: () -> Unit) = ReceiptDetailScreen(viewModel, receiptId, onBack)
}
