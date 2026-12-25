package com.example.ui

import android.content.Context
import com.example.app.mieteingang.Mietdaten
import com.example.app.mieteingang.Mietstatus
import com.example.app.mieteingang.Mietverhaeltnis
import com.example.app.mieteingang.Mietziel
import com.example.app.immobilien.IMMOBILIE_ARCHIVIERT
import com.example.data.AppDatabase
import com.example.data.BankTransaction
import com.example.data.PropertyMetadata
import java.time.YearMonth

/** Liefert den Aktionen für Mieteingänge dieselben Mietdaten und Monatswerte, die auch die Oberfläche zeigt. */
internal class Mietbestand(
    private val context: Context, private val database: AppDatabase,
    private val objekte: () -> List<PropertyMetadata>, private val einheiten: (PropertyMetadata) -> List<WohneinheitStatus>
) : Mietdaten {
    private fun objekt(id: String) = objekte().firstOrNull { it.propertyId == id }

    override suspend fun objektVorhanden(propertyId: String) = objekt(propertyId) != null

    override suspend fun ziel(propertyId: String, unitId: String, monat: YearMonth): Mietziel? {
        val unit = objekt(propertyId)?.let(einheiten)?.firstOrNull { PropertyUnitScopedData.stableUnitId(propertyId, it) == unitId } ?: return null
        val periods = TenantHistoryStore.load(context, propertyId, unitId, unit.name)
        return Mietziel(unit.name, RentTrackingLogic.month(context, propertyId, unit, emptyList(), monat).expected,
            // Ohne Mietverlauf gilt der eingetragene Mieter mit seiner aus der Einheit abgeleiteten Referenz.
            if (periods.isEmpty()) listOf(Mietverhaeltnis("tenant-${-unitId.hashCode().toLong()}", unit.mieter))
            else periods.map { Mietverhaeltnis("tenant-${it.id}", it.tenantName) })
    }

    override suspend fun status(monat: YearMonth, propertyId: String?): List<Mietstatus> {
        val assignments = database.bankRentAssignmentDao().getAll()
        val links = database.bankDao().getAllLinks()
        val transactions = database.bankDao().getAllTransactions()
        val receipts = database.receiptDao().getAllReceiptsList()
        return objekte().filter { if (propertyId == null) it.status != IMMOBILIE_ARCHIVIERT else it.propertyId == propertyId }.flatMap { property ->
            val units = einheiten(property)
            val scoped = ImmobilienManagerProjection.receipts(property, units, receipts)
            units.map { unit ->
                val month = RentTrackingLogic.month(context, property.propertyId, unit, scoped, monat, assignments, links, transactions, units)
                Mietstatus(property.propertyId, PropertyUnitScopedData.stableUnitId(property.propertyId, unit), property.name.ifBlank { property.adresse }, unit.name,
                    monat, month.expected, month.actual, month.tenantLabels)
            }
        }
    }

    override fun zahlungsart(buchung: BankTransaction): String = RentPaymentClassifier.classify(buchung)
}
