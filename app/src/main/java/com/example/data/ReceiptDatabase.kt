package com.example.data

import com.example.util.DiagnosticLog

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

@JsonClass(generateAdapter = true)
data class ReceiptItem(
    @Json(name = "bezeichnung") val bezeichnung: String = "",
    @Json(name = "menge") val menge: Double = 1.0,
    @Json(name = "einzelpreis") val einzelpreis: Double = 0.0,
    @Json(name = "gesamtpreis") val gesamtpreis: Double = 0.0,
    @Json(name = "hauptkategorie") val hauptkategorie: String = "",
    @Json(name = "unterkategorie") val unterkategorie: String = "",
    @Json(name = "wohneinheit") val wohneinheit: String = "",
    @Json(name = "massnahme") val massnahme: String = "",
    @Json(name = "kontoNr") val kontoNr: String = "",
    @Json(name = "buSchluessel") val buSchluessel: String = "",
    @Json(name = "steuersatz") val steuersatz: Double = 0.0,
    @Json(name = "privatanteilProzent") val privatanteilProzent: Double = 0.0
)

object ReceiptItemConverter {
    private val moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    fun parseJson(json: String?): List<ReceiptItem> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, ReceiptItem::class.java)
            val adapter = moshi.adapter<List<ReceiptItem>>(type)
            adapter.fromJson(json) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    const val WRITE_ERROR = "Die Positionen konnten nicht gespeichert werden. Bitte Eingaben prüfen."

    fun validate(items: List<ReceiptItem>) {
        var sum = 0.0
        var netSum = 0.0
        var taxSum = 0.0
        items.forEach { item ->
            require(listOf(item.menge, item.einzelpreis, item.gesamtpreis, item.steuersatz,
                item.privatanteilProzent).all { it.isFinite() }) { WRITE_ERROR }
            require((item.menge * item.einzelpreis).isFinite()) { WRITE_ERROR }
            val net = item.gesamtpreis / (1.0 + item.steuersatz / 100.0)
            val tax = item.gesamtpreis - net
            require(net.isFinite() && tax.isFinite()) { WRITE_ERROR }
            sum += item.gesamtpreis
            netSum += net
            taxSum += tax
            require(sum.isFinite() && netSum.isFinite() && taxSum.isFinite()) { WRITE_ERROR }
        }
    }

    /** Empty is intentional; malformed and non-finite values are write errors. */
    fun validateJsonForWrite(json: String) {
        if (json.isBlank()) return
        val items = runCatching {
            val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, ReceiptItem::class.java)
            requireNotNull(moshi.adapter<List<ReceiptItem>>(type).fromJson(json))
        }.getOrElse { throw IllegalArgumentException(WRITE_ERROR, it) }
        validate(items)
    }

    fun serialize(items: List<ReceiptItem>?): Result<String> = runCatching {
        if (items.isNullOrEmpty()) "" else {
            validate(items)
            val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, ReceiptItem::class.java)
            moshi.adapter<List<ReceiptItem>>(type).toJson(items)
        }
    }

    fun toJson(items: List<ReceiptItem>?): String = serialize(items).getOrElse {
        throw IllegalArgumentException(WRITE_ERROR, it)
    }

}

@Entity(
    tableName = "receipts",
    indices = [
        Index(value = ["internalId"], name = "index_receipts_internalId"),
        Index(value = ["driveFileId"], name = "index_receipts_driveFileId"),
        Index(value = ["driveMetadataFileId"], name = "index_receipts_driveMetadataFileId"),
        Index(value = ["propertyId"], name = "index_receipts_propertyId"),
        Index(value = ["unitId"], name = "index_receipts_unitId")
    ]
)
data class Receipt(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val aussteller: String,
    val datum: String, // YYYY-MM-DD
    val uhrzeit: String, // HH:MM or empty
    val bruttobetrag: Double,
    val hauptkategorie: String,
    val unterkategorie: String,
    val kontoNr: String,
    val beschreibung: String,
    val isEigenleistungSanierung: Boolean = false,
    val imageUrl: String = "", // Optional simulation reference
    val wohneinheit: String = "", // Associated housing unit
    val mieter: String = "", // Mieter name
    val zahlungsart: String = "Unbekannt",
    val zahlungsartQuelle: String = "UNBEKANNT",
    val zahlungsartConfidence: Double = 0.0,
    val isArchivedToDrive: Boolean = false,
    val positionenJson: String = "", // Serialized JSON list of ReceiptItem
    val allocationsJson: String = "", // User-confirmed accounting allocations
    val bookingProposalsJson: String = "", // Confirmed DATEV account/counter-account proposals
    val freigabestatus: String = "OFFEN", // OFFEN or FREIGEGEBEN
    val exportStatus: String = "EXPORTBEREIT", // ENTWURF, KI_VORSCHLAG, ZU_PRUEFEN, GEPRUEFT, EXPORTBEREIT, EXPORTIERT, AUSGESCHLOSSEN
    val pruefstatus: String = "GEPRUEFT",      // UNGEPRUEFT, GEPRUEFT, KORRIGIERT
    val exportlaufId: String = "",
    
    // New Google Drive Persistence fields
    val internalId: String = "",
    val displayId: String? = null,
    val driveFileId: String? = null,
    val driveFolderId: String? = null,
    val driveMetadataFileId: String? = null,
    val storedFilename: String? = null,
    val originalMimeType: String? = null,
    val fileSizeBytes: Long? = null,
    val syncStatus: String = "PENDING", // PENDING, SYNCED, ERROR, REVIEW_REQUIRED
    val syncError: String? = null,
    val lastSyncedAt: String? = null,
    val driveRevision: Long? = null,
    val deletionStatus: String = "ACTIVE", // ACTIVE, DELETED, RESTORED, DELETE_PENDING
    val deletedAt: String? = null,
    val deletedBy: String? = null,
    val deletionId: String? = null,
    val deletionReason: String? = null,
    val propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID,
    val unitId: String = ""
) {
    fun getPositionenList(): List<ReceiptItem> = ReceiptItemConverter.parseJson(positionenJson)

    fun getEffectiveDisplayId(): String {
        val raw = displayId?.takeIf { it.isNotBlank() }
            ?: internalId.takeIf { it.isNotBlank() }
            ?: id.toString()
        return if (raw.startsWith("BLG-")) raw else "BLG-$raw"
    }
}

@Dao
interface ReceiptDao {
    @Query("SELECT * FROM receipts WHERE deletionStatus = 'ACTIVE' OR deletionStatus IS NULL OR deletionStatus = '' ORDER BY datum DESC, uhrzeit DESC")
    fun getAllReceipts(): Flow<List<Receipt>>

    @Query("SELECT * FROM receipts WHERE deletionStatus = 'ACTIVE' OR deletionStatus IS NULL OR deletionStatus = ''")
    suspend fun getAllReceiptsList(): List<Receipt>

    // Two rows distinguish a unique active match from an ambiguous legacy ID.
    @Query("""SELECT * FROM receipts WHERE internalId = :internalId
        AND (deletionStatus = 'ACTIVE' OR deletionStatus IS NULL OR deletionStatus = '')
        LIMIT 2""")
    suspend fun getActiveCandidates(internalId: String): List<Receipt>

    @Query("SELECT * FROM receipts WHERE deletionStatus IN ('DELETED', 'DELETE_PENDING') ORDER BY datum DESC, uhrzeit DESC")
    fun getDeletedReceipts(): Flow<List<Receipt>>

    @Query("SELECT * FROM receipts WHERE deletionStatus IN ('DELETED', 'DELETE_PENDING')")
    suspend fun getDeletedReceiptsList(): List<Receipt>

    @Query("SELECT * FROM receipts WHERE deletionStatus = 'DELETE_PENDING'")
    suspend fun getPendingDeletionReceipts(): List<Receipt>

    @Query("SELECT * FROM receipts")
    suspend fun getAllReceiptsIncludingDeletedList(): List<Receipt>

    @Query("SELECT * FROM receipts WHERE id = :id")
    suspend fun getReceiptById(id: Int): Receipt?

    @Query("SELECT * FROM receipts WHERE internalId = :internalId ORDER BY id")
    suspend fun getRowsByInternalId(internalId: String): List<Receipt>

    @Query("SELECT * FROM receipts WHERE internalId = :internalId ORDER BY id LIMIT 1")
    suspend fun getReceiptByInternalId(internalId: String): Receipt?

    @Query("SELECT * FROM receipts WHERE driveFileId = :mainDriveFileId ORDER BY id LIMIT 1")
    suspend fun getReceiptByMainDriveFileId(mainDriveFileId: String): Receipt?

    @Query("SELECT * FROM receipts WHERE driveMetadataFileId = :metadataFileId ORDER BY id")
    suspend fun getReceiptsByMetadataFileId(metadataFileId: String): List<Receipt>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReceipt(receipt: Receipt): Long

    /** Sync acknowledgements never replace a row or write financial/authored columns. */
    @Query("""UPDATE receipts SET
        internalId = CASE WHEN internalId = '' THEN :internalId ELSE internalId END,
        displayId = CASE WHEN displayId IS NULL OR displayId = '' THEN :displayId ELSE displayId END,
        driveFileId = COALESCE(NULLIF(:driveFileId, ''), driveFileId),
        driveFolderId = COALESCE(NULLIF(:driveFolderId, ''), driveFolderId),
        driveMetadataFileId = COALESCE(NULLIF(:metadataId, ''), driveMetadataFileId),
        storedFilename = COALESCE(NULLIF(:filename, ''), storedFilename),
        originalMimeType = COALESCE(NULLIF(:mime, ''), originalMimeType),
        fileSizeBytes = CASE WHEN :size > 0 THEN :size ELSE fileSizeBytes END,
        syncStatus = :status, syncError = :error,
        lastSyncedAt = COALESCE(:syncedAt, lastSyncedAt), driveRevision = COALESCE(:revision, driveRevision),
        isArchivedToDrive = CASE WHEN :archived THEN 1 ELSE isArchivedToDrive END
        WHERE id = :id AND (internalId = :internalId OR internalId = '')
        AND (:driveFileId IS NULL OR :driveFileId = '' OR driveFileId IS NULL OR driveFileId = '' OR driveFileId = :driveFileId)
        AND (:metadataId IS NULL OR :metadataId = '' OR driveMetadataFileId IS NULL OR driveMetadataFileId = '' OR driveMetadataFileId = :metadataId)
        AND (:revision IS NULL OR driveRevision IS NULL OR driveRevision <= :revision)""")
    suspend fun updateDriveSyncFields(id: Int, internalId: String, displayId: String?, driveFileId: String?,
        driveFolderId: String?, metadataId: String?, filename: String?, mime: String?, size: Long?,
        status: String, error: String?, syncedAt: String?, revision: Long?, archived: Boolean): Int

    @Query("DELETE FROM receipts WHERE id = :id")
    suspend fun deleteReceiptById(id: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(receipts: List<Receipt>)

    @Query("DELETE FROM receipts")
    suspend fun deleteAll()
}

@Entity(tableName = "loans", indices = [Index(value = ["propertyId"], name = "index_loans_propertyId")])
data class Loan(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val bezeichnung: String = "",
    val bank: String = "",
    val darlehensbetrag: Double = 0.0,
    val restschuld: Double = 0.0,
    val sollzinsProzent: Double = 0.0,
    val tilgungProzent: Double = 0.0,
    val monatlicheRate: Double = 0.0,
    val startDatum: String = "",
    val zinsbindungBis: String = "",
    val laufzeitBis: String = "",
    val vermietungsanteilProzent: Double = 100.0,
    val notiz: String = "",
    val aktiv: Boolean = true,
    val propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID,
    // Neue Felder nur am Ende ergänzen, siehe OfflineBackupCompatibility.
    val darlehensnummer: String = "",
    val abbuchungskonto: String = "",
    /** Tag im Monat, 0 = nicht hinterlegt. */
    val faelligkeitstag: Int = 0,
    val ersteRate: String = "",
    val sondertilgungProJahr: Double = 0.0,
    /** Geleistete Sondertilgung im Jahr [sondertilgungJahr]. */
    val sondertilgungGeleistet: Double = 0.0,
    val sondertilgungJahr: Int = 0,
    val sondertilgungGeplant: Double = 0.0,
    val sondertilgungGeplantAm: String = ""
)

@Dao
interface LoanDao {
    @Query("SELECT * FROM loans ORDER BY aktiv DESC, id ASC")
    fun getAllLoansFlow(): Flow<List<Loan>>

    @Query("SELECT * FROM loans ORDER BY aktiv DESC, id ASC")
    suspend fun getAllLoans(): List<Loan>

    @Query("SELECT * FROM loans WHERE id = :id")
    suspend fun getLoanById(id: Int): Loan?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLoan(loan: Loan): Long

    @Query("DELETE FROM loans WHERE id = :id")
    suspend fun deleteLoan(id: Int)
}

@Entity(tableName = "property_metadata")
data class PropertyMetadata(
    @PrimaryKey val id: Int = 1,
    val propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID,
    val name: String = "",
    val adresse: String = "",
    val wohnort: String = "",
    val baujahr: Int = 0,
    val wohnflaeche: Double = 0.0,
    val grundstuecksgroesse: Double = 0.0,
    val notariellesKaufdatum: String = "",
    val uebergangNutzenLasten: String = "",
    val wohneinheiten: String = "",
    val gesamtKaufpreis: Double = 0.0,
    val gebaeudewert: Double = 0.0,
    val grundUndBodenWert: Double = 0.0,
    val kaufpreisAufteilungQuelle: String = "MANUELL",
    val bildPfad: String = "",
    val objektart: String = "Mehrfamilienhaus",
    val status: String = "Aktiv",
    val notizen: String = "",
    val afaShorterYears: Int = 0,
    val afaShorterStartDate: String = "",
    val afaShorterReason: String = "",
    val afaShorterDocumentId: String = "",
    val afaShorterConfirmed: Boolean = false,
    // Neue Felder nur am Ende ergänzen, siehe OfflineBackupCompatibility.
    val geschosse: String = "",
    /** 0 = nicht hinterlegt. */
    val stellplaetze: Int = 0,
    val heizung: String = "",
    val energieausweisBis: String = "",
    val heizungswartungAm: String = "",
    val amtsgericht: String = "",
    val grundbuchblatt: String = "",
    val flurstueck: String = "",
    val aktenzeichenFinanzamt: String = "",
    val grundsteuerProJahr: Double = 0.0,
    val gebaeudeversicherung: String = "",
    val versicherungsnummer: String = "",
    val verwaltung: String = "",
    val hausmeister: String = "",
    val notfallHeizung: String = ""
)

@Dao
interface PropertyDao {
    @Query("SELECT * FROM property_metadata WHERE id = 1")
    fun getPropertyMetadataFlow(): Flow<PropertyMetadata?>

    @Query("SELECT * FROM property_metadata WHERE id = 1")
    suspend fun getPropertyMetadata(): PropertyMetadata?

    @Query("SELECT * FROM property_metadata ORDER BY id")
    fun getAllPropertiesFlow(): Flow<List<PropertyMetadata>>

    @Query("SELECT * FROM property_metadata ORDER BY id")
    suspend fun getAllProperties(): List<PropertyMetadata>

    @Query("SELECT * FROM property_metadata WHERE propertyId = :propertyId LIMIT 1")
    suspend fun getPropertyByPropertyId(propertyId: String): PropertyMetadata?

    @Query("SELECT COALESCE(MAX(id), 0) + 1 FROM property_metadata")
    suspend fun nextPropertyId(): Int

    @Query("DELETE FROM property_metadata WHERE propertyId = :propertyId")
    suspend fun deletePropertyByPropertyId(propertyId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPropertyMetadata(metadata: PropertyMetadata)

    @Transaction
    suspend fun upsertRestoredPropertyMetadata(metadata: PropertyMetadata) {
        val existing = getPropertyByPropertyId(metadata.propertyId)
        val restoredId = existing?.id ?: if (getAllProperties().any { it.id == metadata.id }) {
            nextPropertyId()
        } else metadata.id
        // Sicherungen von vor Version 35 kennen diese Angaben nicht; Eingetragenes bleibt dann erhalten.
        val merged = if (existing != null && !metadata.hasPropertyDetails()) metadata.withPropertyDetails(existing) else metadata
        insertPropertyMetadata(merged.copy(id = restoredId))
    }
}

@Dao
interface ReceiptEntityDao {
    @Query("SELECT * FROM receipt_entities ORDER BY datum DESC, id DESC")
    fun getAllEntities(): Flow<List<ReceiptEntity>>

    @Query("SELECT * FROM receipt_entities WHERE id = :id")
    suspend fun getEntityById(id: Int): ReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(receipt: ReceiptEntity): Long

    @Query("DELETE FROM receipt_entities WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM receipt_entities")
    suspend fun deleteAll()
}

@Dao
interface ExportAuditDao {
    @Query("SELECT * FROM export_audit_runs ORDER BY timestamp DESC")
    fun getAllRunsFlow(): Flow<List<ExportAuditRun>>

    @Query("SELECT * FROM export_audit_runs WHERE exportlaufId = :id")
    suspend fun getRunById(id: String): ExportAuditRun?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: ExportAuditRun)

    @Query("DELETE FROM export_audit_runs")
    suspend fun deleteAll()
}

enum class ReceiptDocumentRole {
    MAIN_RECEIPT,
    ATTACHMENT,
    DELIVERY_NOTE,
    PAYMENT_PROOF,
    EMAIL,
    E_INVOICE_XML,
    OTHER
}

@Entity(tableName = "receipt_documents")
data class ReceiptDocumentReference(
    @PrimaryKey val id: String,
    val receiptInternalId: String,
    val driveFileId: String,
    val driveFolderId: String?,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long?,
    val role: String,
    val createdAt: String
)

@Dao
interface ReceiptDocumentDao {
    @Query("SELECT * FROM receipt_documents WHERE receiptInternalId = :internalId")
    suspend fun getDocumentsForReceipt(internalId: String): List<ReceiptDocumentReference>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDocument(doc: ReceiptDocumentReference)

    @Query("DELETE FROM receipt_documents WHERE id = :id")
    suspend fun deleteDocumentById(id: String)

    @Query("""
        DELETE FROM receipt_documents
        WHERE receiptInternalId = :internalId AND role = 'MAIN_RECEIPT' AND id != :currentReferenceId
          AND driveFileId != ''
          AND NOT EXISTS (
              SELECT 1 FROM managed_documents
              WHERE managed_documents.receiptInternalId = receipt_documents.receiptInternalId
                AND (documentId = receipt_documents.id OR driveFileId = receipt_documents.driveFileId)
          )
    """)
    suspend fun deleteSupersededMainReferences(internalId: String, currentReferenceId: String)

    @Query("DELETE FROM receipt_documents")
    suspend fun deleteAll()
}

val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE receipts ADD COLUMN internalId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE receipts ADD COLUMN displayId TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN driveFileId TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN driveFolderId TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN driveMetadataFileId TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN storedFilename TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN originalMimeType TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN fileSizeBytes INTEGER")
        db.execSQL("ALTER TABLE receipts ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'PENDING'")
        db.execSQL("ALTER TABLE receipts ADD COLUMN syncError TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN lastSyncedAt TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN driveRevision INTEGER")

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `receipt_documents` (
                `id` TEXT NOT NULL, 
                `receiptInternalId` TEXT NOT NULL, 
                `driveFileId` TEXT NOT NULL, 
                `driveFolderId` TEXT, 
                `filename` TEXT NOT NULL, 
                `mimeType` TEXT NOT NULL, 
                `sizeBytes` INTEGER, 
                `role` TEXT NOT NULL, 
                `createdAt` TEXT NOT NULL, 
                PRIMARY KEY(`id`)
            )
        """.trimIndent())
    }
}

val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE receipts ADD COLUMN deletionStatus TEXT NOT NULL DEFAULT 'ACTIVE'")
        db.execSQL("ALTER TABLE receipts ADD COLUMN deletedAt TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN deletedBy TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN deletionId TEXT")
        db.execSQL("ALTER TABLE receipts ADD COLUMN deletionReason TEXT")
    }
}

val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // Intentionally non-unique: existing duplicate identities must not break app startup.
        // Restore writes are guarded by DAO-based upsert until explicit cleanup makes a UNIQUE
        // index safe for every installation.
        db.execSQL("CREATE INDEX IF NOT EXISTS index_receipts_internalId ON receipts(internalId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_receipts_driveFileId ON receipts(driveFileId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_receipts_driveMetadataFileId ON receipts(driveMetadataFileId)")
    }
}

val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // Preserve all existing receipts. Legacy rows start explicitly unapproved and must be
        // reviewed before DATEV export; no allocation or account is invented during migration.
        db.execSQL("ALTER TABLE receipts ADD COLUMN allocationsJson TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE receipts ADD COLUMN bookingProposalsJson TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE receipts ADD COLUMN freigabestatus TEXT NOT NULL DEFAULT 'OFFEN'")
    }
}

val MIGRATION_14_15 = object : androidx.room.migration.Migration(14, 15) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE receipts ADD COLUMN zahlungsart TEXT NOT NULL DEFAULT 'Unbekannt'")
        db.execSQL("ALTER TABLE receipts ADD COLUMN zahlungsartQuelle TEXT NOT NULL DEFAULT 'UNBEKANNT'")
        db.execSQL("ALTER TABLE receipts ADD COLUMN zahlungsartConfidence REAL NOT NULL DEFAULT 0.0")
    }
}

val MIGRATION_15_16 = object : androidx.room.migration.Migration(15, 16) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN grundUndBodenWert REAL NOT NULL DEFAULT 0.0")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN kaufpreisAufteilungQuelle TEXT NOT NULL DEFAULT 'ABGELEITET'")
        db.execSQL("UPDATE property_metadata SET grundUndBodenWert = CASE WHEN gesamtKaufpreis > gebaeudewert THEN gesamtKaufpreis - gebaeudewert ELSE 0 END")
    }
}

val MIGRATION_16_17 = object : androidx.room.migration.Migration(16, 17) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `loans` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `bezeichnung` TEXT NOT NULL,
                `bank` TEXT NOT NULL,
                `darlehensbetrag` REAL NOT NULL,
                `restschuld` REAL NOT NULL,
                `sollzinsProzent` REAL NOT NULL,
                `tilgungProzent` REAL NOT NULL,
                `monatlicheRate` REAL NOT NULL,
                `startDatum` TEXT NOT NULL,
                `zinsbindungBis` TEXT NOT NULL,
                `laufzeitBis` TEXT NOT NULL,
                `vermietungsanteilProzent` REAL NOT NULL,
                `notiz` TEXT NOT NULL,
                `aktiv` INTEGER NOT NULL
            )
        """.trimIndent())
    }
}


val MIGRATION_17_18 = object : androidx.room.migration.Migration(17, 18) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS logbook_trips (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                date TEXT NOT NULL, time TEXT NOT NULL, purpose TEXT NOT NULL,
                propertyReference TEXT NOT NULL, startAddress TEXT NOT NULL,
                destinationAddress TEXT NOT NULL, stopsJson TEXT NOT NULL,
                routeMode TEXT NOT NULL, sameReturnRoute INTEGER NOT NULL,
                taxDistanceKm REAL NOT NULL, kilometerSource TEXT NOT NULL,
                aiEstimatedKm REAL, routedKm REAL, gpsMeasuredKm REAL,
                odometerStartKm REAL, odometerEndKm REAL, standardRouteId INTEGER,
                plausibilityStatus TEXT NOT NULL, manuallyConfirmed INTEGER NOT NULL,
                sourceReceiptId INTEGER, expenseReceiptId INTEGER,
                note TEXT NOT NULL, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS standard_routes (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL, startAddress TEXT NOT NULL,
                destinationAddress TEXT NOT NULL, stopsJson TEXT NOT NULL,
                routeMode TEXT NOT NULL, sameReturnRoute INTEGER NOT NULL,
                distanceKm REAL NOT NULL, active INTEGER NOT NULL,
                createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL
            )
        """.trimIndent())
    }
}

val MIGRATION_18_19 = object : androidx.room.migration.Migration(18, 19) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN manualKm REAL")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN routeProvider TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN routeCalculatedAt TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN routeDurationSeconds INTEGER")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN correctionReason TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN correctionNote TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN routeSignature TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE standard_routes ADD COLUMN routeSignature TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE standard_routes ADD COLUMN sourceProvider TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_standard_routes_routeSignature ON standard_routes(routeSignature)")
    }
}

val MIGRATION_19_20 = object : androidx.room.migration.Migration(19, 20) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN propertyId TEXT NOT NULL DEFAULT 'property-1'")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS managed_documents (
                documentId TEXT NOT NULL PRIMARY KEY,
                propertyId TEXT NOT NULL,
                unitId TEXT,
                receiptInternalId TEXT,
                documentType TEXT NOT NULL,
                documentCategory TEXT NOT NULL,
                documentDate TEXT NOT NULL,
                title TEXT NOT NULL,
                originalFilename TEXT NOT NULL,
                storedFilename TEXT NOT NULL,
                mimeType TEXT NOT NULL,
                localUri TEXT NOT NULL,
                driveFileId TEXT,
                driveFolderId TEXT,
                sha256 TEXT NOT NULL,
                fileSizeBytes INTEGER NOT NULL,
                createdAt TEXT NOT NULL,
                updatedAt TEXT NOT NULL,
                ocrStatus TEXT NOT NULL,
                ocrText TEXT NOT NULL,
                aiAnalysisStatus TEXT NOT NULL,
                aiConfidence REAL NOT NULL,
                reviewStatus TEXT NOT NULL,
                source TEXT NOT NULL,
                extractedFieldsJson TEXT NOT NULL,
                loanId INTEGER,
                tenantReference TEXT,
                renovationReference TEXT,
                migrationStatus TEXT NOT NULL,
                legacyDriveFolderId TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_propertyId ON managed_documents(propertyId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_unitId ON managed_documents(unitId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_receiptInternalId ON managed_documents(receiptInternalId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_driveFileId ON managed_documents(driveFileId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_sha256 ON managed_documents(sha256)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_documentDate ON managed_documents(documentDate)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_managed_documents_documentType ON managed_documents(documentType)")
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS document_search_fts USING FTS4(documentId, searchableText)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS document_migration_journal (
                documentId TEXT NOT NULL PRIMARY KEY,
                receiptInternalId TEXT,
                driveFileId TEXT NOT NULL,
                originalFolderId TEXT NOT NULL,
                originalFilename TEXT NOT NULL,
                targetFolderId TEXT NOT NULL,
                targetFilename TEXT NOT NULL,
                beforeSha256 TEXT NOT NULL,
                state TEXT NOT NULL,
                lastError TEXT NOT NULL,
                updatedAt TEXT NOT NULL
            )
        """.trimIndent())
    }
}

val MIGRATION_20_21 = object : androidx.room.migration.Migration(20, 21) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // Existing rows remain assigned to the legacy property. No receipt or loan is
        // reclassified automatically; new rows can use a stable explicit propertyId.
        db.execSQL("ALTER TABLE receipts ADD COLUMN propertyId TEXT NOT NULL DEFAULT 'property-1'")
        db.execSQL("ALTER TABLE loans ADD COLUMN propertyId TEXT NOT NULL DEFAULT 'property-1'")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_receipts_propertyId ON receipts(propertyId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_loans_propertyId ON loans(propertyId)")
    }
}

val MIGRATION_21_22 = object : androidx.room.migration.Migration(21, 22) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `bank_accounts` (
                `accountId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `bankName` TEXT NOT NULL,
                `iban` TEXT NOT NULL, `currency` TEXT NOT NULL, `source` TEXT NOT NULL,
                `active` INTEGER NOT NULL, `createdAt` TEXT NOT NULL, `updatedAt` TEXT NOT NULL,
                PRIMARY KEY(`accountId`)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `bank_transactions` (
                `transactionId` TEXT NOT NULL, `accountId` TEXT NOT NULL, `bookingDate` TEXT NOT NULL,
                `valueDate` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL,
                `counterparty` TEXT NOT NULL, `counterpartyIban` TEXT NOT NULL, `purpose` TEXT NOT NULL,
                `bankReference` TEXT NOT NULL, `source` TEXT NOT NULL, `reconciliationStatus` TEXT NOT NULL,
                `noReceiptReason` TEXT NOT NULL, `importedAt` TEXT NOT NULL, PRIMARY KEY(`transactionId`)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transactions_accountId` ON `bank_transactions` (`accountId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transactions_bookingDate` ON `bank_transactions` (`bookingDate`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transactions_reconciliationStatus` ON `bank_transactions` (`reconciliationStatus`)")
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS `bank_receipt_links` (
                `linkId` TEXT NOT NULL, `transactionId` TEXT NOT NULL, `receiptId` INTEGER NOT NULL,
                `receiptInternalId` TEXT NOT NULL, `allocatedAmount` REAL NOT NULL, `status` TEXT NOT NULL,
                `createdAt` TEXT NOT NULL, PRIMARY KEY(`linkId`)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_receipt_links_transactionId` ON `bank_receipt_links` (`transactionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_receipt_links_receiptId` ON `bank_receipt_links` (`receiptId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_receipt_links_receiptInternalId` ON `bank_receipt_links` (`receiptInternalId`)")
    }
}

val MIGRATION_22_23 = object : androidx.room.migration.Migration(22, 23) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bank_accounts ADD COLUMN accountHolder TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN propertyId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN unitId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN importFileName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN importRunId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_receipt_links ADD COLUMN source TEXT NOT NULL DEFAULT 'NUTZER_BESTAETIGT'")
    }
}

val MIGRATION_23_24 = object : androidx.room.migration.Migration(23, 24) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN updatedAt TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_24_25 = object : androidx.room.migration.Migration(24, 25) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS bank_learning_rules (ruleId TEXT NOT NULL PRIMARY KEY, displayName TEXT NOT NULL, enabled INTEGER NOT NULL, state TEXT NOT NULL, ruleType TEXT NOT NULL, transactionDirection TEXT NOT NULL, counterpartyPattern TEXT NOT NULL, counterpartyIbanPattern TEXT NOT NULL, purposeTerms TEXT NOT NULL, amountMin REAL, amountMax REAL, currency TEXT NOT NULL, accountId TEXT NOT NULL, propertyId TEXT NOT NULL, unitId TEXT NOT NULL, receiptVendorTarget TEXT NOT NULL, receiptCategoryTarget TEXT NOT NULL, receiptSubcategoryTarget TEXT NOT NULL, paymentMethodTarget TEXT NOT NULL, evidenceCount INTEGER NOT NULL, successCount INTEGER NOT NULL, rejectionCount INTEGER NOT NULL, confidence INTEGER NOT NULL, source TEXT NOT NULL, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL, lastMatchedAt TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_learning_rules_enabled ON bank_learning_rules(enabled)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_learning_rules_accountId ON bank_learning_rules(accountId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_learning_rules_propertyId ON bank_learning_rules(propertyId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_learning_rules_unitId ON bank_learning_rules(unitId)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS bank_rule_evidence (evidenceId TEXT NOT NULL PRIMARY KEY, candidateKey TEXT NOT NULL, ruleId TEXT NOT NULL, transactionId TEXT NOT NULL, receiptId INTEGER NOT NULL, confirmed INTEGER NOT NULL, counterparty TEXT NOT NULL, direction TEXT NOT NULL, purposeTerms TEXT NOT NULL, accountId TEXT NOT NULL, propertyId TEXT NOT NULL, unitId TEXT NOT NULL, vendorTarget TEXT NOT NULL, categoryTarget TEXT NOT NULL, subcategoryTarget TEXT NOT NULL, paymentMethodTarget TEXT NOT NULL, createdAt TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rule_evidence_candidateKey ON bank_rule_evidence(candidateKey)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rule_evidence_transactionId ON bank_rule_evidence(transactionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rule_evidence_ruleId ON bank_rule_evidence(ruleId)")
    }
}

val MIGRATION_25_26 = object : androidx.room.migration.Migration(25, 26) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS bank_rent_assignments (assignmentId TEXT NOT NULL PRIMARY KEY, transactionId TEXT NOT NULL, propertyId TEXT NOT NULL, unitId TEXT NOT NULL, rentMonth TEXT NOT NULL, tenantReference TEXT NOT NULL, allocatedAmount REAL NOT NULL, paymentType TEXT NOT NULL, status TEXT NOT NULL, source TEXT NOT NULL, receiptId INTEGER, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rent_assignments_transactionId ON bank_rent_assignments(transactionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rent_assignments_rent_scope ON bank_rent_assignments(propertyId, unitId, rentMonth)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_rent_assignments_tenantReference ON bank_rent_assignments(tenantReference)")
    }
}


val MIGRATION_26_27 = object : androidx.room.migration.Migration(26, 27) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS bank_loan_assignments (assignmentId TEXT NOT NULL PRIMARY KEY, transactionId TEXT NOT NULL, loanId INTEGER NOT NULL, propertyId TEXT NOT NULL, allocatedAmount REAL NOT NULL, paymentType TEXT NOT NULL, period TEXT NOT NULL, status TEXT NOT NULL, source TEXT NOT NULL, splitStatus TEXT NOT NULL, proposedInterest REAL, proposedPrincipal REAL, interestBasis TEXT NOT NULL, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_bank_loan_assignments_transactionId ON bank_loan_assignments(transactionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_loan_assignments_loan_period ON bank_loan_assignments(loanId, period)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_loan_assignments_propertyId ON bank_loan_assignments(propertyId)")
        db.execSQL("CREATE TABLE IF NOT EXISTS bank_recurring_patterns (patternId TEXT NOT NULL PRIMARY KEY, enabled INTEGER NOT NULL, direction TEXT NOT NULL, normalizedCounterparty TEXT NOT NULL, purposeFingerprint TEXT NOT NULL, typicalAmount REAL NOT NULL, amountTolerance REAL NOT NULL, cadence TEXT NOT NULL, typicalDay INTEGER NOT NULL, accountId TEXT NOT NULL, propertyId TEXT NOT NULL, occurrenceCount INTEGER NOT NULL, confidence INTEGER NOT NULL, lastOccurrence TEXT NOT NULL, nextExpectedStart TEXT NOT NULL, nextExpectedEnd TEXT NOT NULL, reasonsText TEXT NOT NULL, createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_recurring_patterns_accountId ON bank_recurring_patterns(accountId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_recurring_patterns_propertyId ON bank_recurring_patterns(propertyId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_recurring_patterns_enabled ON bank_recurring_patterns(enabled)")
    }
}

val MIGRATION_27_28 = object : androidx.room.migration.Migration(27, 28) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bank_rent_assignments ADD COLUMN note TEXT NOT NULL DEFAULT ''")
    }
}


val MIGRATION_28_29 = object : androidx.room.migration.Migration(28, 29) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN classification TEXT NOT NULL DEFAULT 'NORMAL'")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN transferCounterAccountId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN linkedTransferTransactionId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN reviewState TEXT NOT NULL DEFAULT 'OPEN'")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_bank_transactions_classification ON bank_transactions(classification)")
    }
}

val MIGRATION_29_30 = object : androidx.room.migration.Migration(29, 30) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN category TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE bank_transactions ADD COLUMN subcategory TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_30_31 = object : androidx.room.migration.Migration(30, 31) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN bildPfad TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN objektart TEXT NOT NULL DEFAULT 'Mehrfamilienhaus'")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN status TEXT NOT NULL DEFAULT 'Aktiv'")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN notizen TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_31_32 = object : androidx.room.migration.Migration(31, 32) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN afaShorterYears INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN afaShorterStartDate TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN afaShorterReason TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN afaShorterDocumentId TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE property_metadata ADD COLUMN afaShorterConfirmed INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_32_33 = object : androidx.room.migration.Migration(32, 33) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN propertyId TEXT NOT NULL DEFAULT 'property-1'")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN bookingKey TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN cancelledAt TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE logbook_trips ADD COLUMN historyJson TEXT NOT NULL DEFAULT '[]'")
        db.execSQL("UPDATE logbook_trips SET propertyId = COALESCE((SELECT propertyId FROM receipts WHERE id = logbook_trips.sourceReceiptId), (SELECT propertyId FROM receipts WHERE id = logbook_trips.expenseReceiptId), 'property-1')")
    }
}

val MIGRATION_33_34 = object : androidx.room.migration.Migration(33, 34) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE receipts ADD COLUMN unitId TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_receipts_unitId ON receipts(unitId)")
    }
}

/** Ergänzt nur leere Spalten für Darlehen und Stammdaten; vorhandene Zeilen bleiben unverändert. */
val MIGRATION_34_35 = object : androidx.room.migration.Migration(34, 35) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        OfflineBackupCompatibility.addedColumns.filter { it.sinceVersion == 35 }.forEach { db.execSQL(it.migrationSql) }
    }
}

@Database(entities = [Receipt::class, PropertyMetadata::class, Loan::class, ReceiptEntity::class, Beleg::class, ExportAuditRun::class, ReceiptDocumentReference::class, LogbookTrip::class, StandardRoute::class, ManagedDocument::class, DocumentSearchFts::class, DocumentMigrationJournal::class, BankAccount::class, BankTransaction::class, BankReceiptLink::class, BankLearningRule::class, BankRuleEvidence::class, BankRentAssignment::class, BankLoanAssignment::class, BankRecurringPattern::class], version = 35, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun receiptDao(): ReceiptDao
    abstract fun propertyDao(): PropertyDao
    abstract fun loanDao(): LoanDao
    abstract fun receiptEntityDao(): ReceiptEntityDao
    abstract fun belegDao(): BelegDao
    abstract fun exportAuditDao(): ExportAuditDao
    abstract fun receiptDocumentDao(): ReceiptDocumentDao
    abstract fun logbookDao(): LogbookDao
    abstract fun managedDocumentDao(): ManagedDocumentDao
    abstract fun bankDao(): BankDao
    abstract fun bankLearningRuleDao(): BankLearningRuleDao
    abstract fun bankRentAssignmentDao(): BankRentAssignmentDao
    abstract fun bankLoanAssignmentDao(): BankLoanAssignmentDao
    abstract fun bankRecurringPatternDao(): BankRecurringPatternDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** Opens only the existing current-schema database, without startup repair callbacks or migrations. */
        internal fun openForRestoreRecovery(context: Context, token: OfflineBackupCoordinator.Maintenance): AppDatabase {
            OfflineBackupCoordinator.shared.requireMaintenance(token)
            return token.writing {
                val existing = context.getDatabasePath("receipt_database").canonicalFile
                require(existing.isFile) { "Die bestehende Datenbank für den Wiederanlauf fehlt." }
                Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, existing.path)
                    .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory())
                    .build()
            }
        }

        fun getDatabase(context: Context, scope: CoroutineScope): AppDatabase {
            LocalOriginalPath.initialize(context)
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "receipt_database"
                )
                .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory())
                // Never erase user receipts when a migration is missing. Unsupported legacy
                // schemas must fail visibly so they can be migrated explicitly.
                .addMigrations(MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35)
                .addCallback(AppDatabaseCallback(scope))
                .build()
                INSTANCE = instance
                instance
            }
        }

            internal class AppDatabaseCallback(
                private val scope: CoroutineScope,
                private val coordinator: OfflineBackupCoordinator = OfflineBackupCoordinator.shared
            ) : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    val initialization = coordinator.beginInitialization()
                    scope.launch(Dispatchers.IO) {
                        try {
                            db.query("SELECT id, displayId, datum FROM receipts WHERE internalId IS NULL OR internalId = ''").use { cursor ->
                                while (cursor.moveToNext()) {
                                    val id = cursor.getInt(0)
                                    val existingDisplayId = if (!cursor.isNull(1)) cursor.getString(1) else null
                                    val datum = if (!cursor.isNull(2)) cursor.getString(2) else "2026-01-01"
                                    val year = try { datum.split("-").firstOrNull()?.trim() ?: "2026" } catch (e: Exception) { "2026" }
                                    val newInternalId = java.util.UUID.randomUUID().toString()
                                    val newDisplayId = existingDisplayId ?: "BLG-$year-${String.format("%06d", id)}"
                                    db.execSQL(
                                        "UPDATE receipts SET internalId = ?, displayId = ? WHERE id = ?",
                                        arrayOf(newInternalId, newDisplayId, id)
                                    )
                                }
                            }
                        } catch (e: Exception) {
                            coordinator.initializationFailed()
                            DiagnosticLog.e("AppDatabase", "Error migrating internalIds on open")
                        }
                    }.invokeOnCompletion { error ->
                        initialization.finish(failed = error != null)
                    }
                }


            }
        }
    }

class ReceiptRepository(
    private val receiptDao: ReceiptDao,
    private val propertyDao: PropertyDao,
    private val receiptEntityDao: ReceiptEntityDao? = null,
    private val belegDao: BelegDao? = null,
    private val exportAuditDao: ExportAuditDao? = null,
    private val receiptDocumentDao: ReceiptDocumentDao? = null,
    private val managedDocumentDao: ManagedDocumentDao? = null
) {
    internal suspend fun requireUniqueReceiptIdentity(receipt: Receipt) {
        if (receipt.internalId.isBlank()) return
        val matches = receiptDao.getRowsByInternalId(receipt.internalId)
        if (matches.any { it.id != receipt.id })
            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.DUPLICATE_LOCAL_ID)
        if (matches.isEmpty() && receipt.id > 0 && receiptDao.getReceiptById(receipt.id)?.internalId != receipt.internalId)
            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_RECEIPT_CHANGED)
    }

    suspend fun updateDriveSyncFields(snapshot: Receipt): Receipt {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val changed = receiptDao.updateDriveSyncFields(snapshot.id, snapshot.internalId, snapshot.displayId,
                snapshot.driveFileId, snapshot.driveFolderId, snapshot.driveMetadataFileId, snapshot.storedFilename,
                snapshot.originalMimeType, snapshot.fileSizeBytes, snapshot.syncStatus, snapshot.syncError,
                snapshot.lastSyncedAt, snapshot.driveRevision, snapshot.isArchivedToDrive)
            if (changed != 1) throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_RECEIPT_CHANGED)
            val latest = receiptDao.getReceiptById(snapshot.id)
                ?: throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_RECEIPT_CHANGED)
            val dao = managedDocumentDao
            if (dao != null) {
                val existing = dao.getById(StableDocumentIdentity.receiptDocumentId(latest.internalId))
                    ?: dao.getByReceiptId(latest.internalId)
                if (existing == null) indexReceiptDocument(latest, latest)
                else dao.updateDriveStorageIfPresent(existing, existing.copy(
                    driveFileId = latest.driveFileId ?: existing.driveFileId,
                    driveFolderId = latest.driveFolderId ?: existing.driveFolderId,
                    storedFilename = latest.storedFilename ?: existing.storedFilename,
                    mimeType = latest.originalMimeType ?: existing.mimeType,
                    fileSizeBytes = latest.fileSizeBytes?.takeIf { it > 0 } ?: existing.fileSizeBytes), latest)
            }
            return latest
        }
    }

    suspend fun updateManagedDocumentDriveFields(expected: ManagedDocument, saved: ManagedDocument): ManagedDocument? =
        managedDocumentDao?.updateDriveStorageIfPresent(expected, saved,
            expected.receiptInternalId?.takeIf(String::isNotBlank)?.let { receiptDao.getReceiptByInternalId(it) })

    val allReceipts: Flow<List<Receipt>> = receiptDao.getAllReceipts()
    val deletedReceipts: Flow<List<Receipt>> = receiptDao.getDeletedReceipts()
    val propertyMetadata: Flow<PropertyMetadata?> = propertyDao.getPropertyMetadataFlow()
    val allProperties: Flow<List<PropertyMetadata>> = propertyDao.getAllPropertiesFlow()
    val allReceiptEntities: Flow<List<ReceiptEntity>> = receiptEntityDao?.getAllEntities() ?: kotlinx.coroutines.flow.flowOf(emptyList())
    val allBelege: Flow<List<Beleg>> = belegDao?.getAllBelege() ?: kotlinx.coroutines.flow.flowOf(emptyList())
    val allAuditRuns: Flow<List<ExportAuditRun>> = exportAuditDao?.getAllRunsFlow() ?: kotlinx.coroutines.flow.flowOf(emptyList())
    val allManagedDocuments: Flow<List<ManagedDocument>> = managedDocumentDao?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    suspend fun getAllManagedDocuments(): List<ManagedDocument> = managedDocumentDao?.getAll().orEmpty()
    suspend fun getManagedDocument(id: String): ManagedDocument? = managedDocumentDao?.getById(id)
    internal suspend fun adoptOriginalBaseline(expected: ManagedDocument, hash: String): Boolean =
        managedDocumentDao?.adoptOriginalBaseline(expected, hash) == true
    suspend fun updateManagedDocumentReview(expected: ManagedDocument, reviewed: ManagedDocument): ManagedDocument? =
        managedDocumentDao?.updateReviewIfPresent(expected, reviewed)
    suspend fun updateManagedDocumentLoan(expected: ManagedDocument, loanId: Int): ManagedDocument? =
        managedDocumentDao?.updateLoanIfPresent(expected, loanId)
    suspend fun updateManagedDocumentProcessing(
        expected: ManagedDocument,
        ocrStatus: String? = null,
        ocrText: String? = null,
        aiStatus: String? = null,
        confidence: Double? = null,
        fieldsJson: String? = null
    ): ManagedDocument? = managedDocumentDao?.updateProcessingIfPresent(expected, ocrStatus, ocrText, aiStatus, confidence, fieldsJson)
    suspend fun findManagedDocumentsByHash(hash: String): List<ManagedDocument> = managedDocumentDao?.getByHash(hash).orEmpty()
    suspend fun upsertManagedDocument(document: ManagedDocument, receipt: Receipt? = null) {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val dao = managedDocumentDao ?: return
            dao.upsert(document)
            dao.deleteSearchEntry(document.documentId)
            dao.insertSearchEntry(DocumentSearchFts(document.documentId, DocumentSearchTextBuilder.build(document, receipt)))
        }
    }
    suspend fun searchManagedDocuments(query: String, propertyId: String = "", unitId: String = "", year: String = "", documentType: String = "", category: String = ""): List<ManagedDocument> {
        val normalized = DocumentSearchTextBuilder.ftsQuery(query)
        return if (normalized.isBlank()) getAllManagedDocuments().filter {
            (propertyId.isBlank() || it.propertyId == propertyId) && (unitId.isBlank() || it.unitId == unitId) &&
                (year.isBlank() || it.documentDate.startsWith(year)) && (documentType.isBlank() || it.documentType == documentType) &&
                (category.isBlank() || it.documentCategory == category)
        } else managedDocumentDao?.search(normalized, propertyId, unitId, year, documentType, category).orEmpty()
    }
    suspend fun rebuildDocumentSearchIndex(receipts: List<Receipt>? = null) {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val dao = managedDocumentDao ?: return
            val currentReceipts = receipts ?: getAllReceiptsList()
            dao.clearSearchIndex()
            val receiptMap = currentReceipts.associateBy { it.internalId }
            dao.getAll().forEach { dao.insertSearchEntry(DocumentSearchFts(it.documentId, DocumentSearchTextBuilder.build(it, it.receiptInternalId?.let(receiptMap::get)))) }
        }
    }
    suspend fun getDocumentMigrationJournal(): List<DocumentMigrationJournal> = managedDocumentDao?.getMigrationJournal().orEmpty()
    suspend fun upsertDocumentMigrationJournal(entry: DocumentMigrationJournal) { managedDocumentDao?.upsertMigrationJournal(entry) }

    suspend fun getAllReceiptsList(): List<Receipt> {
        return receiptDao.getAllReceiptsList()
    }

    suspend fun getDeletedReceiptsList(): List<Receipt> {
        return receiptDao.getDeletedReceiptsList()
    }

    suspend fun getPendingDeletionReceipts(): List<Receipt> {
        return receiptDao.getPendingDeletionReceipts()
    }

    suspend fun getAllReceiptsIncludingDeletedList(): List<Receipt> {
        return receiptDao.getAllReceiptsIncludingDeletedList()
    }

    suspend fun softDelete(id: Int, status: String, deletedAt: String, deletedBy: String, deletionId: String, reason: String) {
        val existing = receiptDao.getReceiptById(id)
        if (existing != null) {
            val updated = existing.copy(
                deletionStatus = status,
                deletedAt = deletedAt,
                deletedBy = deletedBy,
                deletionId = deletionId,
                deletionReason = reason
            )
            receiptDao.insertReceipt(updated)
        }
    }

    suspend fun getDocumentsForReceipt(internalId: String): List<ReceiptDocumentReference> {
        return receiptDocumentDao?.getDocumentsForReceipt(internalId) ?: emptyList()
    }

    suspend fun insertDocument(doc: ReceiptDocumentReference) {
        receiptDocumentDao?.insertDocument(doc)
    }

    suspend fun deleteDocumentById(id: String) {
        receiptDocumentDao?.deleteDocumentById(id)
    }

    suspend fun insertAuditRun(run: ExportAuditRun) {
        exportAuditDao?.insertRun(run)
    }

    suspend fun getAuditRunById(id: String): ExportAuditRun? {
        return exportAuditDao?.getRunById(id)
    }

    suspend fun getReceiptById(id: Int): Receipt? {
        return receiptDao.getReceiptById(id)
    }

    suspend fun getReceiptByInternalId(internalId: String): Receipt? =
        internalId.takeIf(String::isNotBlank)?.let { receiptDao.getReceiptByInternalId(it) }

    suspend fun getReceiptByMainDriveFileId(mainDriveFileId: String?): Receipt? =
        mainDriveFileId?.takeIf(String::isNotBlank)?.let { receiptDao.getReceiptByMainDriveFileId(it) }

    suspend fun getReceiptsByMetadataFileId(metadataFileId: String): List<Receipt> =
        metadataFileId.takeIf(String::isNotBlank)?.let { receiptDao.getReceiptsByMetadataFileId(it) }.orEmpty()

    internal suspend fun saveRepairedOriginal(database: AppDatabase, receipt: Receipt, verifiedSha256: String) {
        val documents = requireNotNull(receiptDocumentDao)
        val driveId = requireNotNull(receipt.driveFileId)
        database.withTransaction {
            requireUniqueReceiptIdentity(receipt)
            insert(receipt, verifiedSha256)
            val existing = documents.getDocumentsForReceipt(receipt.internalId).firstOrNull {
                it.role == ReceiptDocumentRole.MAIN_RECEIPT.name && it.driveFileId == driveId
            }
            val reference = ReceiptDocumentReference(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                receiptInternalId = receipt.internalId,
                driveFileId = driveId,
                driveFolderId = receipt.driveFolderId,
                filename = requireNotNull(receipt.storedFilename),
                mimeType = requireNotNull(receipt.originalMimeType),
                sizeBytes = receipt.fileSizeBytes,
                role = ReceiptDocumentRole.MAIN_RECEIPT.name,
                createdAt = existing?.createdAt ?: java.time.LocalDateTime.now().toString()
            )
            documents.insertDocument(reference)
            documents.deleteSupersededMainReferences(receipt.internalId, reference.id)
        }
    }

    suspend fun insert(receipt: Receipt): Long = insert(receipt, verifiedOriginalSha256 = null)

    private suspend fun insert(receipt: Receipt, verifiedOriginalSha256: String?): Long {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val previousReceipt = if (receipt.id > 0) receiptDao.getReceiptById(receipt.id) else null
            ReceiptItemConverter.validateJsonForWrite(receipt.positionenJson)
            if (receipt.id > 0) {
                val existing = receiptDao.getReceiptById(receipt.id)
                if (existing != null && existing.positionenJson != receipt.positionenJson) {
                    ReceiptItemConverter.validateJsonForWrite(existing.positionenJson)
                }
            }
            val preparedInternalId = if (receipt.internalId.isBlank()) java.util.UUID.randomUUID().toString() else receipt.internalId
            val year = try { receipt.datum.split("-").firstOrNull()?.trim() ?: "2026" } catch (e: Exception) { "2026" }
            val preparedDisplayId = receipt.displayId ?: "BLG-$year-${String.format("%06d", if (receipt.id != 0) receipt.id else 0)}"
        
            val preparedReceipt = receipt.copy(internalId = preparedInternalId, displayId = preparedDisplayId)
            val id = receiptDao.insertReceipt(preparedReceipt)
            val finalId = if (preparedReceipt.id != 0) preparedReceipt.id else id.toInt()
        
            val finalReceipt = if (preparedReceipt.displayId?.contains("000000") == true) {
                val correctDisplayId = "BLG-$year-${String.format("%06d", finalId)}"
                val updated = preparedReceipt.copy(id = finalId, displayId = correctDisplayId)
                receiptDao.insertReceipt(updated)
                updated
            } else {
                preparedReceipt.copy(id = finalId)
            }

            receiptEntityDao?.insert(
                ReceiptEntity(
                    id = finalId,
                    datum = finalReceipt.datum,
                    kreditor = finalReceipt.aussteller,
                    betrag = finalReceipt.bruttobetrag,
                    pdfPath = finalReceipt.imageUrl,
                    positionenJson = finalReceipt.positionenJson
                )
            )
            belegDao?.insertBeleg(
                Beleg(
                    id = finalId.toLong(),
                    betrag = finalReceipt.bruttobetrag,
                    datum = finalReceipt.datum,
                    kategorie = finalReceipt.hauptkategorie,
                    anbieter = finalReceipt.aussteller,
                    bildPfad = finalReceipt.imageUrl
                )
            )
            indexReceiptDocument(finalReceipt, previousReceipt, verifiedOriginalSha256)
            return id
        }
    }

    suspend fun insertAll(receipts: List<Receipt>) {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val previousReceipts = receipts.filter { it.id > 0 }.associate { it.id to receiptDao.getReceiptById(it.id) }
            receipts.forEach { candidate ->
                ReceiptItemConverter.validateJsonForWrite(candidate.positionenJson)
                if (candidate.id > 0) receiptDao.getReceiptById(candidate.id)?.let { existing ->
                    if (existing.positionenJson != candidate.positionenJson) ReceiptItemConverter.validateJsonForWrite(existing.positionenJson)
                }
            }
            receiptDao.insertAll(receipts)
            receipts.forEach { receipt ->
                receiptEntityDao?.insert(
                    ReceiptEntity(
                        id = receipt.id,
                        datum = receipt.datum,
                        kreditor = receipt.aussteller,
                        betrag = receipt.bruttobetrag,
                        pdfPath = receipt.imageUrl,
                        positionenJson = receipt.positionenJson
                    )
                )
                belegDao?.insertBeleg(
                    Beleg(
                        id = receipt.id.toLong(),
                        betrag = receipt.bruttobetrag,
                        datum = receipt.datum,
                        kategorie = receipt.hauptkategorie,
                        anbieter = receipt.aussteller,
                        bildPfad = receipt.imageUrl
                    )
                )
                indexReceiptDocument(receipt, previousReceipts[receipt.id])
            }
        }
    }

    private suspend fun indexReceiptDocument(receipt: Receipt, previousReceipt: Receipt?,
        verifiedOriginalSha256: String? = null) {
        val dao = managedDocumentDao ?: return
        if (receipt.internalId.isBlank()) return
        val existing = dao.getById(StableDocumentIdentity.receiptDocumentId(receipt.internalId))
            ?: if (verifiedOriginalSha256 == null) dao.getByReceiptId(receipt.internalId) else {
                val oldDriveId = previousReceipt?.driveFileId?.takeIf(String::isNotBlank)
                val oldPath = ReceiptOriginalChain.paths(previousReceipt?.imageUrl.orEmpty()).firstOrNull()
                dao.getAllByReceiptId(receipt.internalId).singleOrNull {
                    if (oldDriveId != null) it.driveFileId == oldDriveId
                    else oldPath != null && runCatching { LocalOriginalPath.resolveCurrent(it.localUri).absolutePath == oldPath }.getOrDefault(false)
                }
            }
        val now = java.time.Instant.now().toString()
        // File/cache/sync writes are not authored document versions. In particular,
        // a restore download must not turn an old review into the newest conflict.
        val propertyChanged = previousReceipt != null && previousReceipt.propertyId != receipt.propertyId
        val unitChanged = previousReceipt != null && previousReceipt.unitId != receipt.unitId
        val dateChanged = previousReceipt != null && previousReceipt.datum != receipt.datum
        val issuerChanged = previousReceipt != null && previousReceipt.aussteller != receipt.aussteller
        val authoredChange = propertyChanged || unitChanged || dateChanged || issuerChanged
        val propertyId = receipt.propertyId
        val localPath = com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).firstOrNull().orEmpty().removePrefix("file://")
        val localFile = java.io.File(localPath)
        val localBytes = if (verifiedOriginalSha256 == null && existing?.sha256.isNullOrBlank() && localFile.isFile)
            runCatching { localFile.readBytes() }.getOrNull() else null
        val document = (existing ?: ManagedDocument(
            documentId = StableDocumentIdentity.receiptDocumentId(receipt.internalId),
            propertyId = propertyId,
            receiptInternalId = receipt.internalId,
            createdAt = now,
            source = DocumentSource.RECEIPT.name,
            aiAnalysisStatus = DocumentProcessingStatus.NICHT_ERFORDERLICH.name,
            reviewStatus = DocumentReviewStatus.GEPRUEFT.name
        )).copy(
            propertyId = if (existing == null || propertyChanged) propertyId else existing.propertyId,
            unitId = if (existing == null || unitChanged) receipt.unitId.takeIf(String::isNotBlank) else existing.unitId,
            documentType = existing?.documentType ?: ManagedDocumentType.RECHNUNG.name,
            documentCategory = existing?.documentCategory ?: "02_Belege/${receipt.datum.take(4)}",
            documentDate = if (existing == null || dateChanged) receipt.datum else existing.documentDate,
            title = if (existing == null || issuerChanged) receipt.aussteller else existing.title,
            originalFilename = existing?.originalFilename?.takeIf(String::isNotBlank)
                ?: com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).firstOrNull().orEmpty().substringAfterLast('/'),
            storedFilename = receipt.storedFilename ?: existing?.storedFilename.orEmpty(),
            mimeType = receipt.originalMimeType ?: existing?.mimeType ?: "application/octet-stream",
            localUri = com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).firstOrNull()
                ?.let { path -> if (path.startsWith("/") || path.startsWith("file://"))
                    LocalOriginalPath.storeCurrent(LocalOriginalPath.resolveCurrent(path)) else path }
                .orEmpty().ifBlank { existing?.localUri.orEmpty() },
            driveFileId = receipt.driveFileId ?: existing?.driveFileId,
            driveFolderId = receipt.driveFolderId ?: existing?.driveFolderId,
            sha256 = verifiedOriginalSha256 ?: existing?.sha256?.takeIf(String::isNotBlank)
                ?: localBytes?.let(StableDocumentIdentity::sha256).orEmpty(),
            fileSizeBytes = receipt.fileSizeBytes ?: existing?.fileSizeBytes?.takeIf { it > 0 } ?: localBytes?.size?.toLong() ?: 0L,
            updatedAt = if (existing == null || authoredChange) now else existing.updatedAt
        )
        dao.upsert(document)
        dao.deleteSearchEntry(document.documentId)
        dao.insertSearchEntry(DocumentSearchFts(document.documentId, DocumentSearchTextBuilder.build(document, receipt)))
        val attached = dao.getAllByReceiptId(receipt.internalId)
        com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).map(String::trim).filter(String::isNotBlank).distinct().drop(1).forEachIndexed { index, path ->
            val file = java.io.File(path.removePrefix("file://"))
            val current = attached.firstOrNull {
                runCatching { LocalOriginalPath.resolveCurrent(it.localUri).absolutePath == path }.getOrDefault(false)
            }
            if (current == null && !file.isFile) return@forEachIndexed
            val sha = current?.sha256?.takeIf(String::isNotBlank)
                ?: com.example.util.ReceiptManifestService.calculateSha256(file)
            val format = if (file.isFile) com.example.util.DatevOriginalAttachmentPolicy.detect(file) else null
            val fields = runCatching { org.json.JSONObject(current?.extractedFieldsJson.orEmpty()) }
                .getOrElse { org.json.JSONObject() }.put("_receiptOriginalOrder", index + 1).toString()
            val page = (current ?: document.copy(
                documentId = "${receipt.internalId}:original:$sha", createdAt = now,
                driveFileId = null, driveFolderId = null,
                originalFilename = file.name, storedFilename = file.name, sha256 = sha,
                fileSizeBytes = file.length(), mimeType = format?.first ?: "application/octet-stream"
            )).copy(propertyId = if (current == null || propertyChanged) propertyId else current.propertyId,
                unitId = if (current == null || unitChanged) receipt.unitId.takeIf(String::isNotBlank) else current.unitId,
                documentDate = if (current == null || dateChanged) receipt.datum else current.documentDate,
                title = if (current == null || issuerChanged) receipt.aussteller else current.title,
                localUri = LocalOriginalPath.storeCurrent(file),
                extractedFieldsJson = fields, updatedAt = if (current == null || authoredChange) now else current.updatedAt)
            dao.upsert(page)
            dao.deleteSearchEntry(page.documentId)
            dao.insertSearchEntry(DocumentSearchFts(page.documentId, DocumentSearchTextBuilder.build(page, receipt)))
        }
    }

    internal suspend fun permanentlyDeleteLocal(database: AppDatabase, expected: Receipt) {
        database.withTransaction {
            val current = receiptDao.getReceiptById(expected.id) ?: return@withTransaction
            check(current == expected && current.deletionStatus in setOf("DELETED", "DELETE_PENDING")) {
                "Der Papierkorb hat sich geändert. Bitte erneut öffnen."
            }
            val key = current.internalId
            val dao = managedDocumentDao
            if (dao != null && key.isNotBlank() && receiptDao.getRowsByInternalId(key).size == 1) {
                val migrating = dao.getMigrationJournal().mapTo(mutableSetOf()) { it.documentId }
                val paths = ReceiptOriginalChain.paths(current.imageUrl)
                for (doc in dao.getAll()) {
                    // Only local, receipt-owned records. Independent documents, migration
                    // history and other business links must outlive the trash entry.
                    if (doc.receiptInternalId != key || doc.source != DocumentSource.RECEIPT.name ||
                        doc.localUri.isBlank() || doc.localUri !in paths || !doc.driveFileId.isNullOrBlank() ||
                        doc.documentId in migrating || doc.loanId != null || !doc.tenantReference.isNullOrBlank() ||
                        !doc.renovationReference.isNullOrBlank()) continue
                    dao.deleteSearchEntry(doc.documentId)
                    dao.deleteById(doc.documentId)
                }
            }
            deleteById(current.id)
        }
    }

    suspend fun deleteById(id: Int) {
        OfflineBackupCoordinator.shared.beginWrite().use {
            receiptDao.deleteReceiptById(id)
            receiptEntityDao?.deleteById(id)
            belegDao?.deleteBelegById(id.toLong())
        }
    }

    suspend fun clearAllData() {
        OfflineBackupCoordinator.shared.beginWrite().use {
            clearRestoreRelevantTables()
        }
    }

    suspend fun clearRestoreRelevantTables() {
        OfflineBackupCoordinator.shared.beginWrite().use {
            clearCoreRestoreRelevantTables()
            managedDocumentDao?.clearSearchIndex()
            managedDocumentDao?.deleteAllDocuments()
            managedDocumentDao?.clearMigrationJournal()
        }
    }

    /** Clears only primary restore data; supplemental tables stay untouched until core verification succeeds. */
    suspend fun clearCoreRestoreRelevantTables() {
        OfflineBackupCoordinator.shared.beginWrite().use {
            receiptDao.deleteAll()
            receiptEntityDao?.deleteAll()
            belegDao?.deleteAllBelege()
            receiptDocumentDao?.deleteAll()
            exportAuditDao?.deleteAll()
        }
    }

    suspend fun getPropertyMetadata(): PropertyMetadata? {
        return propertyDao.getPropertyMetadata()
    }

    suspend fun getAllProperties(): List<PropertyMetadata> = propertyDao.getAllProperties()

    suspend fun deletePropertyByPropertyId(propertyId: String) {
        propertyDao.deletePropertyByPropertyId(propertyId)
    }

    suspend fun getPropertyByPropertyId(propertyId: String): PropertyMetadata? =
        propertyDao.getPropertyByPropertyId(propertyId)

    suspend fun nextPropertyId(): Int = propertyDao.nextPropertyId()

    suspend fun restorePropertyMetadata(metadata: PropertyMetadata) {
        propertyDao.upsertRestoredPropertyMetadata(metadata)
    }

    suspend fun updatePropertyMetadata(metadata: PropertyMetadata) {
        propertyDao.insertPropertyMetadata(metadata)
    }

}
