package com.example.data

import com.example.api.rethrowDriveControlFailure
import com.example.api.DriveEnvironment

import com.example.util.DiagnosticLog

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import com.example.api.GoogleDriveClient
import com.example.api.DriveFolder
import com.example.api.DriveFile
import com.example.api.DriveFileResult
import com.example.api.detectMagicBytesFormat
import com.example.ui.WohneinheitStatus
import com.example.ui.LearnedVendorRule
import com.example.util.DatevProfileService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DriveTestReferences(
    val internalId: String,
    val displayId: String,
    val mainDriveFileId: String,
    val metadataFileId: String
)

data class IndexValidationResult(
    val isValid: Boolean,
    val errorMessage: String? = null
)

data class DriveInventoryCheck(
    val hasDriveFolder: Boolean = false,
    val receiptCountInIndex: Int = 0,
    val metadataFileCount: Int = 0,
    val mainDocCount: Int = 0,
    val duplicateCount: Int = 0,
    val missingFileCount: Int = 0,
    val unavailableOriginalCount: Int = 0,
    val temporaryReadErrorCount: Int = 0,
    val schemaVersion: Int = 1,
    val propertyFound: Boolean = false,
    val propertyName: String = "",
    val unitsCount: Int = 0,
    val datevProfileFound: Boolean = false,
    val learnedRulesFound: Boolean = false,
    val exportsCount: Int = 0,
    val canRestore: Boolean = false,
    val issues: List<String> = emptyList()
)

data class ReceiptPreviewSummary(
    val internalId: String,
    val displayId: String?,
    val aussteller: String,
    val datum: String,
    val bruttobetragCent: Long,
    val metadataReachable: Boolean,
    val mainDocReachable: Boolean,
    val issues: List<String> = emptyList()
)

data class DriveRestorePreviewResult(
    val success: Boolean = false,
    val inventory: DriveInventoryCheck = DriveInventoryCheck(),
    val errorMessage: String? = null,
    val receiptPreviews: List<ReceiptPreviewSummary> = emptyList()
)

data class DriveRestoreReport(
    val timestamp: String = "",
    val propertiesRestored: Int = 0,
    val unitsRestored: Int = 0,
    val receiptsRestored: Int = 0,
    val mainDocsLinked: Int = 0,
    val metadataFilesLoaded: Int = 0,
    val itemsRestored: Int = 0,
    val splitsRestored: Int = 0,
    val proposalsRestored: Int = 0,
    val exportsRestored: Int = 0,
    val datevProfilesRestored: Int = 0,
    val learnedRulesRestored: Int = 0,
    val errorCount: Int = 0,
    val errors: List<String> = emptyList(),
    val isSuccess: Boolean = true
)

enum class AuditStatus {
    GREEN,  // Gültiger Originalbeleg
    YELLOW, // Format gültig, aber MIME-Typ oder Endung stimmt nicht
    RED     // JSON statt Original, leere Datei, nicht erreichbar, beschädigt oder unbekannt
}

data class OriginalReceiptAuditItem(
    val internalId: String,
    val displayId: String,
    val aussteller: String,
    val datum: String,
    val mainDriveFileId: String,
    val storedMimeType: String,
    val storedFilename: String,
    val detectedFormatName: String,
    val detectedMimeType: String,
    val detectedExtension: String,
    val sizeBytes: Long,
    val status: AuditStatus,
    val cause: String
)

data class OriginalReceiptAuditReport(
    val totalChecked: Int = 0,
    val validCount: Int = 0,
    val warningCount: Int = 0,
    val invalidCount: Int = 0,
    val items: List<OriginalReceiptAuditItem> = emptyList(),
    val timestamp: String = ""
)

data class DriveAppConfig(
    val appIdentifier: String = "ImmobilienBelegApp",
    val schemaVersion: Int = 1,
    val rootFolderId: String,
    val systemFolderId: String,
    val receiptsFolderId: String,
    val paymentsFolderId: String,
    val exportsFolderId: String,
    val transactionsFolderId: String,
    val backupsFolderId: String,
    val createdAt: String,
    val updatedAt: String,
    val installationId: String = "",
    val lastSuccessfulRestoreAt: String? = null,
    val lastSuccessfulSyncAt: String? = null,
    val testReferences: DriveTestReferences? = null
)

data class ReceiptTombstone(
    val internalId: String,
    val displayId: String,
    val deletedAt: String,
    val deletedBy: String = "LocalUser",
    val deviceId: String? = null,
    val deletionId: String = java.util.UUID.randomUUID().toString(),
    val previousMainDriveFileId: String = "",
    val previousMetadataFileId: String = "",
    val deletionReason: String? = "Vom Nutzer gelöscht",
    val schemaVersion: Int = 1,
    val status: String = "DELETED" // "DELETED" or "RESTORED"
)

sealed class DeletionResult {
    data class Success(val tombstone: ReceiptTombstone) : DeletionResult()
    data class PendingOffline(val tombstone: ReceiptTombstone, val reason: String) : DeletionResult()
    data class Error(val message: String, val canRetry: Boolean = true) : DeletionResult()
}

sealed class PermanentDeleteResult {
    object Success : PermanentDeleteResult()
    data class Error(val message: String) : PermanentDeleteResult()
}

data class CategoryFolderMapping(
    val id: String,
    val categoryKey: String,
    val year: Int?,
    val driveFolderId: String,
    val active: Boolean = true
)

sealed class DriveInitializationResult {
    data class SuccessCreatedNew(val config: DriveAppConfig) : DriveInitializationResult()
    data class SuccessLoadedExisting(val config: DriveAppConfig, val restoredStammdaten: Boolean) : DriveInitializationResult()
    data class Failure @JvmOverloads constructor(val error: String, val cause: Throwable? = null) : DriveInitializationResult()
}

class DrivePersistenceRepository(
    private val context: Context,
    private val localRepository: ReceiptRepository,
    private val managedDocumentDriveGateway: ManagedDocumentDriveGateway = GoogleManagedDocumentDriveGateway(context)
) {
    private val TAG = "DrivePersistenceRepo"

    companion object {
        // The folder mutex alone cannot protect the search/create of app-config.json.
        // Serialize the entire setup, including calls from different repository instances.
        private val initializationMutex = kotlinx.coroutines.sync.Mutex()
        // Serializes the complete receipt transaction (document, metadata, index and folder).
        // This prevents automatic sync, manual retry and background work from creating in parallel.
        private val receiptSyncGate = ReceiptSyncGate()
        private val receiptIndexMutex = kotlinx.coroutines.sync.Mutex()
        private val metadataMutexMap = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
        fun getMetadataMutex(internalId: String): kotlinx.coroutines.sync.Mutex {
            return metadataMutexMap.getOrPut(internalId) { kotlinx.coroutines.sync.Mutex() }
        }
    }

    fun getOrCreateInstallationId(): String {
        val prefs = context.getSharedPreferences("app_installation_prefs", Context.MODE_PRIVATE)
        var id = prefs.getString("installation_id", null)
        if (id.isNullOrBlank()) {
            id = java.util.UUID.randomUUID().toString()
            prefs.edit().putString("installation_id", id).apply()
        }
        return id
    }

    fun DriveAppConfig.toJson(): String {
        return JSONObject().apply {
            put("appIdentifier", appIdentifier)
            put("schemaVersion", schemaVersion)
            put("rootFolderId", rootFolderId)
            put("systemFolderId", systemFolderId)
            put("receiptsFolderId", receiptsFolderId)
            put("paymentsFolderId", paymentsFolderId)
            put("exportsFolderId", exportsFolderId)
            put("transactionsFolderId", transactionsFolderId)
            put("backupsFolderId", backupsFolderId)
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
            put("installationId", if (installationId.isBlank()) getOrCreateInstallationId() else installationId)
            put("lastSuccessfulRestoreAt", lastSuccessfulRestoreAt ?: JSONObject.NULL)
            put("lastSuccessfulSyncAt", lastSuccessfulSyncAt ?: JSONObject.NULL)
            put("testReferences", testReferences?.let {
                JSONObject().apply {
                    put("internalId", it.internalId)
                    put("displayId", it.displayId)
                    put("mainDriveFileId", it.mainDriveFileId)
                    put("metadataFileId", it.metadataFileId)
                }
            } ?: JSONObject.NULL)
        }.toString(4)
    }

    fun parseDriveAppConfig(jsonStr: String): DriveAppConfig {
        val json = JSONObject(jsonStr)
        val testRefObj = json.optJSONObject("testReferences")
        val testRef = if (testRefObj != null) {
            DriveTestReferences(
                internalId = testRefObj.optString("internalId", ""),
                displayId = testRefObj.optString("displayId", ""),
                mainDriveFileId = testRefObj.optString("mainDriveFileId", ""),
                metadataFileId = testRefObj.optString("metadataFileId", "")
            )
        } else null

        return DriveAppConfig(
            appIdentifier = json.optString("appIdentifier", "ImmobilienBelegApp"),
            schemaVersion = json.optInt("schemaVersion", 1),
            rootFolderId = json.getString("rootFolderId"),
            systemFolderId = json.getString("systemFolderId"),
            receiptsFolderId = json.getString("receiptsFolderId"),
            paymentsFolderId = json.getString("paymentsFolderId"),
            exportsFolderId = json.getString("exportsFolderId"),
            transactionsFolderId = json.getString("transactionsFolderId"),
            backupsFolderId = json.getString("backupsFolderId"),
            createdAt = json.optString("createdAt", ""),
            updatedAt = json.optString("updatedAt", ""),
            installationId = json.optString("installationId", getOrCreateInstallationId()),
            lastSuccessfulRestoreAt = if (json.isNull("lastSuccessfulRestoreAt")) null else json.optString("lastSuccessfulRestoreAt"),
            lastSuccessfulSyncAt = if (json.isNull("lastSuccessfulSyncAt")) null else json.optString("lastSuccessfulSyncAt"),
            testReferences = testRef
        )
    }

    fun PropertyMetadata.toJson(): String {
        return JSONObject().apply {
            put("id", id)
            put("propertyId", propertyId)
            put("name", name)
            put("adresse", adresse)
            put("wohnort", wohnort)
            put("baujahr", baujahr)
            put("wohnflaeche", wohnflaeche)
            put("grundstuecksgroesse", grundstuecksgroesse)
            put("notariellesKaufdatum", notariellesKaufdatum)
            put("uebergangNutzenLasten", uebergangNutzenLasten)
            put("wohneinheiten", wohneinheiten)
            put("gesamtKaufpreis", gesamtKaufpreis)
            put("gebaeudewert", gebaeudewert)
            put("grundUndBodenWert", grundUndBodenWert)
            put("kaufpreisAufteilungQuelle", kaufpreisAufteilungQuelle)
            put("bildPfad", "") // Photo bytes are carried by SupplementalDriveBackup, never device paths.
            put("objektart", objektart)
            put("status", status)
            put("notizen", notizen)
            put("afaShorterYears", afaShorterYears)
            put("afaShorterStartDate", afaShorterStartDate)
            put("afaShorterReason", afaShorterReason)
            put("afaShorterDocumentId", afaShorterDocumentId)
            put("afaShorterConfirmed", afaShorterConfirmed)
            putPropertyDetails(this@toJson)
        }.toString(4)
    }

    fun parsePropertyMetadata(jsonStr: String): PropertyMetadata {
        val json = JSONObject(jsonStr)
        return PropertyMetadata(
            id = json.backupInt("id", 1),
            propertyId = json.optString("propertyId", StableDocumentIdentity.LEGACY_PROPERTY_ID),
            name = json.optString("name", ""),
            adresse = json.optString("adresse", ""),
            wohnort = json.optString("wohnort", ""),
            baujahr = json.backupInt("baujahr", 1985),
            wohnflaeche = json.backupDouble("wohnflaeche", 0.0),
            grundstuecksgroesse = json.backupDouble("grundstuecksgroesse", 0.0),
            notariellesKaufdatum = json.optString("notariellesKaufdatum", ""),
            uebergangNutzenLasten = json.optString("uebergangNutzenLasten", ""),
            wohneinheiten = json.optString("wohneinheiten", ""),
            gesamtKaufpreis = json.backupDouble("gesamtKaufpreis", 0.0),
            gebaeudewert = json.backupDouble("gebaeudewert", 0.0),
            grundUndBodenWert = if (json.has("grundUndBodenWert")) json.backupDouble("grundUndBodenWert", 0.0) else (json.backupDouble("gesamtKaufpreis", 0.0) - json.backupDouble("gebaeudewert", 0.0)).coerceAtLeast(0.0),
            kaufpreisAufteilungQuelle = json.optString("kaufpreisAufteilungQuelle", "ABGELEITET"),
            bildPfad = json.optString("bildPfad", ""), objektart = json.optString("objektart", "Mehrfamilienhaus"),
            status = json.optString("status", "Aktiv"), notizen = json.optString("notizen", ""),
            afaShorterYears = json.backupInt("afaShorterYears", 0),
            afaShorterStartDate = json.optString("afaShorterStartDate", ""),
            afaShorterReason = json.optString("afaShorterReason", ""),
            afaShorterDocumentId = json.optString("afaShorterDocumentId", ""),
            afaShorterConfirmed = json.optBoolean("afaShorterConfirmed", false)
        ).withPropertyDetails(json).also(::validateBackupProperty)
    }

    fun List<WohneinheitStatus>.toJson(): String {
        val array = JSONArray()
        for (u in this) {
            val obj = JSONObject().apply {
                put("name", u.name)
                put("label", u.label)
                put("status", u.status)
                put("mieter", u.mieter)
                put("kaltmiete", u.kaltmiete)
                put("wohnflaeche", u.wohnflaeche)
                put("mietvertragsstart", u.mietvertragsstart)
                put("unitId", u.unitId)
            }
            array.put(obj)
        }
        return JSONObject().apply {
            put("units", array)
        }.toString(4)
    }

    fun parseWohneinheiten(jsonStr: String): List<WohneinheitStatus> {
        val list = mutableListOf<WohneinheitStatus>()
        val root = JSONObject(jsonStr)
        val array = root.optJSONArray("units") ?: JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                WohneinheitStatus(
                    name = obj.getString("name"),
                    label = obj.optString("label", ""),
                    status = obj.optString("status", "Vermietet"),
                    mieter = obj.optString("mieter", ""),
                    kaltmiete = obj.backupDouble("kaltmiete", 0.0),
                    wohnflaeche = obj.backupDouble("wohnflaeche", 0.0),
                    mietvertragsstart = obj.optString("mietvertragsstart", ""),
                    unitId = obj.optString("unitId", StableDocumentIdentity.legacyUnitId(StableDocumentIdentity.LEGACY_PROPERTY_ID, obj.getString("name")))
                ).also { unit ->
                    NumericWriteBoundary.float(unit.kaltmiete)
                    NumericWriteBoundary.float(unit.wohnflaeche)
                    require(com.example.ui.PropertyWizardInput.unitArea(com.example.ui.GermanNumberInput.formatForInput(unit.wohnflaeche)) != null) { "Gesicherte Einheitsfläche ist ungültig. Bitte prüfen." }
                    require(unit.kaltmiete.isFinite() && unit.kaltmiete >= 0.0) { "Gesicherte Miete ist ungültig. Bitte prüfen." }
                }
            )
        }
        return list
    }

    fun serializeDatevProfile(profile: DatevProfile): String {
        val profileJsonStr = DatevProfileService.exportProfileToJson(profile)
        return JSONObject().apply {
            put("activeProfile", JSONObject(profileJsonStr))
        }.toString(4)
    }

    fun deserializeDatevProfile(jsonStr: String): DatevProfile? {
        try {
            val root = JSONObject(jsonStr)
            val profileObj = root.optJSONObject("activeProfile") ?: return null
            return DatevProfileService.importProfileFromJson(profileObj.toString())
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error deserializing DATEV profile")
            return null
        }
    }

    fun List<LearnedVendorRule>.toRulesJson(): String {
        val array = JSONArray()
        for (rule in this) {
            val obj = JSONObject().apply {
                put("aussteller", rule.aussteller)
                put("hauptkategorie", rule.hauptkategorie)
                put("unterkategorie", rule.unterkategorie)
                put("kontoNr", rule.kontoNr)
                put("wohneinheit", rule.wohneinheit)
                put("count", rule.count)
            }
            array.put(obj)
        }
        return JSONObject().apply {
            put("rules", array)
        }.toString(4)
    }

    fun parseLearnedRules(jsonStr: String): List<LearnedVendorRule> {
        val list = mutableListOf<LearnedVendorRule>()
        val root = JSONObject(jsonStr)
        val array = root.optJSONArray("rules") ?: JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                LearnedVendorRule(
                    aussteller = obj.getString("aussteller"),
                    hauptkategorie = obj.getString("hauptkategorie"),
                    unterkategorie = obj.getString("unterkategorie"),
                    kontoNr = obj.getString("kontoNr"),
                    wohneinheit = obj.optString("wohneinheit", ""),
                    count = obj.optInt("count", 1)
                )
            )
        }
        return list
    }

    fun getCategoriesJson(): String {
        val mainObj = JSONObject()
        mainObj.put("version", 1)
        val mainArr = JSONArray()
        for (cat in com.example.ui.ReceiptCategories.mainCategories) {
            mainArr.put(cat)
        }
        mainObj.put("mainCategories", mainArr)

        val subMapObj = JSONObject()
        for ((k, v) in com.example.ui.ReceiptCategories.subCategoriesMap) {
            val subArr = JSONArray()
            for (sub in v) {
                subArr.put(sub)
            }
            subMapObj.put(k, subArr)
        }
        mainObj.put("subCategories", subMapObj)
        return mainObj.toString(4)
    }

    fun getWohneinheitenFromPrefs(metadata: PropertyMetadata?): List<WohneinheitStatus> {
        val unitPrefs = com.example.data.PersistentPreferenceInventory.open(context, "wohneinheiten_prefs")
        val propertyId = metadata?.propertyId ?: StableDocumentIdentity.LEGACY_PROPERTY_ID
        val read = UnitIdentity.read(metadata?.wohneinheiten.orEmpty(), propertyId, unitPrefs)
        check(read.error == null) { UnitIdentity.ERROR }
        return read.entries.map { entry ->
            val idPrefix = "property_${propertyId}_unitid_${entry.unitId}_"
            val namePrefix = "property_${propertyId}_unit_${entry.name}_"
            fun key(field: String, legacy: String): String = when {
                unitPrefs.contains(idPrefix + field) -> idPrefix + field
                UnitIdentity.legacyAliasMatches(unitPrefs, propertyId, entry.unitId, entry.name) && unitPrefs.contains(namePrefix + field) -> namePrefix + field
                propertyId == StableDocumentIdentity.LEGACY_PROPERTY_ID && UnitIdentity.legacyAliasMatches(unitPrefs, propertyId, entry.unitId, entry.name) -> legacy
                else -> idPrefix + field
            }
            fun text(field: String, default: String = "") = unitPrefs.getString(key(field, "unit_${field}_${entry.name}"), default) ?: default
            fun number(field: String) = unitPrefs.getFloat(key(field, "unit_${field}_${entry.name}"), 0f).toDouble()
            WohneinheitStatus(name = entry.name, label = text("label", entry.name), status = text("status", "Leerstand"),
                mieter = text("mieter"), kaltmiete = number("rent"), wohnflaeche = number("area"),
                mietvertragsstart = text("start"), unitId = entry.unitId)
        }
    }

    fun saveWohneinheitenToPrefs(units: List<WohneinheitStatus>, mode: RestoreMode = RestoreMode.MERGE, propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val unitPrefs = com.example.data.PersistentPreferenceInventory.open(context, "wohneinheiten_prefs")
        val editor = unitPrefs.edit()
        fun putString(key: String, value: String) {
            if (mode != RestoreMode.MERGE || !unitPrefs.contains(key)) editor.putString(key, value)
        }
        fun putFloat(key: String, value: Float) {
            if (mode != RestoreMode.MERGE || !unitPrefs.contains(key)) editor.putFloat(key, value)
        }
        units.forEach { u ->
            val stableId = u.unitId.ifBlank { StableDocumentIdentity.legacyUnitId(propertyId, u.name) }
            val prefix = "property_${propertyId}_unitid_${stableId}_"
            putString("property_${propertyId}_unit_${u.name}_id", stableId)
            putString(prefix + "status", u.status); putString(prefix + "label", u.label)
            putString(prefix + "mieter", u.mieter); putString(prefix + "start", u.mietvertragsstart)
            putFloat(prefix + "rent", NumericWriteBoundary.float(u.kaltmiete))
            putFloat(prefix + "area", NumericWriteBoundary.float(u.wohnflaeche))
            if (propertyId != StableDocumentIdentity.LEGACY_PROPERTY_ID) return@forEach
            putString("unit_status_${u.name}", u.status)
            putString("unit_label_${u.name}", u.label)
            putString("unit_mieter_${u.name}", u.mieter)
            putFloat("unit_rent_${u.name}", com.example.data.NumericWriteBoundary.float(u.kaltmiete))
            putFloat("unit_area_${u.name}", com.example.data.NumericWriteBoundary.float(u.wohnflaeche))
            putString("unit_start_${u.name}", u.mietvertragsstart)
            putString("unit_id_${u.name}", stableId)
        }
        editor.apply()
      }
    }

    fun getLearnedRulesFromPrefs(): List<LearnedVendorRule> {
        val learnedRulesPrefs = com.example.data.PersistentPreferenceInventory.open(context, "ki_learned_rules_prefs")
        val rulesList = mutableListOf<LearnedVendorRule>()
        val allPrefs = learnedRulesPrefs.all
        for ((key, value) in allPrefs) {
            if (key.startsWith("rule_") && value is String) {
                rulesList.add(LearnedVendorRuleCodec.decode(value))
            }
        }
        return rulesList
    }

    fun saveLearnedRulesToPrefs(rules: List<LearnedVendorRule>, mode: RestoreMode = RestoreMode.MERGE) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val learnedRulesPrefs = com.example.data.PersistentPreferenceInventory.open(context, "ki_learned_rules_prefs")
        val editor = learnedRulesPrefs.edit()
        learnedRulesPrefs.all.keys.forEach { k ->
            if (mode != RestoreMode.MERGE && k.startsWith("rule_")) editor.remove(k)
        }
        for (rule in rules) {
            val cleanVendor = rule.aussteller.trim()
            val normalizedKey = "rule_" + cleanVendor.lowercase().replace(Regex("[^a-z0-9]"), "_")
            val serialized = LearnedVendorRuleCodec.encode(rule)
            if (mode != RestoreMode.MERGE || !learnedRulesPrefs.contains(normalizedKey)) editor.putString(normalizedKey, serialized)
        }
        editor.apply()
      }
    }

    private suspend fun uploadOrUpdateJson(
        accessToken: String,
        systemFolderId: String,
        entityType: String,
        filename: String,
        json: String
    ): DriveFileResult = com.example.api.DriveSyncTrace.step(
        when (entityType) {
            "propertyMetadata" -> com.example.api.DriveSyncPhase.PROPERTY_METADATA
            "units" -> com.example.api.DriveSyncPhase.UNIT_DATA
            "datevProfiles" -> com.example.api.DriveSyncPhase.DATEV_PROFILES
            "aiLearnedRules" -> com.example.api.DriveSyncPhase.LEARNING_RULES
            "categories" -> com.example.api.DriveSyncPhase.CATEGORIES
            "categoryFolderMappings" -> com.example.api.DriveSyncPhase.CATEGORY_MAPPINGS
            "receiptIndex" -> com.example.api.DriveSyncPhase.RECEIPT_INDEX
            else -> com.example.api.DriveSyncPhase.MASTER_DATA
        }, outcome = { result: DriveFileResult -> if (result.success) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }
    ) {
        val file = GoogleDriveClient.findFileByAppProperty(accessToken, systemFolderId, entityType, failOnError = true)
        if (file != null) {
            GoogleDriveClient.updateSyncJson(accessToken, file.id, json, conflictContext = context)
        } else {
            val appProperties = mapOf(
                "appName" to DriveEnvironment.appIdentifier,
                "entityType" to entityType,
                "schemaVersion" to "1"
            )
            GoogleDriveClient.confirmJsonBaseline(context, accessToken,
                GoogleDriveClient.uploadJson(accessToken, systemFolderId, filename, json, appProperties), json)
        }
    }

    private suspend fun uploadOrUpdateReceiptFileJson(
        accessToken: String,
        folderId: String,
        filename: String,
        json: String,
        appProperties: Map<String, String>? = null
    ): DriveFileResult {
        val existingFileId = GoogleDriveClient.findFileByName(accessToken, folderId, filename)
        return if (existingFileId != null) {
            GoogleDriveClient.updateJson(accessToken, existingFileId, json)
        } else {
            GoogleDriveClient.uploadJson(accessToken, folderId, filename, json, appProperties)
        }
    }

    suspend fun initializeDriveStorage(accessToken: String): DriveInitializationResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        return initializationMutex.withLock {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            initializeDriveStorageLocked(accessToken, allowMetadataRestore = true)
        }
      }
    }

    suspend fun initializeDriveStorageForSync(accessToken: String): DriveInitializationResult = initializationMutex.withLock {
      OfflineBackupCoordinator.shared.beginWrite().use {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        initializeDriveStorageLocked(accessToken, allowMetadataRestore = false)
      }
    }

    private suspend fun initializeDriveStorageLocked(accessToken: String, allowMetadataRestore: Boolean): DriveInitializationResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        try {
            DiagnosticLog.d(TAG, "Initializing Google Drive storage...")
            // 1. Search for existing main folder "Steuerassistent Belege"
            val rootFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, DriveEnvironment.rootFolderName)
                ?: return DriveInitializationResult.Failure("Hauptordner '${DriveEnvironment.rootFolderName}' konnte nicht gefunden oder erstellt werden.")

            // 2. Search for existing app data system folder "_BelegApp-Daten"
            val systemFolder = GoogleDriveClient.findAppDataFolder(accessToken)

            if (systemFolder != null) {
                // Existing backup setup found
                DiagnosticLog.d(TAG, "Found existing app system folder")
                val appConfigFile = GoogleDriveClient.findFileByAppProperty(accessToken, systemFolder.id, "appConfig", failOnError = true)
                if (appConfigFile != null) {
                    val configJson = GoogleDriveClient.downloadJson(accessToken, appConfigFile.id)
                    val config = parseDriveAppConfig(configJson)
                    GoogleDriveClient.validateStorageConfig(accessToken, config, rootFolderId, systemFolder.id)
                    DiagnosticLog.d(TAG, "Loaded existing app configuration from Drive. Schema version")

                    // Check schema compatibility
                    if (config.schemaVersion > 1) {
                        return DriveInitializationResult.Failure("Inkompatible Datenbank-Schema-Version in Google Drive: ${config.schemaVersion}. Bitte aktualisieren Sie die App.")
                    }

                    // Only offer automatic metadata restore for a truly uninitialized local profile.
                    // A user may deliberately reset receipts while keeping their property data.
                    val localReceipts = localRepository.allReceipts.first()
                    val isLocalEmpty = localReceipts.isEmpty()
                    val hasLocalMetadata = localRepository.getPropertyMetadata() != null

                    var restored = false
                    if (allowMetadataRestore && isLocalEmpty && !hasLocalMetadata) {
                        DiagnosticLog.d(TAG, "Local receipts database is empty. Triggering automatic restore of Stammdaten...")
                        restoreStammdatenFromDrive(accessToken, config)
                        restored = true
                    }

                    return DriveInitializationResult.SuccessLoadedExisting(config, restored)
                }
            }

            // If we are here, we must do a fresh setup (first time setup)
            DiagnosticLog.d(TAG, "No existing backup found. Performing first-time Drive backup initialization...")
            val newSystemFolder = GoogleDriveClient.createAppDataFolder(accessToken)

            // Create subfolders in "_BelegApp-Daten"
            val receiptsFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, "receipts", newSystemFolder.id)
                ?: throw IOException("Subfolder receipts could not be created")
            val paymentsFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, "payments", newSystemFolder.id)
                ?: throw IOException("Subfolder payments could not be created")
            val exportsFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, "exports", newSystemFolder.id)
                ?: throw IOException("Subfolder exports could not be created")
            val transactionsFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, "transactions", newSystemFolder.id)
                ?: throw IOException("Subfolder transactions could not be created")
            val backupsFolderId = GoogleDriveClient.getOrCreateFolder(accessToken, "backups", newSystemFolder.id)
                ?: throw IOException("Subfolder backups could not be created")

            val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())
            val newConfig = DriveAppConfig(
                appIdentifier = DriveEnvironment.appIdentifier,
                schemaVersion = 1,
                rootFolderId = rootFolderId,
                systemFolderId = newSystemFolder.id,
                receiptsFolderId = receiptsFolderId,
                paymentsFolderId = paymentsFolderId,
                exportsFolderId = exportsFolderId,
                transactionsFolderId = transactionsFolderId,
                backupsFolderId = backupsFolderId,
                createdAt = now,
                updatedAt = now
            )

            GoogleDriveClient.validateStorageConfig(accessToken, newConfig, rootFolderId, newSystemFolder.id)

            // Save new app-config.json to Drive
            val uploadRes = GoogleDriveClient.uploadJson(
                accessToken = accessToken,
                folderId = newSystemFolder.id,
                filename = "app-config.json",
                json = newConfig.toJson(),
                appProperties = mapOf(
                    "appName" to DriveEnvironment.appIdentifier,
                    "entityType" to "appConfig",
                    "schemaVersion" to "1"
                )
            )

            if (!uploadRes.success) {
                return DriveInitializationResult.Failure("Fehler beim Hochladen der Konfigurationsdatei: ${uploadRes.errorMessage}")
            }

            // Immediately back up existing local data
            saveStammdatenToDrive(accessToken, newConfig)

            return DriveInitializationResult.SuccessCreatedNew(newConfig)

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            DiagnosticLog.e(TAG, "Exception during initializeDriveStorage")
            return DriveInitializationResult.Failure(
                if (e is com.example.api.DriveAccessFailure) e.message.orEmpty() else DriveConnectionFailure.from(e).message, e)
        }
      }
    }

    suspend fun saveStammdatenToDrive(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        try {
            DiagnosticLog.d(TAG, "Backing up Stammdaten to Google Drive...")

            // 1. PropertyMetadata
            val localMetadata = localRepository.getPropertyMetadata() ?: PropertyMetadata()
            val metaUpload = uploadOrUpdateJson(
                accessToken, config.systemFolderId, "propertyMetadata", "property-metadata.json", localMetadata.toJson()
            )
            check(metaUpload.success) { "Erforderliche JSON-Sicherung nicht abgeschlossen" }

            // 2. Wohneinheiten
            val localUnits = getWohneinheitenFromPrefs(localMetadata)
            val unitsUpload = uploadOrUpdateJson(
                accessToken, config.systemFolderId, "units", "wohneinheiten.json", localUnits.toJson()
            )
            check(unitsUpload.success) { "Erforderliche JSON-Sicherung nicht abgeschlossen" }

            // 3. DATEV-Profile
            val localDatevProfile = DatevProfileService.getActiveProfile(context)
            val datevUpload = uploadOrUpdateJson(
                accessToken, config.systemFolderId, "datevProfiles", "datev-profiles.json", serializeDatevProfile(localDatevProfile)
            )
            check(datevUpload.success) { "Erforderliche JSON-Sicherung nicht abgeschlossen" }

            // 4. KI-Lernregeln
            val localRules = getLearnedRulesFromPrefs()
            val rulesUpload = uploadOrUpdateJson(
                accessToken, config.systemFolderId, "aiLearnedRules", "ai-learned-rules.json", localRules.toRulesJson()
            )
            check(rulesUpload.success) { "Erforderliche JSON-Sicherung nicht abgeschlossen" }

            // 5. Categories
            val categoriesUpload = uploadOrUpdateJson(
                accessToken, config.systemFolderId, "categories", "categories.json", getCategoriesJson()
            )
            check(categoriesUpload.success) { "Erforderliche JSON-Sicherung nicht abgeschlossen" }

            // 6. Category-Folder-Mappings (initialize empty mappings or read current ones if exist, otherwise upload basic structure)
            val mappingsFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "categoryFolderMappings", failOnError = true)
            if (mappingsFile == null) {
                val initialMappingsJson = JSONObject().apply {
                    put("mappings", JSONArray())
                }.toString(4)
                check(uploadOrUpdateJson(
                    accessToken, config.systemFolderId, "categoryFolderMappings", "category-folder-mappings.json", initialMappingsJson
                ).success)
            }

            val allSuccessful = metaUpload.success && unitsUpload.success && datevUpload.success && rulesUpload.success && categoriesUpload.success
            DiagnosticLog.d(TAG, "Backup of Stammdaten finished. All successful?")
            return allSuccessful
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            com.example.api.DriveSyncTrace.failure(e)
            DiagnosticLog.e(TAG, "Error backing up Stammdaten")
            return false
        }
      }
    }

    private suspend fun restorePropertyMetadata(metadata: PropertyMetadata, mode: RestoreMode = RestoreMode.MERGE) {
        val local = localRepository.getPropertyByPropertyId(metadata.propertyId)
        if (mode == RestoreMode.MERGE && local != null) return
        val existingImage = localRepository.getPropertyByPropertyId(metadata.propertyId)?.bildPfad
            ?.takeIf { it.isNotBlank() && runCatching { LocalOriginalPath.resolve(context, it).isFile }.getOrDefault(false) }
        val legacyImage = metadata.bildPfad.takeIf {
            it.isNotBlank() && runCatching { LocalOriginalPath.resolve(context, it).isFile }.getOrDefault(false)
        }
        localRepository.restorePropertyMetadata(metadata.copy(bildPfad = existingImage ?: legacyImage.orEmpty()))
    }

    suspend fun restoreStammdatenFromDrive(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        try {
            DiagnosticLog.d(TAG, "Restoring Stammdaten from Google Drive...")

            val metaFilePreflight = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "propertyMetadata")
            val metadataPreflight = metaFilePreflight?.let { parsePropertyMetadata(GoogleDriveClient.downloadJson(accessToken, it.id)) }
            val unitsFilePreflight = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "units")
            val unitsPreflight = unitsFilePreflight?.let { parseWohneinheiten(GoogleDriveClient.downloadJson(accessToken, it.id)) }
            // 1. PropertyMetadata
            val metaFile = metaFilePreflight
            if (metaFile != null) {
                val metadata = requireNotNull(metadataPreflight)
                restorePropertyMetadata(metadata)
                DiagnosticLog.d(TAG, "Restored PropertyMetadata successfully.")
            }

            // 2. Wohneinheiten
            val unitsFile = unitsFilePreflight
            if (unitsFile != null) {
                val units = requireNotNull(unitsPreflight)
                saveWohneinheitenToPrefs(units, propertyId = metadataPreflight?.propertyId ?: StableDocumentIdentity.LEGACY_PROPERTY_ID)
                DiagnosticLog.d(TAG, "Restored Wohneinheiten successfully.")
            }

            // 3. DATEV-Profile
            val datevFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "datevProfiles")
            if (datevFile != null) {
                val json = GoogleDriveClient.downloadJson(accessToken, datevFile.id)
                val profile = deserializeDatevProfile(json)
                if (profile != null && !com.example.data.PersistentPreferenceInventory.open(context, "datev_kanzleiprofil_prefs").contains("active_profile_json")) {
                    DatevProfileService.saveActiveProfile(context, profile)
                    DiagnosticLog.d(TAG, "Restored DATEV Profile successfully.")
                }
            }

            // 4. KI-Lernregeln
            val rulesFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "aiLearnedRules")
            if (rulesFile != null) {
                val json = GoogleDriveClient.downloadJson(accessToken, rulesFile.id)
                val rules = parseLearnedRules(json)
                saveLearnedRulesToPrefs(rules)
                DiagnosticLog.d(TAG, "Restored KI-Lernregeln successfully.")
            }

            return true
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error restoring Stammdaten from Drive")
            return false
        }
      }
    }

    // --- Core Drive Persistence Models (Step 3) ---

    private fun Double.toCent(): Long = ReceiptMoney.toCent(this)
    private fun Long.toEuro(): Double = this.toDouble() / 100.0

    fun List<ReceiptItem>.toPersistedItems(): List<PersistedReceiptItem> {
        return this.mapIndexed { index, item ->
            PersistedReceiptItem(
                id = "item_${index + 1}",
                bezeichnung = item.bezeichnung,
                menge = item.menge,
                einzelpreisCent = item.einzelpreis.toCent(),
                gesamtpreisCent = item.gesamtpreis.toCent(),
                hauptkategorie = item.hauptkategorie,
                unterkategorie = item.unterkategorie,
                wohneinheit = item.wohneinheit,
                massnahme = item.massnahme,
                konto = item.kontoNr,
                gegenkonto = "",
                buSchluessel = item.buSchluessel,
                steuersatz = item.steuersatz,
                privatanteilProzent = item.privatanteilProzent,
                zuordnungsstatus = "ZUGEORDNET"
            )
        }
    }

    fun PersistedReceipt.toJson(): String {
        return JSONObject().apply {
            put("schemaVersion", schemaVersion)
            put("revision", revision)
            put("internalId", internalId)
            put("receiptId", receiptId ?: JSONObject.NULL)
            put("unitId", unitId); put("exportlaufId", exportlaufId)
            put("kontoNr", kontoNr ?: JSONObject.NULL)
            put("isEigenleistungSanierung", isEigenleistungSanierung)
            put("uhrzeit", uhrzeit); put("mieter", mieter)
            put("deletionStatus", deletionStatus)
            put("deletedAt", deletedAt ?: JSONObject.NULL); put("deletedBy", deletedBy ?: JSONObject.NULL)
            put("deletionId", deletionId ?: JSONObject.NULL); put("deletionReason", deletionReason ?: JSONObject.NULL)
            put("displayId", displayId)
            
            put("driveFileId", driveFileId)
            filelessLogbookEvidence?.let { put("filelessLogbookEvidence", JSONObject(it)) }
            put("driveFolderId", driveFolderId ?: JSONObject.NULL)
            put("filename", filename)
            put("mimeType", mimeType)
            
            val docsArray = JSONArray()
            for (doc in documents) {
                docsArray.put(JSONObject().apply {
                    put("id", doc.id)
                    put("receiptInternalId", doc.receiptInternalId)
                    put("driveFileId", doc.driveFileId)
                    put("driveFolderId", doc.driveFolderId ?: JSONObject.NULL)
                    put("filename", doc.filename)
                    put("mimeType", doc.mimeType)
                    put("sizeBytes", doc.sizeBytes ?: 0L)
                    put("role", doc.role)
                    put("createdAt", doc.createdAt)
                })
            }
            put("documents", docsArray)
            put("originalDocuments", ReceiptOriginalChain.metadataJson(originalDocuments))
            
            put("aussteller", aussteller ?: JSONObject.NULL)
            put("rechnungsnummer", rechnungsnummer ?: JSONObject.NULL)
            put("beschreibung", beschreibung ?: JSONObject.NULL)
            put("datum", datum ?: JSONObject.NULL)
            put("leistungsdatum", leistungsdatum ?: JSONObject.NULL)
            put("leistungszeitraumVon", leistungszeitraumVon ?: JSONObject.NULL)
            put("leistungszeitraumBis", leistungszeitraumBis ?: JSONObject.NULL)
            
            put("nettobetragCent", nettobetragCent ?: JSONObject.NULL)
            put("steuerbetragCent", steuerbetragCent ?: JSONObject.NULL)
            put("bruttobetragCent", bruttobetragCent ?: JSONObject.NULL)
            put("waehrung", waehrung)
            
            put("hauptkategorie", hauptkategorie ?: JSONObject.NULL)
            put("unterkategorie", unterkategorie ?: JSONObject.NULL)
            put("wohneinheit", wohneinheit ?: JSONObject.NULL)
            put("propertyId", propertyId)
            put("massnahme", massnahme ?: JSONObject.NULL)
            
            val posArray = JSONArray()
            for (pos in positionen) {
                posArray.put(JSONObject().apply {
                    put("id", pos.id)
                    put("bezeichnung", pos.bezeichnung)
                    put("menge", pos.menge)
                    put("einzelpreisCent", pos.einzelpreisCent)
                    put("gesamtpreisCent", pos.gesamtpreisCent)
                    put("hauptkategorie", pos.hauptkategorie)
                    put("unterkategorie", pos.unterkategorie)
                    put("wohneinheit", pos.wohneinheit)
                    put("massnahme", pos.massnahme)
                    put("konto", pos.konto)
                    put("gegenkonto", pos.gegenkonto)
                    put("buSchluessel", pos.buSchluessel)
                    put("steuersatz", pos.steuersatz)
                    put("privatanteilProzent", pos.privatanteilProzent)
                    put("zuordnungsstatus", pos.zuordnungsstatus)
                })
            }
            put("positionen", posArray)
            
            val allocArray = JSONArray()
            for (alloc in allocations) {
                allocArray.put(JSONObject().apply {
                    put("id", alloc.id)
                    put("description", alloc.description)
                    put("percent", alloc.percent)
                    put("amountCent", alloc.amountCent)
                })
            }
            put("allocations", allocArray)
            
            val propArray = JSONArray()
            for (prop in bookingProposals) {
                propArray.put(JSONObject().apply {
                    put("id", prop.id)
                    put("konto", prop.konto)
                    put("gegenkonto", prop.gegenkonto)
                    put("betragCent", prop.betragCent)
                    put("buSchluessel", prop.buSchluessel)
                })
            }
            put("bookingProposals", propArray)
            // Existing local representations are relevant to approval invalidation.
            // Optional v2 fields preserve them without changing the typed values.
            rawAllocationsJson?.let { put("rawAllocationsJson", it) }
            rawBookingProposalsJson?.let { put("rawBookingProposalsJson", it) }
            
            put("zahlungsstatus", zahlungsstatus ?: JSONObject.NULL)
            put("zahlungsdatum", zahlungsdatum ?: JSONObject.NULL)
            put("zahlungsreferenz", zahlungsreferenz ?: JSONObject.NULL)
            put("zahlungsart", zahlungsart)
            put("zahlungsartQuelle", zahlungsartQuelle)
            put("zahlungsartConfidence", zahlungsartConfidence)
            
            put("notizSteuerberater", notizSteuerberater ?: JSONObject.NULL)
            put("pruefstatus", pruefstatus ?: JSONObject.NULL)
            put("freigabestatus", freigabestatus ?: JSONObject.NULL)
            put("exportstatus", exportstatus ?: JSONObject.NULL)
            
            val expIdsArray = JSONArray()
            for (expId in exportIds) {
                expIdsArray.put(expId)
            }
            put("exportIds", expIdsArray)
            
            if (aiAnalysis != null) {
                put("aiAnalysis", JSONObject().apply {
                    put("ocrRawText", aiAnalysis.ocrRawText ?: JSONObject.NULL)
                    put("extractedPdfText", aiAnalysis.extractedPdfText ?: JSONObject.NULL)
                    put("modelName", aiAnalysis.modelName ?: JSONObject.NULL)
                    put("analyzedAt", aiAnalysis.analyzedAt ?: JSONObject.NULL)
                    val fieldsObj = JSONObject()
                    for ((k, v) in aiAnalysis.fields) {
                        fieldsObj.put(k, JSONObject().apply {
                            put("rawValue", v.rawValue ?: JSONObject.NULL)
                            put("normalizedValue", v.normalizedValue ?: JSONObject.NULL)
                            put("confidence", v.confidence ?: JSONObject.NULL)
                            put("source", v.source ?: JSONObject.NULL)
                            put("confirmed", v.confirmed)
                        })
                    }
                    put("fields", fieldsObj)
                })
            } else {
                put("aiAnalysis", JSONObject.NULL)
            }
            
            val analArray = JSONArray()
            for (anal in analysisRecords) {
                analArray.put(JSONObject().apply {
                    put("id", anal.id)
                    put("receiptInternalId", anal.receiptInternalId)
                    put("modelName", anal.modelName ?: JSONObject.NULL)
                    put("parserVersion", anal.parserVersion ?: JSONObject.NULL)
                    put("promptVersion", anal.promptVersion ?: JSONObject.NULL)
                    put("extractedPdfText", anal.extractedPdfText ?: JSONObject.NULL)
                    put("ocrRawText", anal.ocrRawText ?: JSONObject.NULL)
                    
                    val fieldsObj = JSONObject()
                    for ((k, v) in anal.fields) {
                        fieldsObj.put(k, JSONObject().apply {
                            put("rawValue", v.rawValue ?: JSONObject.NULL)
                            put("normalizedValue", v.normalizedValue ?: JSONObject.NULL)
                            put("confidence", v.confidence ?: JSONObject.NULL)
                            put("source", v.source ?: JSONObject.NULL)
                            put("confirmed", v.confirmed)
                        })
                    }
                    put("fields", fieldsObj)
                    put("analyzedAt", anal.analyzedAt)
                })
            }
            put("analysisRecords", analArray)
            
            put("createdAt", createdAt)
            put("updatedAt", updatedAt)
            put("lastSyncedAt", lastSyncedAt ?: JSONObject.NULL)
        }.toString(4)
    }

    fun parsePersistedReceipt(jsonStr: String): PersistedReceipt {
        val json = JSONObject(jsonStr)
        val receiptSchema = json.backupInt("schemaVersion", 1)
        require(receiptSchema in 1..2) { "Diese Belegsicherung benötigt eine neuere App-Version." }
        if (receiptSchema >= 2) {
            listOf("receiptId", "propertyId", "unitId", "exportlaufId", "kontoNr", "isEigenleistungSanierung", "uhrzeit", "mieter")
                .forEach { require(json.has(it) && !json.isNull(it)) { "Belegsicherung ist unvollständig. Bitte prüfen." } }
        }

        
        val docsList = mutableListOf<ReceiptDocumentReference>()
        val docsArr = if (json.has("documents")) json.getJSONArray("documents") else JSONArray()
        for (i in 0 until docsArr.length()) {
            val d = docsArr.getJSONObject(i)
            docsList.add(
                ReceiptDocumentReference(
                    id = d.getString("id"),
                    receiptInternalId = d.getString("receiptInternalId"),
                    driveFileId = d.getString("driveFileId"),
                    driveFolderId = if (d.isNull("driveFolderId")) null else d.getString("driveFolderId"),
                    filename = d.getString("filename"),
                    mimeType = d.getString("mimeType"),
                    sizeBytes = if (d.isNull("sizeBytes") || !d.has("sizeBytes")) null else d.getLong("sizeBytes"),
                    role = d.getString("role"),
                    createdAt = d.getString("createdAt")
                )
            )
        }
        
        val posList = mutableListOf<PersistedReceiptItem>()
        val posArr = if (json.has("positionen")) json.getJSONArray("positionen") else JSONArray()
        for (i in 0 until posArr.length()) {
            val p = posArr.getJSONObject(i)
            posList.add(
                PersistedReceiptItem(
                    id = p.getString("id"),
                    bezeichnung = p.getString("bezeichnung"),
                    menge = p.backupDouble("menge", 1.0),
                    einzelpreisCent = p.backupLong("einzelpreisCent"),
                    gesamtpreisCent = p.backupLong("gesamtpreisCent"),
                    hauptkategorie = p.getString("hauptkategorie"),
                    unterkategorie = p.getString("unterkategorie"),
                    wohneinheit = p.optString("wohneinheit", ""),
                    massnahme = p.optString("massnahme", ""),
                    konto = p.getString("konto"),
                    gegenkonto = p.optString("gegenkonto", ""),
                    buSchluessel = p.optString("buSchluessel", ""),
                    steuersatz = p.backupDouble("steuersatz", 19.0),
                    privatanteilProzent = p.backupDouble("privatanteilProzent", 0.0),
                    zuordnungsstatus = p.optString("zuordnungsstatus", "ZUGEORDNET")
                )
            )
        }

        val allocationsList = mutableListOf<PersistedAllocation>()
        val allocationsArr = json.optJSONArray("allocations") ?: JSONArray()
        for (i in 0 until allocationsArr.length()) {
            val allocation = allocationsArr.getJSONObject(i)
            allocationsList.add(
                PersistedAllocation(
                    id = allocation.optString("id", ""),
                    description = allocation.optString("description", ""),
                    percent = allocation.optDouble("percent", 0.0),
                    amountCent = allocation.optLong("amountCent", 0L)
                )
            )
        }

        val proposalsList = mutableListOf<PersistedBookingProposal>()
        val proposalsArr = json.optJSONArray("bookingProposals") ?: JSONArray()
        for (i in 0 until proposalsArr.length()) {
            val proposal = proposalsArr.getJSONObject(i)
            proposalsList.add(
                PersistedBookingProposal(
                    id = proposal.optString("id", ""),
                    konto = proposal.optString("konto", ""),
                    gegenkonto = proposal.optString("gegenkonto", ""),
                    betragCent = proposal.optLong("betragCent", 0L),
                    buSchluessel = proposal.optString("buSchluessel", "")
                )
            )
        }

        val rawAllocations = if (json.has("rawAllocationsJson") && !json.isNull("rawAllocationsJson")) json.getString("rawAllocationsJson") else null
        val rawProposals = if (json.has("rawBookingProposalsJson") && !json.isNull("rawBookingProposalsJson")) json.getString("rawBookingProposalsJson") else null
        require(rawAllocations == null || AccountingApprovalJson.decodeAllocations(rawAllocations) == allocationsList) {
            "Gesicherte Aufteilungen widersprechen ihrer gespeicherten Repräsentation."
        }
        require(rawProposals == null || AccountingApprovalJson.decodeBookingProposals(rawProposals) == proposalsList) {
            "Gesicherte Buchungsvorschläge widersprechen ihrer gespeicherten Repräsentation."
        }
        val exportIdsList = mutableListOf<String>()
        val exportIdsArr = json.optJSONArray("exportIds") ?: JSONArray()
        for (i in 0 until exportIdsArr.length()) {
            exportIdsArr.optString(i, "").takeIf(String::isNotBlank)?.let(exportIdsList::add)
        }

        val aiAnalysisObj = json.optJSONObject("aiAnalysis")
        val aiAnalysis = if (aiAnalysisObj != null) {
            val fieldsMap = mutableMapOf<String, PersistedAiField>()
            val fieldsObj = aiAnalysisObj.optJSONObject("fields")
            if (fieldsObj != null) {
                val keys = fieldsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val f = fieldsObj.getJSONObject(k)
                    fieldsMap[k] = PersistedAiField(
                        rawValue = if (f.isNull("rawValue")) null else f.optString("rawValue"),
                        normalizedValue = if (f.isNull("normalizedValue")) null else f.optString("normalizedValue"),
                        confidence = if (f.isNull("confidence") || !f.has("confidence")) null else f.optDouble("confidence"),
                        source = if (f.isNull("source")) null else f.optString("source"),
                        confirmed = f.optBoolean("confirmed", false)
                    )
                }
            }
            PersistedAiAnalysis(
                ocrRawText = if (aiAnalysisObj.isNull("ocrRawText")) null else aiAnalysisObj.optString("ocrRawText"),
                extractedPdfText = if (aiAnalysisObj.isNull("extractedPdfText")) null else aiAnalysisObj.optString("extractedPdfText"),
                modelName = if (aiAnalysisObj.isNull("modelName")) null else aiAnalysisObj.optString("modelName"),
                analyzedAt = if (aiAnalysisObj.isNull("analyzedAt")) null else aiAnalysisObj.optString("analyzedAt"),
                fields = fieldsMap
            )
        } else null
        
        return PersistedReceipt(
            filelessLogbookEvidence = FilelessLogbookContract.read(json),
            schemaVersion = receiptSchema,
            receiptId = if (!json.has("receiptId") || json.isNull("receiptId")) null else json.backupInt("receiptId").also { require(it > 0) },
            unitId = if (json.has("unitId")) json.getString("unitId") else "",
            exportlaufId = if (json.has("exportlaufId")) json.getString("exportlaufId") else "",
            kontoNr = if (!json.has("kontoNr") || json.isNull("kontoNr")) null else json.getString("kontoNr"),
            isEigenleistungSanierung = if (json.has("isEigenleistungSanierung")) json.getBoolean("isEigenleistungSanierung") else false,
            uhrzeit = if (json.has("uhrzeit")) json.getString("uhrzeit") else "",
            mieter = if (json.has("mieter")) json.getString("mieter") else "",
            deletionStatus = json.optString("deletionStatus", "ACTIVE"),
            deletedAt = if (!json.has("deletedAt") || json.isNull("deletedAt")) null else json.getString("deletedAt"),
            deletedBy = if (!json.has("deletedBy") || json.isNull("deletedBy")) null else json.getString("deletedBy"),
            deletionId = if (!json.has("deletionId") || json.isNull("deletionId")) null else json.getString("deletionId"),
            deletionReason = if (!json.has("deletionReason") || json.isNull("deletionReason")) null else json.getString("deletionReason"),
            revision = json.optLong("revision", 1L),
            internalId = json.getString("internalId"),
            displayId = if (json.isNull("displayId")) null else json.getString("displayId"),
            documents = docsList,
            originalDocuments = ReceiptOriginalChain.parseMetadata(if (json.has("originalDocuments")) json.getJSONArray("originalDocuments") else JSONArray(),
                json.getString("internalId"), json.optString("propertyId", StableDocumentIdentity.LEGACY_PROPERTY_ID)),
            metadataFileId = json.optString("metadataFileId", ""),
            driveFileId = json.optString("driveFileId", ""),
            driveFolderId = if (json.isNull("driveFolderId")) null else json.optString("driveFolderId", null),
            filename = json.optString("filename", ""),
            mimeType = json.optString("mimeType", ""),
            aussteller = if (json.isNull("aussteller")) null else json.getString("aussteller"),
            rechnungsnummer = if (json.isNull("rechnungsnummer")) null else json.getString("rechnungsnummer"),
            beschreibung = if (!json.has("beschreibung") || json.isNull("beschreibung")) null else json.optString("beschreibung"),
            datum = if (json.isNull("datum")) null else json.getString("datum"),
            leistungsdatum = if (json.isNull("leistungsdatum")) null else json.getString("leistungsdatum"),
            leistungszeitraumVon = if (json.isNull("leistungszeitraumVon")) null else json.getString("leistungszeitraumVon"),
            leistungszeitraumBis = if (json.isNull("leistungszeitraumBis")) null else json.getString("leistungszeitraumBis"),
            nettobetragCent = if (json.isNull("nettobetragCent") || !json.has("nettobetragCent")) null else json.backupLong("nettobetragCent"),
            steuerbetragCent = if (json.isNull("steuerbetragCent") || !json.has("steuerbetragCent")) null else json.backupLong("steuerbetragCent"),
            bruttobetragCent = if (json.isNull("bruttobetragCent") || !json.has("bruttobetragCent")) null else json.backupLong("bruttobetragCent"),
            waehrung = json.optString("waehrung", "EUR"),
            hauptkategorie = if (json.isNull("hauptkategorie")) null else json.getString("hauptkategorie"),
            unterkategorie = if (json.isNull("unterkategorie")) null else json.getString("unterkategorie"),
            wohneinheit = if (json.isNull("wohneinheit")) null else json.getString("wohneinheit"),
            propertyId = (if (json.has("propertyId")) json.getString("propertyId") else StableDocumentIdentity.LEGACY_PROPERTY_ID).also { require(it.isNotBlank()) },
            massnahme = if (json.isNull("massnahme")) null else json.getString("massnahme"),
            positionen = posList,
            allocations = allocationsList,
            bookingProposals = proposalsList,
            zahlungsstatus = if (json.isNull("zahlungsstatus")) null else json.getString("zahlungsstatus"),
            zahlungsdatum = if (json.isNull("zahlungsdatum")) null else json.getString("zahlungsdatum"),
            zahlungsreferenz = if (json.isNull("zahlungsreferenz")) null else json.getString("zahlungsreferenz"),
            zahlungsart = json.optString("zahlungsart", "Unbekannt"),
            zahlungsartQuelle = json.optString("zahlungsartQuelle", "UNBEKANNT"),
            zahlungsartConfidence = json.optDouble("zahlungsartConfidence", 0.0),
            notizSteuerberater = if (json.isNull("notizSteuerberater")) null else json.optString("notizSteuerberater"),
            pruefstatus = if (json.isNull("pruefstatus")) null else json.getString("pruefstatus"),
            freigabestatus = if (json.isNull("freigabestatus")) null else json.optString("freigabestatus"),
            exportstatus = if (json.isNull("exportstatus")) null else json.getString("exportstatus"),
            exportIds = exportIdsList,
            aiAnalysis = aiAnalysis,
            createdAt = json.getString("createdAt"),
            updatedAt = json.getString("updatedAt"),
            lastSyncedAt = if (json.isNull("lastSyncedAt")) null else json.getString("lastSyncedAt"),
            rawAllocationsJson = rawAllocations,
            rawBookingProposalsJson = rawProposals
        ).also { FilelessLogbookContract.validateMetadata(it) }
    }

    fun PersistedReceipt.toLocalReceipt(metadataFileId: String?): Receipt {
        val convertedPos = positionen.map { p ->
            ReceiptItem(
                bezeichnung = p.bezeichnung,
                menge = p.menge,
                einzelpreis = p.einzelpreisCent.toEuro(),
                gesamtpreis = p.gesamtpreisCent.toEuro(),
                hauptkategorie = p.hauptkategorie,
                unterkategorie = p.unterkategorie,
                wohneinheit = p.wohneinheit,
                massnahme = p.massnahme,
                kontoNr = p.konto,
                buSchluessel = p.buSchluessel,
                steuersatz = p.steuersatz,
                privatanteilProzent = p.privatanteilProzent
            )
        }
        val posJsonStr = ReceiptItemConverter.toJson(convertedPos)
        val mainDoc = documents.find { it.role == "MAIN_RECEIPT" }
        
        return Receipt(
            id = receiptId ?: 0,
            unitId = unitId,
            deletionStatus = deletionStatus, deletedAt = deletedAt, deletedBy = deletedBy,
            deletionId = deletionId, deletionReason = deletionReason,
            aussteller = aussteller ?: "",
            datum = datum ?: "",
            uhrzeit = uhrzeit,
            bruttobetrag = (bruttobetragCent ?: 0L).toEuro(),
            hauptkategorie = hauptkategorie ?: "",
            unterkategorie = unterkategorie ?: "",
            kontoNr = kontoNr ?: positionen.firstOrNull()?.konto.orEmpty(),
            beschreibung = beschreibung ?: "",
            isEigenleistungSanierung = isEigenleistungSanierung,
            imageUrl = mainDoc?.filename ?: "",
            wohneinheit = wohneinheit ?: "",
            propertyId = propertyId,
            mieter = mieter,
            zahlungsart = zahlungsart,
            zahlungsartQuelle = zahlungsartQuelle,
            zahlungsartConfidence = zahlungsartConfidence,
            isArchivedToDrive = true,
            positionenJson = posJsonStr,
            allocationsJson = rawAllocationsJson ?: AccountingApprovalJson.encodeAllocations(allocations),
            bookingProposalsJson = rawBookingProposalsJson ?: AccountingApprovalJson.encodeBookingProposals(bookingProposals),
            freigabestatus = freigabestatus ?: "OFFEN",
            exportStatus = exportstatus ?: "EXPORTBEREIT",
            pruefstatus = pruefstatus ?: "GEPRUEFT",
            exportlaufId = exportlaufId,
            
            internalId = internalId,
            displayId = displayId,
            driveFileId = mainDoc?.driveFileId ?: driveFileId.takeIf(String::isNotBlank),
            driveFolderId = mainDoc?.driveFolderId ?: driveFolderId,
            driveMetadataFileId = metadataFileId,
            storedFilename = mainDoc?.filename ?: filename.takeIf(String::isNotBlank),
            originalMimeType = mainDoc?.mimeType ?: mimeType.takeIf(String::isNotBlank),
            fileSizeBytes = mainDoc?.sizeBytes,
            syncStatus = "SYNCED",
            syncError = null,
            lastSyncedAt = lastSyncedAt,
            driveRevision = revision
        )
    }

    fun normalizePathSegment(segment: String): String {
        return segment.trim().lowercase()
            .replace("[^a-z0-9_-]".toRegex(), "-")
            .replace("-+".toRegex(), "-")
            .trim('-')
    }

    suspend fun getReceiptTargetFolderId(
        accessToken: String,
        rootFolderId: String,
        receipt: Receipt,
        systemFolderId: String? = null,
        context: Context? = null,
        propertyMetadata: PropertyMetadata? = null
    ): String {
        val property = propertyMetadata
            ?: localRepository.getPropertyByPropertyId(receipt.propertyId)
            ?: localRepository.getPropertyMetadata()
            ?: PropertyMetadata()
        val route = DocumentDrivePathResolver.route(
            propertyId = property.propertyId,
            propertyName = property.name,
            propertyAddress = property.adresse,
            type = ManagedDocumentType.RECHNUNG,
            documentDate = receipt.datum
        )
        var parent = rootFolderId
        route.segments.forEachIndexed { index, segment ->
            parent = GoogleDriveClient.getOrCreateFolder(
                accessToken = accessToken,
                folderName = segment,
                parentId = parent,
                canonicalPathKey = if (index == 0) "documents/${property.propertyId}/root"
                    else "documents/${property.propertyId}/${route.segments.drop(1).take(index).joinToString("/") { normalizePathSegment(it) }}",
                systemFolderId = systemFolderId,
                context = context
            ) ?: parent
        }
        return parent
    }

    suspend fun saveDriveAppConfig(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        return try {
            val appConfigFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "appConfig")
            val jsonStr = config.toJson()
            if (appConfigFile != null) {
                GoogleDriveClient.updateJson(accessToken, appConfigFile.id, jsonStr).success
            } else {
                GoogleDriveClient.uploadJson(
                    accessToken = accessToken,
                    folderId = config.systemFolderId,
                    filename = "app-config.json",
                    json = jsonStr,
                    appProperties = mapOf(
                        "appName" to DriveEnvironment.appIdentifier,
                        "entityType" to "appConfig",
                        "schemaVersion" to "1"
                    )
                ).success
            }
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error saving DriveAppConfig")
            false
        }
      }
    }

    fun upsertReceiptIndexEntry(
        entries: List<ReceiptIndexEntry>,
        newEntry: ReceiptIndexEntry
    ): List<ReceiptIndexEntry> {
        val existingIndex = entries.indexOfFirst {
            it.internalId == newEntry.internalId ||
            (newEntry.mainDriveFileId.isNotBlank() && it.mainDriveFileId == newEntry.mainDriveFileId) ||
            (newEntry.metadataFileId.isNotBlank() && it.metadataFileId == newEntry.metadataFileId)
        }

        return if (existingIndex >= 0) {
            entries.toMutableList().apply {
                this[existingIndex] = newEntry
            }
        } else {
            entries + newEntry
        }
    }

    /**
     * Legacy compatibility hook. This method is intentionally read-only.
     * Duplicate cleanup must only happen through the explicit preview and confirmation flow.
     */
    suspend fun sanitizeIndexEntries(
        entries: List<ReceiptIndexEntry>,
        accessToken: String? = null
    ): List<ReceiptIndexEntry> {
        if (!accessToken.isNullOrBlank()) {
            DiagnosticLog.i(TAG, "Read-only index inspection: automatic cleanup is disabled (")
        }
        return entries.toList()
    }

    fun validateIndex(entries: List<ReceiptIndexEntry>): IndexValidationResult {
        val internalIds = mutableSetOf<String>()
        val metadataFileIds = mutableSetOf<String>()
        val mainDriveFileIds = mutableSetOf<String>()
        val filelessTripIds = mutableSetOf<Long>()
        val displayIdToInternalId = mutableMapOf<String, String>()

        for (entry in entries) {
            if (entry.filelessLogbookEvidence != null) {
                if (!FilelessLogbookContract.validIndex(entry) ||
                    !filelessTripIds.add(FilelessLogbookContract.decode(entry.filelessLogbookEvidence).tripId)) {
                    return IndexValidationResult(false, "Ungültiger oder mehrfach belegter Fahrtnachweis im Index.")
                }
            }
            if (entry.internalId.isBlank()) {
                return IndexValidationResult(false, "Indexeintrag ohne internalId gefunden.")
            }
            if (!internalIds.add(entry.internalId)) {
                return IndexValidationResult(false, "Doppelte internalId im Index: ${entry.internalId}")
            }

            if (entry.metadataFileId.isBlank()) {
                return IndexValidationResult(false, "Indexeintrag ohne metadataFileId (internalId=${entry.internalId})")
            }
            if (!metadataFileIds.add(entry.metadataFileId)) {
                return IndexValidationResult(false, "Doppelte metadataFileId im Index: ${entry.metadataFileId}")
            }

            if (entry.mainDriveFileId.isBlank() && !FilelessLogbookContract.validIndex(entry)) {
                return IndexValidationResult(false, "Indexeintrag ohne mainDriveFileId (internalId=${entry.internalId})")
            }
            if (entry.mainDriveFileId.isNotBlank() && !mainDriveFileIds.add(entry.mainDriveFileId)) {
                return IndexValidationResult(false, "Doppelte mainDriveFileId im Index: ${entry.mainDriveFileId}")
            }

            val displayId = entry.displayId
            if (!displayId.isNullOrBlank()) {
                val existingInternalId = displayIdToInternalId[displayId]
                if (existingInternalId != null && existingInternalId != entry.internalId) {
                    return IndexValidationResult(false, "Doppelte displayId '$displayId' für unterschiedliche internalIds ($existingInternalId vs ${entry.internalId})")
                }
                displayIdToInternalId[displayId] = entry.internalId
            }
        }

        return IndexValidationResult(true)
    }

    suspend fun updateReceiptIndexInDrive(
        accessToken: String,
        config: DriveAppConfig,
        newEntry: ReceiptIndexEntry
    ): Boolean = receiptIndexMutex.withLock {
      OfflineBackupCoordinator.shared.beginWrite().use {
        try {
            val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex", failOnError = true)
            var indexEntries = mutableListOf<ReceiptIndexEntry>()
            var indexSource: com.example.api.DriveJsonSnapshot? = null
            
            if (indexFile != null) {
                try {
                    indexSource = GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, indexFile.id)
                    val jsonStr = indexSource.read.json
                    val root = JSONObject(jsonStr)
                    val array = root.getJSONArray("entries")
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        indexEntries.add(
                            ReceiptIndexEntry(
                                internalId = obj.getString("internalId"),
                                displayId = if (obj.isNull("displayId")) null else obj.getString("displayId"),
                                metadataFileId = obj.getString("metadataFileId"),
                                mainDriveFileId = obj.getString("mainDriveFileId"),
                            filelessLogbookEvidence = FilelessLogbookContract.read(obj),
                                aussteller = if (obj.isNull("aussteller")) null else obj.getString("aussteller"),
                                rechnungsnummer = if (obj.isNull("rechnungsnummer")) null else obj.getString("rechnungsnummer"),
                                datum = if (obj.isNull("datum")) null else obj.getString("datum"),
                                bruttobetragCent = if (obj.isNull("bruttobetragCent") || !obj.has("bruttobetragCent")) null else obj.getLong("bruttobetragCent"),
                                hauptkategorie = if (obj.isNull("hauptkategorie")) null else obj.getString("hauptkategorie"),
                                unterkategorie = if (obj.isNull("unterkategorie")) null else obj.getString("unterkategorie"),
                                wohneinheit = if (obj.isNull("wohneinheit")) null else obj.getString("wohneinheit"),
                                massnahme = if (obj.isNull("massnahme")) null else obj.getString("massnahme"),
                                pruefstatus = if (obj.isNull("pruefstatus")) null else obj.getString("pruefstatus"),
                                freigabestatus = if (obj.isNull("freigabestatus")) null else obj.getString("freigabestatus"),
                                exportstatus = if (obj.isNull("exportstatus")) null else obj.getString("exportstatus"),
                                syncStatus = obj.optString("syncStatus", "SYNCED"),
                                updatedAt = obj.optString("updatedAt", "")
                            )
                        )
                    }
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    DiagnosticLog.e(TAG, "Existing receipt index could not be read; refusing to overwrite it")
                    return@withLock false
                }
            }

            // 1. Run the read-only compatibility inspection
            indexEntries = sanitizeIndexEntries(indexEntries, accessToken).toMutableList()

            // 2. Validate index before upsert
            val preValidation = validateIndex(indexEntries)
            if (!preValidation.isValid) {
                DiagnosticLog.e(TAG, "Index validation failed before upsert")
                return@withLock false
            }

            // 3. Upsert entry using strict uniqueness rules
            indexEntries = upsertReceiptIndexEntry(indexEntries, newEntry).toMutableList()

            // 4. Validate index after upsert
            val postValidation = validateIndex(indexEntries)
            if (!postValidation.isValid) {
                DiagnosticLog.e(TAG, "Index validation failed after upsert")
                return@withLock false
            }

            val entriesArray = JSONArray()
            val originalRoot = indexSource?.let { JSONObject(it.read.json) } ?: JSONObject()
            val originalRows = originalRoot.optJSONArray("entries") ?: JSONArray()
            val originalById = (0 until originalRows.length()).map { originalRows.getJSONObject(it) }
                .groupBy { it.getString("internalId") }
            require(originalById.values.all { it.size == 1 })
            for (entry in indexEntries) {
                val previous = originalById[entry.internalId]?.single()
                if (previous != null && entry.internalId != newEntry.internalId) {
                    entriesArray.put(JSONObject(previous.toString()))
                    continue
                }
                entriesArray.put((previous?.let { JSONObject(it.toString()) } ?: JSONObject()).apply {
                    put("internalId", entry.internalId)
                    put("displayId", entry.displayId ?: JSONObject.NULL)
                    put("metadataFileId", entry.metadataFileId)
                    put("mainDriveFileId", entry.mainDriveFileId)
                    entry.filelessLogbookEvidence?.let { put("filelessLogbookEvidence", JSONObject(it)) }
                    put("aussteller", entry.aussteller ?: JSONObject.NULL)
                    put("rechnungsnummer", entry.rechnungsnummer ?: JSONObject.NULL)
                    put("datum", entry.datum ?: JSONObject.NULL)
                    put("bruttobetragCent", entry.bruttobetragCent ?: JSONObject.NULL)
                    put("hauptkategorie", entry.hauptkategorie ?: JSONObject.NULL)
                    put("unterkategorie", entry.unterkategorie ?: JSONObject.NULL)
                    put("wohneinheit", entry.wohneinheit ?: JSONObject.NULL)
                    put("massnahme", entry.massnahme ?: JSONObject.NULL)
                    put("pruefstatus", entry.pruefstatus ?: JSONObject.NULL)
                    put("freigabestatus", entry.freigabestatus ?: JSONObject.NULL)
                    put("exportstatus", entry.exportstatus ?: JSONObject.NULL)
                    put("syncStatus", entry.syncStatus)
                    put("updatedAt", entry.updatedAt)
                })
            }
            val indexJson = originalRoot.apply {
                put("version", 1)
                put("entries", entriesArray)
            }.toString(4)

            val uploadRes = if (indexFile != null) {
                GoogleDriveClient.updateSyncJson(accessToken, indexFile.id, indexJson, requireNotNull(indexSource))
            } else uploadOrUpdateJson(accessToken, config.systemFolderId, "receiptIndex", "receipt-index.json", indexJson)
            uploadRes.success
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            com.example.api.DriveSyncTrace.failure(e)
            DiagnosticLog.e(TAG, "Exception during index update")
            false
        }
      }
    }

    private fun getSha256(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(it) }
    }

    private fun checkMagicBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val isPdf = bytes[0] == 0x25.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x44.toByte() && bytes[3] == 0x46.toByte()
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val isJpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        val isWebp = bytes.size >= 12 && bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte()
        return isPdf || isPng || isJpg || isWebp
    }

    internal suspend fun syncReceiptOriginalAttachments(accessToken: String, config: DriveAppConfig, receipt: Receipt): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val documents = ReceiptOriginalChain.ordered(localRepository.getAllManagedDocuments().filter { it.receiptInternalId == receipt.internalId })
        val primaryId = StableDocumentIdentity.receiptDocumentId(receipt.internalId)
        for (document in documents.filter { it.documentId != primaryId }) {
            if (!syncManagedDocumentToDrive(accessToken, config, document.documentId)) return false
            val synced = localRepository.getManagedDocument(document.documentId) ?: return false
            val fileId = synced.driveFileId ?: return false
            localRepository.insertDocument(ReceiptDocumentReference(
                id = synced.documentId, receiptInternalId = receipt.internalId, driveFileId = fileId,
                driveFolderId = synced.driveFolderId, filename = synced.storedFilename,
                mimeType = synced.mimeType, sizeBytes = synced.fileSizeBytes,
                role = ReceiptDocumentRole.ATTACHMENT.name, createdAt = synced.createdAt
            ))
        }
        return documents.size >= com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).filter { it.isNotBlank() }.distinct().size
      }
    }

    private suspend fun filelessEvidenceFor(receipt: Receipt): String? {
        if (receipt.imageUrl.isNotBlank() || !receipt.driveFileId.isNullOrBlank()) return null
        if (localRepository.getDocumentsForReceipt(receipt.internalId).isNotEmpty()) return null
        if (localRepository.getAllManagedDocuments().any { it.receiptInternalId == receipt.internalId &&
                (it.fileSizeBytes > 0 || it.sha256.isNotBlank() || !it.driveFileId.isNullOrBlank() || it.localUri.isNotBlank()) }) return null
        val db = AppDatabase.getDatabase(context, CoroutineScope(Dispatchers.IO))
        val trip = db.logbookDao().getAllTrips().singleOrNull { it.expenseReceiptId == receipt.id } ?: return null
        return FilelessLogbookContract.create(receipt, trip)
    }

    private suspend fun syncFilelessReceipt(token: String, config: DriveAppConfig, receipt: Receipt, proof: String): Boolean {
        val metadataId = upsertReceiptMetadata(token, config, receipt) ?: throw IOException("Fahrtbeleg-Metadaten konnten nicht gesichert werden.")
        val persisted = parsePersistedReceipt(managedDocumentDriveGateway.downloadJson(token, metadataId))
        require(persisted.filelessLogbookEvidence == proof) { "Fahrtnachweis wurde nicht vollständig gesichert." }
        val entry = receiptIndexEntry(persisted, metadataId, "")
        require(com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.RECEIPT_INDEX, receipt.internalId,
            outcome = { ok: Boolean -> if (ok) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }) {
            updateReceiptIndexInDrive(token, config, entry)
        }) { "Fahrtbeleg-Index konnte nicht gesichert werden." }
        val latest = localRepository.getReceiptByInternalId(receipt.internalId) ?: throw IOException("Lokaler Fahrtbeleg fehlt.")
        localRepository.updateDriveSyncFields(latest.copy(syncStatus = "SYNCED", syncError = null, driveMetadataFileId = metadataId,
            driveRevision = persisted.revision, lastSyncedAt = persisted.lastSyncedAt, isArchivedToDrive = true))
        DrivePendingWrites(context).completedReceiptIndex(metadataId)
        return true
    }

    private fun receiptIndexEntry(persistedReceipt: PersistedReceipt, metadataId: String, mainId: String): ReceiptIndexEntry = ReceiptIndexEntry(
                filelessLogbookEvidence = persistedReceipt.filelessLogbookEvidence,
                internalId = persistedReceipt.internalId,
                displayId = persistedReceipt.displayId,
                metadataFileId = metadataId,
                mainDriveFileId = mainId,
                aussteller = persistedReceipt.aussteller,
                rechnungsnummer = persistedReceipt.rechnungsnummer,
                datum = persistedReceipt.datum,
                bruttobetragCent = persistedReceipt.bruttobetragCent,
                hauptkategorie = persistedReceipt.hauptkategorie,
                unterkategorie = persistedReceipt.unterkategorie,
                wohneinheit = persistedReceipt.wohneinheit,
                massnahme = persistedReceipt.massnahme,
                pruefstatus = persistedReceipt.pruefstatus,
                freigabestatus = persistedReceipt.freigabestatus,
                exportstatus = persistedReceipt.exportstatus,
                syncStatus = "SYNCED",
                updatedAt = persistedReceipt.updatedAt
            )

    /** A readable complete active index is required before the first backup write. Historical
     * DELETED entries and unavailable supplemental originals remain untouched. */
    suspend fun validateSynchronizationInventory(token: String, config: DriveAppConfig, local: List<Receipt>) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val indexFile = GoogleDriveClient.findFileByAppProperty(token, config.systemFolderId, "receiptIndex", failOnError = true)
        val entries = if (indexFile == null) pendingInitialReceiptEntries(token, config, local)
        else JSONObject(GoogleDriveClient.downloadSyncJsonSnapshot(token, indexFile.id).read.json).getJSONArray("entries")
        val seen = hashSetOf<String>()
        val seenMetadata = hashSetOf<String>()
        val seenOriginals = hashSetOf<String>()
        val indexEvidence = mutableMapOf<String, String?>()
        val localById = local.associateBy { it.internalId }
        if (local.filter { it.internalId.isNotBlank() }.groupBy { it.internalId }.any { it.value.size > 1 })
            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.DUPLICATE_LOCAL_ID)
        val localOriginals = localRepository.getAllManagedDocuments().groupBy { it.receiptInternalId }
        val baselines = java.util.concurrent.ConcurrentLinkedQueue<Pair<ManagedDocument, String>>()
        val checks = mutableListOf<Triple<String, String, Receipt>>()
        for (i in 0 until entries.length()) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val entry = entries.getJSONObject(i)
            val id = entry.getString("internalId")
            require(id.isNotBlank() && seen.add(id)) { "Belegindex enthält mehrdeutige interne IDs" }
            if (entry.optString("syncStatus") == "DELETED") {
                if (localById[id]?.deletionStatus == "ACTIVE")
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.INDEX_DELETED_LOCAL_ACTIVE)
                continue
            }
            val row = localById[id] ?: throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.INDEX_RECEIPT_NOT_LOCAL)
            val metadataId = entry.getString("metadataFileId")
            val originalId = entry.getString("mainDriveFileId")
            if (!seenMetadata.add(metadataId) || (originalId.isNotBlank() && !seenOriginals.add(originalId)))
                throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
            if (row.driveMetadataFileId != metadataId || row.driveFileId.orEmpty() != originalId) {
                com.example.api.DriveSyncTrace.step<Nothing>(com.example.api.DriveSyncPhase.RECEIPT_INDEX, row.internalId) {
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.INDEX_BINDING_MISMATCH,
                        differentFields = buildList {
                            if (row.driveMetadataFileId != metadataId) add("driveMetadataFileId")
                            if (row.driveFileId.orEmpty() != originalId) add("driveFileId")
                        })
                }
            }
            indexEvidence[row.internalId] = FilelessLogbookContract.read(entry)
            if (indexEvidence[row.internalId] != null && originalId.isNotBlank())
                throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
            checks += Triple(metadataId, originalId, row)
        }
        // Distinct metadata GETs, before every write. Batches keep concurrency and cancellation
        // bounded; index mutation, folder creation and original uploads remain serial.
        coroutineScope {
            for (batch in checks.chunked(3)) batch.map { (metadataId, originalId, row) ->
                async(Dispatchers.IO) { com.example.api.DriveSyncTrace.inCurrentJob {
                com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.METADATA, row.internalId) {
                val metadata = GoogleDriveClient.downloadSyncJsonSnapshot(token, metadataId)
                if (metadata.read.unavailableOriginalIds.isNotEmpty())
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.HTTP, 404)
                val persisted = parsePersistedReceipt(metadata.read.json)
                if (persisted.internalId != row.internalId || persisted.driveFileId != originalId ||
                    (persisted.schemaVersion >= 2 && persisted.receiptId != row.id))
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.NAMESPACE)
                val comparedLocal = comparableReceipt(row, persisted.schemaVersion < 2)
                val comparedRemote = comparableReceipt(persisted.toLocalReceipt(metadataId), persisted.schemaVersion < 2)
                if (comparedLocal != comparedRemote && persisted.revision != row.driveRevision)
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.RECEIPT_REVISION_MISMATCH,
                        localRevision = row.driveRevision, driveRevision = persisted.revision,
                        differentFields = differingReceiptFieldNames(comparedLocal, comparedRemote))
                if (originalId.isBlank() && persisted.filelessLogbookEvidence == null)
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                FilelessLogbookContract.validateMetadata(persisted)
                if (indexEvidence[row.internalId] != persisted.filelessLogbookEvidence &&
                    !DrivePendingWrites(context).receiptIndexPending(metadataId))
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                if (persisted.filelessLogbookEvidence != null && filelessEvidenceFor(row) == null)
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                val expectedOriginals = persisted.originalDocuments.ifEmpty {
                    localOriginals[row.internalId].orEmpty().filter { it.driveFileId == originalId }
                }
                if (originalId.isNotBlank() && expectedOriginals.none { it.driveFileId == originalId })
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                for (document in expectedOriginals) {
                    val id = document.driveFileId?.takeIf(String::isNotBlank)
                        ?: throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                    val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(token, id)
                    val localDocument = localOriginals[row.internalId].orEmpty().singleOrNull { it.driveFileId == id }
                        ?: throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_REFERENCE_MISMATCH)
                    if (document.sha256.isBlank() || localDocument.sha256.isBlank()) {
                        // Cloud-only legacy originals are not new uploads. Never invent a historical hash.
                        // Permit only a strictly unchanged, reference-identical read-only no-op.
                        if (canSkipCloudOnlyLegacy(row, persisted, document, localDocument, fingerprint)) continue
                        val verified = proveMissingOriginalBaseline(token, row, persisted, document, localDocument, fingerprint)
                        if (localDocument.sha256.isBlank()) baselines.add(localDocument to verified.sha256)
                        GoogleDriveClient.markRecoveredOriginal(token, id)
                        GoogleDriveClient.rememberVerifiedOriginal(token, verified, verified.sha256)
                        rememberBackupOriginal(token, config, localDocument, verified)
                        continue
                    }
                    val hash = fingerprint.sha256.ifBlank { getSha256(GoogleDriveClient.downloadFileBytesChecked(token, id)) }
                    val pending = DrivePendingWrites(context).originalChange(config.rootFolderId, id)
                    val committedByThisApp = pending?.matches(document.sha256, hash) == true
                    if (fingerprint.size <= 0)
                        throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.ORIGINAL_SIZE_INVALID)
                    if (document.sha256.isBlank())
                        throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_MISSING)
                    if (!hash.equals(document.sha256, ignoreCase = true) && !committedByThisApp)
                        throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.ORIGINAL_CHECKSUM_MISMATCH)
                    GoogleDriveClient.rememberVerifiedOriginal(token, fingerprint, hash)
                    rememberBackupOriginal(token, config, localDocument, fingerprint.copy(sha256 = hash))
                }
                }
                } }
            }.awaitAll()
        }
        // No partial baseline adoption while another inventory task still has an unknown conflict.
        for ((document, hash) in baselines) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.METADATA, document.receiptInternalId) {
                if (!localRepository.adoptOriginalBaseline(document, hash))
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_RECEIPT_CHANGED)
            }
        }
      }
    }

    /** An absent first index is recoverable only for journal-proven, unfinished creations.
     * Unknown or previously completed cloud receipts still block before every write. */
    private suspend fun pendingInitialReceiptEntries(token: String, config: DriveAppConfig, local: List<Receipt>): JSONArray {
        fun invalid(): Nothing = throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
        val bound = local.filter { !it.driveMetadataFileId.isNullOrBlank() || !it.driveFileId.isNullOrBlank() }
        if (bound.isEmpty()) return JSONArray()
        val pending = DrivePendingWrites(context)
        for (row in bound) {
            if (row.isArchivedToDrive || !GoogleDriveClient.hasPendingReceiptOriginal(context, token, row)) invalid()
            val metadataId = row.driveMetadataFileId?.takeIf(String::isNotBlank)
            if (metadataId == null && row.driveRevision != null) invalid()
            if (metadataId != null && !pending.receiptIndexPending(metadataId)) invalid()
        }
        val allowed = bound.flatMap { listOfNotNull(it.driveFileId, it.driveMetadataFileId) }.toSet()
        val inventory = GoogleDriveClient.listAppTreeFiles(token, config.rootFolderId)
        if (inventory.size >= 10_000) invalid()
        val csvs = mapOf("Steuerassistent_Belege_Hauptbuch.csv" to GoogleDriveClient.ledgerCsv(local),
            "Steuerassistent_Wohneinheiten.csv" to GoogleDriveClient.unitsCsv(getWohneinheitenFromPrefs(localRepository.getPropertyMetadata())))
        for (file in inventory.filter { it.mimeType != "application/vnd.google-apps.folder" && it.id !in allowed }) {
            val tags = file.appProperties
            val csv = csvs[file.name]
            if (csv != null && GoogleDriveClient.hasPendingInitialCsv(context, token, config.rootFolderId, file, csv)) continue
            if (!tags["receiptInternalId"].isNullOrBlank() || tags["entityType"] in setOf("receiptMetadata", "receiptIndex") ||
                config.receiptsFolderId in file.parentIds || tags["entityType"].isNullOrBlank() ||
                tags["appName"] != DriveEnvironment.appIdentifier) invalid()
        }
        // Existing pending metadata uses the ordinary complete inventory checks below.
        // An original without metadata reaches the existing same-ID upload recovery path.
        return JSONArray().apply { bound.filter { !it.driveMetadataFileId.isNullOrBlank() }.forEach { row ->
            put(JSONObject().put("internalId", row.internalId).put("metadataFileId", row.driveMetadataFileId)
                .put("mainDriveFileId", row.driveFileId).put("syncStatus", "PENDING"))
        } }
    }

    /**
     * A cloud-only legacy file has no independent historical checksum. Its existing Drive
     * binding may be retained as-is, but its bytes must NEVER be uploaded, replaced,
     * certified as historically unchanged or adopted as a baseline on that basis.
     * A changed receipt/revision/reference cannot take this no-op path.
     */
    private suspend fun canSkipCloudOnlyLegacy(
        row: Receipt, saved: PersistedReceipt, expected: ManagedDocument,
        local: ManagedDocument, fingerprint: com.example.api.DriveOriginalFingerprint
    ): Boolean {
        if (expected.sha256.isNotBlank() || local.sha256.isNotBlank() || fingerprint.size <= 0) return false
        // Apply the complete reference check during inventory, before any backup writes.
        if (localRepository.getDocumentsForReceipt(row.internalId) != saved.documents) return false
        if (saved.revision != row.driveRevision ||
            comparableReceipt(row, saved.schemaVersion < 2) !=
                comparableReceipt(saved.toLocalReceipt(row.driveMetadataFileId), saved.schemaVersion < 2)) return false
        val reference = saved.documents.singleOrNull { it.driveFileId == fingerprint.fileId } ?: return false
        if (expected.documentId != local.documentId || expected.driveFileId != local.driveFileId ||
            expected.driveFolderId != local.driveFolderId || reference.driveFolderId != local.driveFolderId ||
            reference.filename != local.storedFilename || reference.mimeType != local.mimeType ||
            reference.sizeBytes != fingerprint.size || local.fileSizeBytes != fingerprint.size ||
            local.driveFolderId.isNullOrBlank()) return false
        // Never silently ignore an independent local original: it might contain real changes.
        val paths = (if (fingerprint.fileId == row.driveFileId)
            ReceiptOriginalChain.paths(row.imageUrl) else emptyList()) + local.localUri
        for (path in paths.filter(String::isNotBlank).distinct()) {
            val readable = try {
                if (path.startsWith("content://") || path.startsWith("file://"))
                    context.contentResolver.openInputStream(android.net.Uri.parse(path))?.use { it.read() != -1 } == true
                else LocalOriginalPath.resolve(context, path).takeIf { it.isFile }?.inputStream()?.use { it.read() != -1 } == true
            } catch (_: java.io.IOException) { false } catch (_: SecurityException) { false }
              catch (_: IllegalArgumentException) { false }
            if (readable) return false
        }
        return true
    }

    /** Recheck metadata/index on each run; do not reuse an unverified baseline across sessions. */
    private suspend fun skipUnchangedCloudOnlyLegacy(
        token: String, config: DriveAppConfig, row: Receipt
    ): Boolean {
        val originals = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == row.internalId }
        if (originals.isEmpty() || originals.any { it.sha256.isNotBlank() || it.driveFileId.isNullOrBlank() }) return false
        val metadataId = row.driveMetadataFileId?.takeIf(String::isNotBlank) ?: return false
        val metadata = GoogleDriveClient.downloadSyncJsonSnapshot(token, metadataId)
        if (metadata.read.unavailableOriginalIds.isNotEmpty()) return false
        val saved = parsePersistedReceipt(metadata.read.json)
        if (saved.internalId != row.internalId || saved.driveFileId != row.driveFileId ||
            (saved.schemaVersion >= 2 && saved.receiptId != row.id) ||
            saved.revision != row.driveRevision) return false
        if (localRepository.getDocumentsForReceipt(row.internalId) != saved.documents) return false
        // A second preflight proof ensures existing index references still point to these IDs.
        val indexFile = GoogleDriveClient.findFileByAppProperty(token, config.systemFolderId, "receiptIndex", failOnError = true)
            ?: return false
        val entries = JSONObject(GoogleDriveClient.downloadSyncJsonSnapshot(token, indexFile.id).read.json).getJSONArray("entries")
        val matches = (0 until entries.length()).map { entries.getJSONObject(it) }
            .filter { it.optString("internalId") == row.internalId && it.optString("syncStatus") != "DELETED" }
        if (matches.size != 1 || matches.single().optString("mainDriveFileId") != row.driveFileId ||
            matches.single().optString("metadataFileId") != metadataId) return false
        for (local in originals) {
            val id = requireNotNull(local.driveFileId)
            val expected = saved.originalDocuments.find { it.documentId == local.documentId }
                ?: local // Legacy metadata omitted originalDocuments; use only verified existing binding.
            val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(token, id)
            if (!canSkipCloudOnlyLegacy(row, saved, expected, local, fingerprint)) return false
        }
        // Check for concurrent local edits after remote reads, before declaring a no-op.
        val current = localRepository.getReceiptById(row.id) ?: return false
        if (current != row || localRepository.getAllManagedDocuments()
                .filter { it.receiptInternalId == row.internalId } != originals) return false
        return true
    }

    /** A missing local hash may be recovered only from a saved hash or matching independent bytes.
     * Cloud-only legacy references without either witness remain blocked; size/name are not identity. */
    private suspend fun proveMissingOriginalBaseline(token: String, row: Receipt, saved: PersistedReceipt,
        expected: ManagedDocument, local: ManagedDocument, before: com.example.api.DriveOriginalFingerprint
    ): com.example.api.DriveOriginalFingerprint {
        fun conflict(code: com.example.api.DriveSyncCheck): Nothing = throw com.example.api.DriveSyncConflict(code)
        val reference = saved.documents.singleOrNull { it.driveFileId == before.fileId }
        if (reference == null || expected.documentId != local.documentId || expected.driveFileId != local.driveFileId ||
            expected.driveFolderId != local.driveFolderId || reference.driveFolderId != local.driveFolderId ||
            reference.filename != local.storedFilename || reference.mimeType != local.mimeType ||
            reference.sizeBytes != before.size || local.fileSizeBytes != before.size ||
            local.driveFolderId.isNullOrBlank() || localRepository.getDocumentsForReceipt(row.internalId).none { it == reference } ||
            saved.revision != row.driveRevision || comparableReceipt(row, saved.schemaVersion < 2) !=
                comparableReceipt(saved.toLocalReceipt(row.driveMetadataFileId), saved.schemaVersion < 2))
            conflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_REFERENCE_MISMATCH)
        val paths = (if (before.fileId == row.driveFileId) ReceiptOriginalChain.paths(row.imageUrl).singleOrNull()?.let { listOf(it) }.orEmpty() else emptyList()) + local.localUri
        val localHashes = paths.filter(String::isNotBlank).distinct().mapNotNull { path ->
            try {
                val bytes = if (path.startsWith("content://") || path.startsWith("file://"))
                    context.contentResolver.openInputStream(android.net.Uri.parse(path))?.use { it.readBytes() }
                else LocalOriginalPath.resolve(context, path).takeIf { it.isFile }?.readBytes()
                bytes?.takeIf { it.isNotEmpty() }?.let { getSha256(it) }
            } catch (_: java.io.IOException) { null } catch (_: SecurityException) { null }
              catch (_: IllegalArgumentException) { null }
        }.distinct()
        val savedHash = expected.sha256.takeIf(String::isNotBlank) ?: local.sha256.takeIf(String::isNotBlank)
        if (savedHash == null && localHashes.isEmpty()) conflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_MISSING)
        val independent = savedHash ?: localHashes.singleOrNull()
            ?: conflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_CONTENT_MISMATCH)
        if (!independent.matches(Regex("[a-fA-F0-9]{64}")) || localHashes.any { !it.equals(independent, true) })
            conflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_CONTENT_MISMATCH)
        return GoogleDriveClient.verifyOriginalBaselineBytes(token, before, requireNotNull(local.driveFolderId),
            local.storedFilename, local.mimeType, independent)
    }

    /** Only compiled property names, never values; optional diagnostics cannot alter the guard. */
    private fun differingReceiptFieldNames(local: Receipt, remote: Receipt): List<String> = runCatching {
        Receipt::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .mapNotNull { field ->
                field.isAccessible = true
                field.name.takeIf { field.get(local) != field.get(remote) }
            }
    }.getOrDefault(emptyList())

    private fun comparableReceipt(row: Receipt, legacyNumericId: Boolean = false): Receipt = row.copy(
        id = if (legacyNumericId) 0 else row.id, imageUrl = "", isArchivedToDrive = false,
        driveFileId = row.driveFileId?.takeIf(String::isNotBlank), driveFolderId = row.driveFolderId?.takeIf(String::isNotBlank),
        driveMetadataFileId = row.driveMetadataFileId?.takeIf(String::isNotBlank), storedFilename = row.storedFilename?.takeIf(String::isNotBlank),
        originalMimeType = row.originalMimeType?.takeIf(String::isNotBlank), fileSizeBytes = row.fileSizeBytes?.takeIf { it > 0 },
        syncStatus = "", syncError = null, lastSyncedAt = null, driveRevision = null,
        positionenJson = ReceiptItemConverter.toJson(row.getPositionenList()))

    /** Reuse an owned, checksum-verified original even if its device cache was not restored.
     * No folder migration, substitute original, or empty-ID repair is performed here. */
    private suspend fun syncKnownReceipt(accessToken: String, config: DriveAppConfig, input: Receipt): Boolean? {
        // An unchanged cloud-only legacy original requires no media or metadata write.
        // Its historical content is NOT certified by this presence-only path.
        if (skipUnchangedCloudOnlyLegacy(accessToken, config, input)) return true
        var receipt = input
        val pending = DrivePendingWrites(context)
        val updates = mutableListOf<Triple<ManagedDocument, com.example.api.DriveOriginalFingerprint, ByteArray>>()
        val reconciled = mutableListOf<Pair<ManagedDocument, com.example.api.DriveOriginalFingerprint>>()
        val originalId = receipt.driveFileId?.takeIf(String::isNotBlank) ?: return null
        val metadataId = receipt.driveMetadataFileId?.takeIf(String::isNotBlank) ?: return null
        val read = GoogleDriveClient.withReadProofIfNeeded(accessToken) {
            com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.ORIGINAL, receipt.internalId) {
                val source = GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, metadataId)
                if (source.read.unavailableOriginalIds.isNotEmpty()) throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.HTTP, 404)
                val persisted = parsePersistedReceipt(source.read.json)
                if (persisted.internalId != receipt.internalId || persisted.driveFileId != originalId ||
                    (persisted.schemaVersion >= 2 && persisted.receiptId != receipt.id))
                    throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.NAMESPACE)
                val originals = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == receipt.internalId }
                for (document in originals) {
                    val id = document.driveFileId?.takeIf(String::isNotBlank)
                        ?: throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                    val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(accessToken, id)
                    val expected = persisted.originalDocuments.find { it.documentId == document.documentId }?.sha256.orEmpty().ifBlank { document.sha256 }
                    if (fingerprint.size <= 0 || expected.isBlank())
                        throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                    val actual = fingerprint.sha256.ifBlank {
                        val bytes = GoogleDriveClient.downloadFileBytesChecked(accessToken, id)
                        require(checkMagicBytes(bytes)) { "Originalformat nicht gültig" }
                        getSha256(bytes)
                    }
                    if (!expected.equals(actual, ignoreCase = true)) {
                        val known = pending.originalChange(config.rootFolderId, id)
                        if (known?.matches(expected, actual) != true)
                            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                        reconciled += document to fingerprint.copy(sha256 = actual)
                    }
                    val paths = if (id == originalId) listOfNotNull(ReceiptOriginalChain.paths(receipt.imageUrl).firstOrNull()) + document.localUri
                        else listOf(document.localUri)
                    val localBytes = paths.firstNotNullOfOrNull { path ->
                        runCatching {
                            if (path.startsWith("content://") || path.startsWith("file://"))
                                context.contentResolver.openInputStream(android.net.Uri.parse(path))?.use { it.readBytes() }
                            else LocalOriginalPath.resolve(context, path).takeIf { it.isFile }?.readBytes()
                        }.getOrNull()?.takeIf { it.isNotEmpty() }
                    }
                    if (localBytes != null && getSha256(localBytes) != actual) {
                        if (GoogleDriveClient.wasOriginalBaselineRecovered(accessToken, id))
                            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.ORIGINAL_BASELINE_CONTENT_MISMATCH)
                        require(checkMagicBytes(localBytes)) { "Lokales Originalformat nicht gültig" }
                        if (persisted.revision != receipt.driveRevision)
                            throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                        updates += Triple(document, fingerprint.copy(sha256 = actual), localBytes)
                    }
                }
                if (originals.none { it.driveFileId == originalId }) throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
                val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex", failOnError = true)
                val index = indexFile?.let { JSONObject(GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, it.id).read.json).getJSONArray("entries") }
                val matching = index?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("internalId") == receipt.internalId } }.orEmpty()
                if (matching.size > 1 || matching.any { it.optString("syncStatus") == "DELETED" ||
                        it.getString("mainDriveFileId") != originalId || it.getString("metadataFileId") != metadataId })
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                val metadataJson = JSONObject(source.read.json)
                val summaryFields = listOf("aussteller", "datum", "bruttobetragCent", "hauptkategorie", "unterkategorie",
                    "wohneinheit", "pruefstatus", "freigabestatus", "exportstatus")
                val staleSummary = matching.any { entry -> summaryFields.any { field ->
                    entry.has(field) && entry.opt(field).toString() != metadataJson.opt(field).toString()
                } }
                Triple(source, persisted, matching.isEmpty() || staleSummary || pending.receiptIndexPending(metadataId))
            }
        }
        val (source, persisted, missingIndexEntry) = read
        if (updates.isNotEmpty() || reconciled.isNotEmpty()) {
            val latest = localRepository.getReceiptById(receipt.id) ?: return false
            if (comparableReceipt(latest) != comparableReceipt(receipt) || latest.imageUrl != receipt.imageUrl)
                throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
            for ((document, fingerprint, bytes) in updates) {
                val fileId = requireNotNull(document.driveFileId)
                val old = pending.originalChange(config.rootFolderId, fileId)
                // Retain the metadata baseline across repeated interrupted media updates.
                pending.rememberBackupOriginalChange(config.rootFolderId, document,
                    fingerprint.sha256, fingerprint.size, getSha256(bytes), bytes.size.toLong())
                pending.rememberOriginalChange(config.rootFolderId, fileId,
                    old?.beforeSha256 ?: fingerprint.sha256, getSha256(bytes), fingerprint.sha256)
                com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.ORIGINAL, receipt.internalId) {
                    GoogleDriveClient.updateOriginalChecked(accessToken, fingerprint, bytes, document.mimeType)
                }
                val verifiedFingerprint = GoogleDriveClient.getOriginalFingerprintChecked(accessToken, fileId)
                reconciled += document to verifiedFingerprint.copy(sha256 = verifiedFingerprint.sha256.ifBlank { getSha256(bytes) })
            }
            for ((document, fingerprint) in reconciled.asReversed().distinctBy { it.first.documentId }) {
                requireNotNull(localRepository.updateManagedDocumentDriveFields(document,
                    document.copy(sha256 = fingerprint.sha256, fileSizeBytes = fingerprint.size))) { "Dokument wurde während der Übertragung geändert oder entfernt" }
                rememberBackupOriginal(accessToken, config,
                    document.copy(sha256 = fingerprint.sha256, fileSizeBytes = fingerprint.size), fingerprint)
                localRepository.getDocumentsForReceipt(receipt.internalId).filter { it.driveFileId == fingerprint.fileId }
                    .forEach { localRepository.insertDocument(it.copy(sizeBytes = fingerprint.size)) }
                if (fingerprint.fileId == originalId) receipt = receipt.copy(fileSizeBytes = fingerprint.size)
            }
            localRepository.updateDriveSyncFields(latest.copy(fileSizeBytes = receipt.fileSizeBytes))
        }
        val localOriginals = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == receipt.internalId }
        val sameOriginalMetadata = com.example.api.canonicalDriveJson(ReceiptOriginalChain.metadataJson(localOriginals)) ==
            com.example.api.canonicalDriveJson(ReceiptOriginalChain.metadataJson(persisted.originalDocuments))
        val sameReceipt = comparableReceipt(receipt, persisted.schemaVersion < 2) == comparableReceipt(persisted.toLocalReceipt(metadataId), persisted.schemaVersion < 2)
        val sameReferences = localRepository.getDocumentsForReceipt(receipt.internalId) == persisted.documents
        val changed = !(sameReceipt && sameOriginalMetadata && sameReferences)
        if (changed && persisted.revision != receipt.driveRevision) throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
        val current = localRepository.getReceiptById(receipt.id) ?: return false
        if (comparableReceipt(current) != comparableReceipt(receipt) || current.imageUrl != receipt.imageUrl) throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
        if (changed) {
            pending.rememberReceiptIndexPending(metadataId)
            val saved = upsertReceiptMetadata(accessToken, config, current, source) ?: return false
            if (saved != metadataId) throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.INVALID_METADATA)
        }
        val verified = if (changed) parsePersistedReceipt(GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, metadataId).read.json) else persisted
        if (changed) {
            localRepository.getReceiptById(receipt.id)?.let { latest ->
                // Technical acknowledgement survives an index failure without overwriting edits.
                localRepository.updateDriveSyncFields(latest.copy(driveRevision = verified.revision))
            }
        }
        if (changed || missingIndexEntry) {
            val success = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.RECEIPT_INDEX, receipt.internalId,
                outcome = { ok: Boolean -> if (ok) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }) {
                updateReceiptIndexInDrive(accessToken, config, receiptIndexEntry(verified, metadataId, originalId))
            }
            if (!success) return false
        }
        val latest = localRepository.getReceiptById(receipt.id) ?: return false
        if (comparableReceipt(latest) != comparableReceipt(receipt) || latest.imageUrl != receipt.imageUrl) throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
        val acknowledged = latest.copy(syncStatus = "SYNCED", syncError = null, isArchivedToDrive = true,
            driveRevision = verified.revision, lastSyncedAt = verified.lastSyncedAt)
        if (acknowledged != latest) localRepository.updateDriveSyncFields(acknowledged)
        localOriginals.mapNotNull { it.driveFileId }.forEach { pending.completed(config.rootFolderId, it) }
        pending.completedReceiptIndex(metadataId)
        return true
    }

    suspend fun syncReceiptToDrive(
        accessToken: String,
        config: DriveAppConfig,
        receipt: Receipt
    ): Boolean = receiptSyncGate.run {
      OfflineBackupCoordinator.shared.beginWrite().use {
        localRepository.requireUniqueReceiptIdentity(receipt)
        try {
            DiagnosticLog.d(TAG, "Syncing receipt to Drive. ID")
            
            var currentReceipt = receipt
            if (currentReceipt.internalId.isBlank()) {
                var matchedInternalId: String? = null
                var matchedDisplayId: String? = null

                // 1. Check existing driveMetadataFileId
                if (!currentReceipt.driveMetadataFileId.isNullOrBlank()) {
                    try {
                        val metaJson = GoogleDriveClient.downloadJson(accessToken, currentReceipt.driveMetadataFileId!!)
                        val parsed = parsePersistedReceipt(metaJson)
                        if (parsed.internalId.isNotBlank()) {
                            matchedInternalId = parsed.internalId
                            matchedDisplayId = parsed.displayId
                        }
                    } catch (e: Exception) {
                        e.rethrowDriveControlFailure()
                        DiagnosticLog.w(TAG, "Could not fetch metadata for identification")
                    }
                }

                // 2. Search in receipt-index.json for mainDriveFileId
                if (matchedInternalId == null && !currentReceipt.driveFileId.isNullOrBlank()) {
                    val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex")
                    if (indexFile != null) {
                        try {
                            val jsonStr = GoogleDriveClient.downloadJson(accessToken, indexFile.id)
                            val root = JSONObject(jsonStr)
                            val array = root.optJSONArray("entries") ?: JSONArray()
                            for (i in 0 until array.length()) {
                                val obj = array.getJSONObject(i)
                                if (obj.optString("mainDriveFileId") == currentReceipt.driveFileId) {
                                    matchedInternalId = obj.optString("internalId").ifBlank { null }
                                    matchedDisplayId = if (obj.isNull("displayId")) null else obj.optString("displayId")
                                    break
                                }
                            }
                        } catch (e: Exception) {
                            e.rethrowDriveControlFailure()
                            DiagnosticLog.w(TAG, "Error checking index for mainDriveFileId")
                        }
                    }
                }

                // 3. Search Drive appProperties
                if (matchedInternalId == null) {
                    val searchMetaFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.receiptsFolderId, "receiptMetadata")
                    if (searchMetaFile != null) {
                        try {
                            val metaJson = GoogleDriveClient.downloadJson(accessToken, searchMetaFile.id)
                            val parsed = parsePersistedReceipt(metaJson)
                            if (parsed.driveFileId == currentReceipt.driveFileId || parsed.displayId == currentReceipt.displayId) {
                                matchedInternalId = parsed.internalId
                                matchedDisplayId = parsed.displayId
                            }
                        } catch (e: Exception) {
                            e.rethrowDriveControlFailure()
                            DiagnosticLog.w(TAG, "Error searching appProperties for internalId")
                        }
                    }
                }

                // 4. Only if genuinely new, generate UUID
                val finalInternalId = matchedInternalId ?: UUID.randomUUID().toString().replace("-", "").uppercase()
                val year = try {
                    currentReceipt.datum.split("-").firstOrNull()?.trim() ?: "2026"
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    "2026"
                }
                val finalDisplayId = currentReceipt.displayId ?: matchedDisplayId ?: "BLG-$year-${String.format("%06d", currentReceipt.id)}"

                currentReceipt = currentReceipt.copy(
                    internalId = finalInternalId,
                    displayId = finalDisplayId
                )
                localRepository.updateDriveSyncFields(currentReceipt)
            }

            // Reject contradictory associations before any remote folder/file mutation.
            ReceiptDocumentSyncState.requireIdentity(
                localRepository.getManagedDocument(StableDocumentIdentity.receiptDocumentId(currentReceipt.internalId)),
                StableDocumentIdentity.receiptDocumentId(currentReceipt.internalId), currentReceipt.propertyId, currentReceipt.internalId
            )

            syncKnownReceipt(accessToken, config, currentReceipt)?.let { success ->
                if (!success) localRepository.getReceiptById(currentReceipt.id)?.let { latest ->
                    localRepository.updateDriveSyncFields(latest.copy(syncStatus = "ERROR",
                        syncError = com.example.api.DriveSyncTrace.currentFailure()?.description ?: "Belegsicherung nicht abgeschlossen. Diagnosebericht prüfen."))
                }
                return@run success
            }

            GoogleDriveClient.validateDataReferences(accessToken, JSONObject()
                .put("driveFileId", currentReceipt.driveFileId ?: JSONObject.NULL)
                .put("driveFolderId", currentReceipt.driveFolderId ?: JSONObject.NULL)
                .put("driveMetadataFileId", currentReceipt.driveMetadataFileId ?: JSONObject.NULL).toString())

            val filelessEvidence = filelessEvidenceFor(currentReceipt)
            if (filelessEvidence != null) return@run syncFilelessReceipt(accessToken, config, currentReceipt, filelessEvidence)

            val targetFolderId = getReceiptTargetFolderId(
                accessToken, config.rootFolderId, currentReceipt, config.systemFolderId, context,
                localRepository.getPropertyMetadata()
            )

            var driveFileId = currentReceipt.driveFileId
            var filename = currentReceipt.storedFilename
            var mimeType = currentReceipt.originalMimeType
            var sizeBytes = currentReceipt.fileSizeBytes
            var contentSha256 = ""
            var actualDriveFolderId = currentReceipt.driveFolderId
            var actualDriveFilename: String? = null

            // 1. If driveFileId is empty, try to resolve it from the index or from properties search
            if (driveFileId.isNullOrEmpty()) {
                val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex")
                if (indexFile != null) {
                    try {
                        val jsonStr = GoogleDriveClient.downloadJson(accessToken, indexFile.id)
                        val root = JSONObject(jsonStr)
                        val array = root.optJSONArray("entries") ?: JSONArray()
                        for (i in 0 until array.length()) {
                            val obj = array.getJSONObject(i)
                            if (obj.optString("internalId") == currentReceipt.internalId) {
                                val matchedId = obj.optString("mainDriveFileId")
                                if (!matchedId.isNullOrBlank()) {
                                    driveFileId = matchedId
                                    DiagnosticLog.d(TAG, "Idempotency check: Found driveFileId from receipt-index")
                                    break
                                }
                            }
                        }
                    } catch (e: Exception) {
                        e.rethrowDriveControlFailure()
                        DiagnosticLog.w(TAG, "Error checking index for internalId")
                    }
                }
            }

            if (!driveFileId.isNullOrBlank()) {
                GoogleDriveClient.getFileMetadata(accessToken, driveFileId!!)?.let {
                    actualDriveFolderId = it.parentIds.singleOrNull() ?: actualDriveFolderId
                    actualDriveFilename = it.name
                }
            }

            if (driveFileId.isNullOrEmpty()) {
                val legacyFile = GoogleDriveClient.findFileByReceiptPropertiesGlobally(accessToken, currentReceipt.internalId, "ORIGINAL")
                if (legacyFile != null) {
                    driveFileId = legacyFile.id
                    filename = legacyFile.name
                    DiagnosticLog.d(TAG, "Legacy compatibility: resolved receipt original globally by stable receipt ID.")
                }
            }

            if (driveFileId.isNullOrEmpty()) {
                val foundFile = GoogleDriveClient.findFileByReceiptProperties(accessToken, targetFolderId, currentReceipt.internalId, "ORIGINAL")
                if (foundFile != null) {
                    driveFileId = foundFile.id
                    DiagnosticLog.d(TAG, "Idempotency check: Found driveFileId by appProperties")
                }
            }

            if (driveFileId.isNullOrEmpty() && !currentReceipt.internalId.startsWith("split-")) {
                val formattedDate = currentReceipt.datum.trim().replace(".", "-").replace("/", "-")
                val sanitizedAussteller = currentReceipt.aussteller.replace("[^a-zA-Z0-9]".toRegex(), "_").ifEmpty { "Beleg" }
                val tempFilename = "Beleg_${formattedDate}_${sanitizedAussteller}_${currentReceipt.bruttobetrag}"
                
                var foundId: String? = null
                for (ext in listOf("pdf", "png", "jpg", "jpeg", "xml", "txt")) {
                    val candidateName = "$tempFilename.$ext"
                    val fileId = GoogleDriveClient.findFileByName(accessToken, targetFolderId, candidateName)
                    if (fileId != null) {
                        foundId = fileId
                        filename = candidateName
                        mimeType = when (ext) {
                            "pdf" -> "application/pdf"
                            "png" -> "image/png"
                            "jpg", "jpeg" -> "image/jpeg"
                            "xml" -> "application/xml"
                            else -> "text/plain"
                        }
                        break
                    }
                }
                
                if (foundId != null) {
                    driveFileId = foundId
                    DiagnosticLog.d(TAG, "Bestandsmigration: found existing Drive file ID")
                }
            }

            if (!driveFileId.isNullOrBlank()) {
                GoogleDriveClient.getFileMetadata(accessToken, driveFileId!!)?.let {
                    actualDriveFolderId = it.parentIds.singleOrNull() ?: actualDriveFolderId
                    actualDriveFilename = it.name
                }
            }

            // Retrieve local file content and verify Magic Bytes and SHA-256
            val paths = com.example.data.ReceiptOriginalChain.paths(currentReceipt.imageUrl).map { it.trim() }.filter { it.isNotEmpty() }
            var fileBytes: ByteArray? = null
            var detectedExt = "txt"
            if (paths.isNotEmpty()) {
                val firstPath = paths[0]
                try {
                    if (firstPath.startsWith("content://") || firstPath.startsWith("file://")) {
                        val uri = android.net.Uri.parse(firstPath)
                        fileBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        val mime = context.contentResolver.getType(uri) ?: ""
                        detectedExt = when {
                            mime.contains("pdf") || firstPath.lowercase().endsWith(".pdf") -> "pdf"
                            mime.contains("png") || firstPath.lowercase().endsWith(".png") -> "png"
                            mime.contains("jpeg") || mime.contains("jpg") || firstPath.lowercase().endsWith(".jpg") || firstPath.lowercase().endsWith(".jpeg") -> "jpg"
                            mime.contains("xml") || firstPath.lowercase().endsWith(".xml") -> "xml"
                            else -> "bin"
                        }
                    } else {
                        val f = java.io.File(firstPath)
                        if (f.exists() && f.isFile) {
                            fileBytes = f.readBytes()
                            detectedExt = f.extension.lowercase().ifBlank { "bin" }
                        }
                    }
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    DiagnosticLog.w(TAG, "Error reading file bytes from")
                }
            }

            if (fileBytes != null && fileBytes.isNotEmpty()) {
                val localSha256 = getSha256(fileBytes)
                contentSha256 = localSha256
                val header = fileBytes.take(16).toByteArray()
                var realExt = "bin"
                if (header.size >= 4 && header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
                    realExt = "pdf"
                } else if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
                    realExt = "jpg"
                } else if (header.size >= 8 && header.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
                    realExt = "png"
                } else if (header.size >= 12 && header.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
                    realExt = "webp"
                }
                
                mimeType = when (realExt) {
                    "pdf" -> "application/pdf"
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "xml" -> "application/xml"
                    else -> "application/octet-stream"
                }
                filename = generateStandardizedReceiptFilename(currentReceipt, realExt)
                sizeBytes = fileBytes.size.toLong()

                var needsCreate = true

                // Verify found file on Drive
                if (!driveFileId.isNullOrEmpty()) {
                    try {
                        val driveBytes = GoogleDriveClient.downloadFileBytesChecked(accessToken, driveFileId!!)
                        if (driveBytes != null && driveBytes.isNotEmpty()) {
                            val driveSha256 = getSha256(driveBytes)
                            val isMagicValid = checkMagicBytes(driveBytes)
                            if (driveSha256 == localSha256 && isMagicValid) {
                                needsCreate = false
                                filename = actualDriveFilename ?: filename
                                DiagnosticLog.d(TAG, "Idempotency check: File on Drive is fully identical. Reusing ID")
                            } else {
                                // No metadata baseline exists on this legacy path. Different bytes
                                // are a conflict, never permission to replace an original.
                                throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                            }
                        }
                    } catch (e: Exception) {
                        e.rethrowDriveControlFailure()
                        DiagnosticLog.w(TAG, "Error downloading/verifying file")
                        throw e
                    }
                }

                // Double check immediately before CREATE
                if (needsCreate && !driveFileId.isNullOrEmpty()) {
                    needsCreate = false
                } else if (needsCreate) {
                    val doubleCheckFile = GoogleDriveClient.findFileByReceiptProperties(accessToken, targetFolderId, currentReceipt.internalId, "ORIGINAL")
                    if (doubleCheckFile != null) {
                        driveFileId = doubleCheckFile.id
                        needsCreate = false
                        DiagnosticLog.d(TAG, "Idempotency double-check: Found file right before CREATE")
                    }
                }

                if (needsCreate) {
                    val appProperties = mapOf(
                        "appName" to DriveEnvironment.appIdentifier,
                        "receiptInternalId" to currentReceipt.internalId,
                        "displayId" to (currentReceipt.displayId ?: ""),
                        "documentRole" to "ORIGINAL",
                        "contentSha256" to localSha256,
                        "schemaVersion" to "1"
                    )
                    val uploadedId = GoogleDriveClient.uploadFile(
                        accessToken = accessToken,
                        folderId = targetFolderId,
                        filename = filename!!,
                        mimeType = mimeType!!,
                        fileContent = fileBytes,
                        appProperties = appProperties
                    )
                    if (uploadedId != null) {
                        localRepository.getReceiptById(currentReceipt.id)?.let { latest ->
                            localRepository.updateDriveSyncFields(latest.copy(driveFileId = uploadedId, driveFolderId = targetFolderId,
                                storedFilename = filename, originalMimeType = mimeType, fileSizeBytes = sizeBytes))
                        }
                        val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(accessToken, uploadedId)
                        val verifiedHash = fingerprint.sha256.ifBlank {
                            getSha256(GoogleDriveClient.downloadFileBytesChecked(accessToken, uploadedId))
                        }
                        if (fingerprint.size != fileBytes.size.toLong() || verifiedHash != localSha256) {
                            DiagnosticLog.e(TAG, "Uploaded file check failed!")
                            val updatedReceipt = currentReceipt.copy(
                                syncStatus = "ERROR",
                                syncError = "Die hochgeladene Datei ist fehlerhaft oder leer."
                            )
                            localRepository.updateDriveSyncFields(updatedReceipt)
                            return@run false
                        }
                        driveFileId = uploadedId
                        actualDriveFolderId = targetFolderId
                        
                        // "Nach CREATE die neue Drive-ID sofort lokal sichern, bevor weitere Netzwerkaktionen erfolgen."
                        currentReceipt = currentReceipt.copy(
                            driveFileId = driveFileId,
                            driveFolderId = actualDriveFolderId ?: targetFolderId,
                            storedFilename = filename,
                            originalMimeType = mimeType,
                            fileSizeBytes = sizeBytes
                        )
                        localRepository.updateDriveSyncFields(currentReceipt)
                    } else {
                        val updatedReceipt = currentReceipt.copy(
                            syncStatus = "ERROR",
                            syncError = "Fehler beim Hochladen der Belegdatei."
                        )
                        localRepository.updateDriveSyncFields(updatedReceipt)
                        return@run false
                    }
                } else {
                    // "Nach CREATE die neue Drive-ID sofort lokal sichern, bevor weitere Netzwerkaktionen erfolgen."
                    currentReceipt = currentReceipt.copy(
                        driveFileId = driveFileId,
                        driveFolderId = actualDriveFolderId ?: targetFolderId,
                        storedFilename = filename,
                        originalMimeType = mimeType,
                        fileSizeBytes = sizeBytes
                    )
                    localRepository.updateDriveSyncFields(currentReceipt)
                }
            } else {
                val updatedReceipt = currentReceipt.copy(
                    syncStatus = "ERROR",
                    syncError = "Keine lokale Quelldatei gefunden oder Datei ist leer."
                )
                localRepository.updateDriveSyncFields(updatedReceipt)
                return@run false
            }

            val existingDocs = localRepository.getDocumentsForReceipt(currentReceipt.internalId)
            val pendingMain = if (currentReceipt.internalId.startsWith("split-")) existingDocs.filter {
                it.role == ReceiptDocumentRole.MAIN_RECEIPT.name && it.driveFileId.isBlank()
            } else emptyList()
            pendingMain.forEach { reference ->
                localRepository.insertDocument(reference.copy(driveFileId = requireNotNull(driveFileId),
                    driveFolderId = actualDriveFolderId ?: targetFolderId))
            }
            val docRef = existingDocs.find { it.driveFileId == driveFileId }
                ?: pendingMain.firstOrNull()?.copy(driveFileId = requireNotNull(driveFileId), driveFolderId = actualDriveFolderId ?: targetFolderId)
                ?: ReceiptDocumentReference(
                id = UUID.randomUUID().toString(),
                receiptInternalId = currentReceipt.internalId,
                driveFileId = driveFileId!!,
                driveFolderId = actualDriveFolderId ?: targetFolderId,
                filename = filename ?: "document",
                mimeType = mimeType ?: "application/octet-stream",
                sizeBytes = sizeBytes,
                role = "MAIN_RECEIPT",
                createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())
            )
            localRepository.insertDocument(docRef)
            val now = java.time.Instant.now().toString()
            val existingManaged = localRepository.getManagedDocument(StableDocumentIdentity.receiptDocumentId(currentReceipt.internalId))
            val receiptManagedDocument = ManagedDocument(
                documentId = StableDocumentIdentity.receiptDocumentId(currentReceipt.internalId),
                propertyId = currentReceipt.propertyId,
                unitId = currentReceipt.unitId.takeIf(String::isNotBlank),
                receiptInternalId = currentReceipt.internalId,
                documentType = ManagedDocumentType.RECHNUNG.name,
                documentCategory = if ((actualDriveFolderId ?: targetFolderId) == targetFolderId) "02_Belege/${currentReceipt.datum.take(4)}" else "LEGACY_BELEGABLAGE",
                documentDate = currentReceipt.datum,
                title = currentReceipt.aussteller,
                originalFilename = existingManaged?.originalFilename?.takeIf(String::isNotBlank)
                    ?: com.example.data.ReceiptOriginalChain.paths(currentReceipt.imageUrl).firstOrNull().orEmpty().substringAfterLast('/').ifBlank { filename ?: "Beleg" },
                storedFilename = filename ?: "Beleg",
                mimeType = mimeType ?: "application/octet-stream",
                localUri = com.example.data.ReceiptOriginalChain.paths(currentReceipt.imageUrl).firstOrNull()
                    ?.let { path -> if (path.startsWith("/") || path.startsWith("file://"))
                        LocalOriginalPath.storeCurrent(LocalOriginalPath.resolve(context, path)) else path }.orEmpty(),
                driveFileId = driveFileId,
                driveFolderId = actualDriveFolderId ?: targetFolderId,
                sha256 = contentSha256,
                fileSizeBytes = sizeBytes ?: 0L,
                createdAt = existingManaged?.createdAt ?: now,
                updatedAt = now,
                extractedFieldsJson = existingManaged?.extractedFieldsJson.orEmpty(),
                ocrStatus = DocumentProcessingStatus.AUSSTEHEND.name,
                aiAnalysisStatus = DocumentProcessingStatus.NICHT_ERFORDERLICH.name,
                reviewStatus = DocumentReviewStatus.GEPRUEFT.name,
                source = DocumentSource.RECEIPT.name,
                legacyDriveFolderId = actualDriveFolderId?.takeIf { it != targetFolderId }
            )
            localRepository.upsertManagedDocument(ReceiptDocumentSyncState.merge(existingManaged, receiptManagedDocument))
            if (!syncReceiptOriginalAttachments(accessToken, config, currentReceipt)) {
                localRepository.updateDriveSyncFields(currentReceipt.copy(syncStatus = "ERROR", syncError = "Nicht alle Originalseiten konnten gesichert werden."))
                return@run false
            }
            val allDocs = localRepository.getDocumentsForReceipt(currentReceipt.internalId)

            val persistedReceipt = PersistedReceipt(
                schemaVersion = 2,
                receiptId = currentReceipt.id,
                unitId = currentReceipt.unitId, exportlaufId = currentReceipt.exportlaufId,
                kontoNr = currentReceipt.kontoNr, isEigenleistungSanierung = currentReceipt.isEigenleistungSanierung,
                uhrzeit = currentReceipt.uhrzeit, mieter = currentReceipt.mieter,
                deletionStatus = currentReceipt.deletionStatus, deletedAt = currentReceipt.deletedAt,
                deletedBy = currentReceipt.deletedBy, deletionId = currentReceipt.deletionId,
                deletionReason = currentReceipt.deletionReason,
                beschreibung = currentReceipt.beschreibung,
                revision = (currentReceipt.driveRevision ?: 0L) + 1L,
                internalId = currentReceipt.internalId,
                displayId = currentReceipt.displayId,
                documents = allDocs,
                originalDocuments = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == currentReceipt.internalId },
                aussteller = currentReceipt.aussteller,
                rechnungsnummer = "",
                datum = currentReceipt.datum,
                nettobetragCent = currentReceipt.bruttobetrag.toCent() - (currentReceipt.bruttobetrag * 0.19).toCent(),
                steuerbetragCent = (currentReceipt.bruttobetrag * 0.19).toCent(),
                bruttobetragCent = currentReceipt.bruttobetrag.toCent(),
                hauptkategorie = currentReceipt.hauptkategorie,
                unterkategorie = currentReceipt.unterkategorie,
                wohneinheit = currentReceipt.wohneinheit,
                propertyId = currentReceipt.propertyId,
                massnahme = "",
                positionen = currentReceipt.getPositionenList().toPersistedItems(),
                allocations = AccountingApprovalJson.decodeAllocations(currentReceipt.allocationsJson),
                bookingProposals = AccountingApprovalJson.decodeBookingProposals(currentReceipt.bookingProposalsJson),
                rawAllocationsJson = currentReceipt.allocationsJson,
                rawBookingProposalsJson = currentReceipt.bookingProposalsJson,
                zahlungsstatus = "BEZAHLT",
                zahlungsdatum = currentReceipt.datum,
                zahlungsreferenz = "",
                zahlungsart = currentReceipt.zahlungsart,
                zahlungsartQuelle = currentReceipt.zahlungsartQuelle,
                zahlungsartConfidence = currentReceipt.zahlungsartConfidence,
                pruefstatus = currentReceipt.pruefstatus,
                freigabestatus = currentReceipt.freigabestatus,
                exportstatus = currentReceipt.exportStatus,
                createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date()),
                updatedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date()),
                lastSyncedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())
            )

            val beforeMetadata = localRepository.getReceiptById(currentReceipt.id)
                ?: throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
            if (comparableReceipt(beforeMetadata) != comparableReceipt(currentReceipt) || beforeMetadata.imageUrl != currentReceipt.imageUrl)
                throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
            val uploadedMetadataId = upsertReceiptMetadata(accessToken, config, currentReceipt)
            var driveMetadataFileId = uploadedMetadataId

            if (driveMetadataFileId.isNullOrEmpty()) {
                val updatedReceipt = currentReceipt.copy(
                    syncStatus = "ERROR",
                    syncError = "Fehler beim Hochladen der Belegmetadaten."
                )
                localRepository.updateDriveSyncFields(updatedReceipt)
                return@run false
            }

            val verifiedMetadata = parsePersistedReceipt(GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, driveMetadataFileId!!).read.json)
            val indexEntry = receiptIndexEntry(verifiedMetadata, driveMetadataFileId!!, driveFileId!!)

            val indexSuccess = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.RECEIPT_INDEX, currentReceipt.internalId,
                outcome = { ok: Boolean -> if (ok) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }) {
                updateReceiptIndexInDrive(accessToken, config, indexEntry)
            }
            
            if (indexSuccess) {
                val finalReceipt = currentReceipt.copy(
                    internalId = persistedReceipt.internalId,
                    displayId = persistedReceipt.displayId,
                    driveFileId = driveFileId,
                    driveFolderId = actualDriveFolderId ?: targetFolderId,
                    driveMetadataFileId = driveMetadataFileId,
                    storedFilename = filename,
                    originalMimeType = mimeType,
                    fileSizeBytes = sizeBytes,
                    syncStatus = "SYNCED",
                    syncError = null,
                    lastSyncedAt = verifiedMetadata.lastSyncedAt,
                    driveRevision = verifiedMetadata.revision,
                    isArchivedToDrive = true
                )
                localRepository.updateDriveSyncFields(finalReceipt)
                DrivePendingWrites(context).completedReceiptIndex(driveMetadataFileId!!)
                DiagnosticLog.d(TAG, "Receipt fully synced and saved locally. ID")
                return@run true
            } else {
                val updatedReceipt = currentReceipt.copy(
                    syncStatus = "ERROR",
                    syncError = "Index-Eintrag konnte nicht aktualisiert werden."
                )
                localRepository.updateDriveSyncFields(updatedReceipt)
                return@run false
            }

        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Sync failed with exception")
            com.example.api.DriveSyncTrace.failure(e)
            val latest = localRepository.getReceiptById(receipt.id) ?: return@run false
            val updatedReceipt = latest.copy(
                syncStatus = "ERROR",
                syncError = com.example.api.DriveSyncFailure.from(e).description
            )
            localRepository.updateDriveSyncFields(updatedReceipt)
            return@run false
        }
      }
    }

    suspend fun checkDriveInventoryForRestore(accessToken: String, config: DriveAppConfig): DriveRestorePreviewResult =
        try { GoogleDriveClient.withReadProof(accessToken) { inspectDriveInventory(accessToken, config) } }
        catch (e: Exception) {
            e.rethrowDriveControlFailure()
            val failure = DriveConnectionFailure.from(e)
            DriveRestorePreviewResult(success = false, errorMessage = failure.message,
                inventory = DriveInventoryCheck(temporaryReadErrorCount =
                    if (failure.kind in setOf(DriveFailureKind.NETWORK, DriveFailureKind.TIMEOUT)) 1 else 0,
                    issues = listOf(failure.message)))
        }

    private suspend fun inspectDriveInventory(accessToken: String, config: DriveAppConfig): DriveRestorePreviewResult {
        val issues = mutableListOf<String>()
        val previews = mutableListOf<ReceiptPreviewSummary>()
        val unavailableOriginals = linkedSetOf<String>()

        try {
            if (config.schemaVersion > 1) {
                return DriveRestorePreviewResult(
                    success = false,
                    errorMessage = "Inkompatible Schema-Version in Google Drive: ${config.schemaVersion}"
                )
            }

            var propertyFound = false
            var propertyName = ""
            var unitsCount = 0
            var datevProfileFound = false
            var learnedRulesFound = false

            val metaFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "propertyMetadata", failOnError = true)
            if (metaFile != null) {
                try {
                    val json = GoogleDriveClient.downloadJson(accessToken, metaFile.id)
                    val meta = parsePropertyMetadata(json)
                    propertyFound = true
                    propertyName = meta.name
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    issues.add("property-metadata.json unlesbar: ${e.message}")
                }
            }

            val unitsFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "units", failOnError = true)
            if (unitsFile != null) {
                try {
                    val json = GoogleDriveClient.downloadJson(accessToken, unitsFile.id)
                    val units = parseWohneinheiten(json)
                    unitsCount = units.size
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    issues.add("wohneinheiten.json unlesbar: ${e.message}")
                }
            }

            val datevFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "datevProfiles", failOnError = true)
            if (datevFile != null) datevProfileFound = true

            val rulesFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "aiLearnedRules", failOnError = true)
            if (rulesFile != null) learnedRulesFound = true

            val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex", failOnError = true)
            var receiptCountInIndex = 0
            var metadataFileCount = 0
            var mainDocCount = 0
            var duplicateCount = 0
            var missingFileCount = 0
            var temporaryReadErrorCount = 0

            if (indexFile != null) {
                try {
                    val indexRead = GoogleDriveClient.downloadJsonForRestore(accessToken, indexFile.id)
                    val root = JSONObject(indexRead.json)
                    var entries = mutableListOf<ReceiptIndexEntry>()
                    val array = root.getJSONArray("entries")
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        entries.add(
                            ReceiptIndexEntry(
                                internalId = obj.optString("internalId", ""),
                                displayId = if (obj.isNull("displayId")) null else obj.optString("displayId"),
                                metadataFileId = obj.optString("metadataFileId", ""),
                                mainDriveFileId = obj.optString("mainDriveFileId", ""),
                            filelessLogbookEvidence = FilelessLogbookContract.read(obj),
                                aussteller = obj.optString("aussteller", ""),
                                rechnungsnummer = obj.optString("rechnungsnummer", ""),
                                datum = obj.optString("datum", ""),
                                bruttobetragCent = obj.optLong("bruttobetragCent", 0L),
                                hauptkategorie = obj.optString("hauptkategorie", ""),
                                unterkategorie = obj.optString("unterkategorie", ""),
                                wohneinheit = obj.optString("wohneinheit", ""),
                                massnahme = obj.optString("massnahme", ""),
                                pruefstatus = obj.optString("pruefstatus", ""),
                                freigabestatus = obj.optString("freigabestatus", ""),
                                exportstatus = obj.optString("exportstatus", ""),
                                syncStatus = obj.optString("syncStatus", "SYNCED"),
                                updatedAt = obj.optString("updatedAt", "")
                            )
                        )
                    }

                    entries = sanitizeIndexEntries(entries, accessToken)
                        .filter { RestoreEligibilityPolicy.shouldRestore(it.syncStatus, null) }.toMutableList()
                    receiptCountInIndex = entries.size

                    val seenInternalIds = mutableSetOf<String>()
                    val seenMetadataIds = mutableSetOf<String>()
                    val seenMainFileIds = mutableSetOf<String>()

                    for (entry in entries) {
                        if (entry.mainDriveFileId in indexRead.unavailableOriginalIds) unavailableOriginals += entry.mainDriveFileId
                        val entryIssues = mutableListOf<String>()

                        if (entry.internalId.isBlank()) {
                            entryIssues.add("Fehlende internalId")
                            duplicateCount++
                        } else if (!seenInternalIds.add(entry.internalId)) {
                            entryIssues.add("Doppelte internalId (${entry.internalId})")
                            duplicateCount++
                        }

                        if (entry.metadataFileId.isBlank()) {
                            entryIssues.add("Fehlende metadataFileId")
                            missingFileCount++
                        } else if (!seenMetadataIds.add(entry.metadataFileId)) {
                            entryIssues.add("Doppelte metadataFileId (${entry.metadataFileId})")
                            duplicateCount++
                        }

                        if (entry.mainDriveFileId.isBlank() && !FilelessLogbookContract.validIndex(entry)) {
                            entryIssues.add("Fehlende mainDriveFileId")
                            missingFileCount++
                        } else if (entry.mainDriveFileId.isNotBlank() && !seenMainFileIds.add(entry.mainDriveFileId)) {
                            entryIssues.add("Doppelte mainDriveFileId (${entry.mainDriveFileId})")
                            duplicateCount++
                        }

                        var metaReachable = false
                        if (entry.metadataFileId.isNotBlank()) {
                            try {
                                val metadataRead = GoogleDriveClient.downloadJsonForRestore(accessToken, entry.metadataFileId)
                                val parsed = parsePersistedReceipt(metadataRead.json)
                                unavailableOriginals += metadataRead.unavailableOriginalIds
                                FilelessLogbookContract.validatePair(entry, parsed)
                                if (parsed.bruttobetragCent != null) {
                                    metaReachable = true
                                    metadataFileCount++
                                }
                            } catch (e: Exception) {
                                e.rethrowDriveControlFailure()
                                val failure = DriveConnectionFailure.from(e)
                                if (failure.kind in setOf(DriveFailureKind.NETWORK, DriveFailureKind.TIMEOUT)) {
                                    temporaryReadErrorCount++
                                    entryIssues.add("Metadatenübertragung vorübergehend unterbrochen. Bitte Bestand erneut prüfen.")
                                } else {
                                    entryIssues.add("Metadaten-JSON nicht lesbar: ${e.message}")
                                    missingFileCount++
                                }
                            }
                        }

                        var mainReachable = false
                        if (entry.mainDriveFileId.isNotBlank() && entry.mainDriveFileId !in unavailableOriginals) {
                            mainReachable = true
                            mainDocCount++
                        }

                        issues.addAll(entryIssues.map { "Beleg ${entry.displayId ?: entry.internalId}: $it" })
                        previews.add(
                            ReceiptPreviewSummary(
                                internalId = entry.internalId,
                                displayId = entry.displayId,
                                aussteller = entry.aussteller ?: "",
                                datum = entry.datum ?: "",
                                bruttobetragCent = entry.bruttobetragCent ?: 0L,
                                metadataReachable = metaReachable,
                                mainDocReachable = mainReachable,
                                issues = entryIssues
                            )
                        )
                    }
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    issues.add("receipt-index.json unlesbar: ${e.message}")
                }
            }

            // A readable property backup cannot authorize restore when receipt inventory failed.
            val complete = issues.isEmpty() && previews.all { it.issues.isEmpty() }
            val inventory = DriveInventoryCheck(
                hasDriveFolder = true,
                receiptCountInIndex = receiptCountInIndex,
                metadataFileCount = metadataFileCount,
                mainDocCount = mainDocCount,
                duplicateCount = duplicateCount,
                missingFileCount = missingFileCount,
                unavailableOriginalCount = unavailableOriginals.size,
                temporaryReadErrorCount = temporaryReadErrorCount,
                schemaVersion = config.schemaVersion,
                propertyFound = propertyFound,
                propertyName = propertyName,
                unitsCount = unitsCount,
                datevProfileFound = datevProfileFound,
                learnedRulesFound = learnedRulesFound,
                exportsCount = 0,
                canRestore = complete && (receiptCountInIndex > 0 || propertyFound),
                issues = issues + if (unavailableOriginals.isEmpty()) emptyList() else listOf(
                    "${unavailableOriginals.size} Originaldatei(en) nicht erreichbar (HTTP 404). Alle Belegdaten und Dateiverweise bleiben erhalten.")
            )

            return DriveRestorePreviewResult(
                success = complete,
                errorMessage = if (complete) null else "Drive-Bestand nicht vollständig prüfbar. Wiederherstellung und Synchronisierung wurden nicht gestartet.",
                inventory = inventory,
                receiptPreviews = previews
            )
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            return DriveRestorePreviewResult(
                success = false,
                errorMessage = e.message ?: e.toString()
            )
        }
    }

    private fun saveRestoreJournal(journal: RestoreJournal) {
        val prefs = context.getSharedPreferences("restore_journal_prefs", Context.MODE_PRIVATE)
        val json = JSONObject().apply {
            put("restoreId", journal.restoreId)
            put("startedAt", journal.startedAt)
            put("mode", journal.mode)
            put("phase", journal.phase)
            put("snapshotReceiptCount", journal.snapshotReceiptCount)
            put("importedReceiptCount", journal.importedReceiptCount)
            put("completedAt", journal.completedAt ?: "")
            put("error", journal.error ?: "")
        }.toString()
        prefs.edit().putString("latest_journal", json).apply()
    }

    fun getLatestRestoreJournal(): RestoreJournal? {
        val prefs = context.getSharedPreferences("restore_journal_prefs", Context.MODE_PRIVATE)
        val jsonStr = prefs.getString("latest_journal", null) ?: return null
        return try {
            val obj = JSONObject(jsonStr)
            RestoreJournal(
                restoreId = obj.optString("restoreId", ""),
                startedAt = obj.optString("startedAt", ""),
                mode = obj.optString("mode", ""),
                phase = obj.optString("phase", ""),
                snapshotReceiptCount = obj.optInt("snapshotReceiptCount", 0),
                importedReceiptCount = obj.optInt("importedReceiptCount", 0),
                completedAt = if (obj.optString("completedAt").isBlank()) null else obj.optString("completedAt"),
                error = if (obj.optString("error").isBlank()) null else obj.optString("error")
            )
        } catch (e: Exception) { null }
    }

    fun updateLatestRestorePhase(phase: FullRestorePhase, error: String? = null) {
        val current = getLatestRestoreJournal() ?: return
        saveRestoreJournal(current.copy(
            phase = phase.name,
            completedAt = if (phase == FullRestorePhase.COMPLETE) SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date()) else current.completedAt,
            error = error ?: current.error
        ))
    }

    suspend fun getOrCreateDeletionsFolder(accessToken: String, config: DriveAppConfig): String? {
      OfflineBackupCoordinator.shared.beginWrite().use {
        return GoogleDriveClient.getOrCreateFolder(accessToken, "deletions", config.systemFolderId)
      }
    }

    suspend fun uploadTombstone(
        accessToken: String,
        config: DriveAppConfig,
        tombstone: ReceiptTombstone
    ): DriveFileResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        try {
            val deletionsFolderId = getOrCreateDeletionsFolder(accessToken, config)
                ?: return DriveFileResult(false, null, "Deletions folder could not be created")

            val tombstoneJson = JSONObject().apply {
                put("internalId", tombstone.internalId)
                put("displayId", tombstone.displayId)
                put("deletedAt", tombstone.deletedAt)
                put("deletedBy", tombstone.deletedBy)
                put("deviceId", tombstone.deviceId ?: JSONObject.NULL)
                put("deletionId", tombstone.deletionId)
                put("previousMainDriveFileId", tombstone.previousMainDriveFileId)
                put("previousMetadataFileId", tombstone.previousMetadataFileId)
                put("deletionReason", tombstone.deletionReason ?: JSONObject.NULL)
                put("schemaVersion", tombstone.schemaVersion)
                put("status", tombstone.status)
            }.toString(4)

            val appProps = mapOf(
                "appName" to DriveEnvironment.appIdentifier,
                "entityType" to "tombstone",
                "receiptInternalId" to tombstone.internalId,
                "deletionId" to tombstone.deletionId,
                "status" to tombstone.status,
                "schemaVersion" to "1"
            )

            val fileName = "${tombstone.internalId}.json"
            val uploadRes = uploadOrUpdateReceiptFileJson(
                accessToken = accessToken,
                folderId = deletionsFolderId,
                filename = fileName,
                json = tombstoneJson,
                appProperties = appProps
            )

            if (!uploadRes.success) {
                return uploadRes
            }

            // Step 2.3 Verification: Download uploaded tombstone back from Drive & verify content
            val uploadedFileId = uploadRes.fileId ?: return DriveFileResult(false, null, "Tombstone file ID missing")
            val downloadedJsonStr = GoogleDriveClient.downloadJson(accessToken, uploadedFileId)
            if (downloadedJsonStr.isBlank()) {
                return DriveFileResult(false, null, "Verification failed: Downloaded tombstone is empty")
            }

            val parsedObj = JSONObject(downloadedJsonStr)
            val verifiedInternalId = parsedObj.optString("internalId", "")
            if (verifiedInternalId != tombstone.internalId) {
                return DriveFileResult(false, null, "Verification failed: internalId mismatch ($verifiedInternalId vs ${tombstone.internalId})")
            }

            return DriveFileResult(true, uploadedFileId, null)
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error uploading tombstone for")
            return DriveFileResult(false, null, e.message ?: e.toString())
        }
      }
    }

    suspend fun getAllTombstonesFromDrive(accessToken: String, config: DriveAppConfig): Map<String, ReceiptTombstone> {
        val tombstones = mutableMapOf<String, ReceiptTombstone>()
        managedDocumentDriveGateway.tombstoneJsonFiles(accessToken, config.systemFolderId).forEach { raw ->
            val o = JSONObject(raw)
            val tombstone = ReceiptTombstone(
                internalId = o.getString("internalId"), displayId = o.optString("displayId", ""),
                deletedAt = o.optString("deletedAt", ""), deletedBy = o.optString("deletedBy", "LocalUser"),
                deviceId = if (o.isNull("deviceId")) null else o.optString("deviceId"),
                deletionId = o.optString("deletionId", ""), previousMainDriveFileId = o.optString("previousMainDriveFileId", ""),
                previousMetadataFileId = o.optString("previousMetadataFileId", ""),
                deletionReason = if (o.isNull("deletionReason")) null else o.optString("deletionReason"),
                schemaVersion = o.optInt("schemaVersion", 1), status = o.optString("status", "DELETED"))
            require(tombstone.internalId.isNotBlank()) { "Löschmarkierung ohne Beleg-ID." }
            tombstones[tombstone.internalId] = tombstone
        }
        return tombstones
    }

    suspend fun deleteReceiptWithSync(
        accessToken: String?,
        config: DriveAppConfig?,
        receipt: Receipt,
        deletedBy: String = "LocalUser",
        deletionReason: String = "Vom Nutzer gelöscht"
    ): DeletionResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        localRepository.requireUniqueReceiptIdentity(receipt)
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())
        val deletionUuid = java.util.UUID.randomUUID().toString()

        val tombstone = ReceiptTombstone(
            internalId = receipt.internalId,
            displayId = receipt.getEffectiveDisplayId(),
            deletedAt = now,
            deletedBy = deletedBy,
            deletionId = deletionUuid,
            previousMainDriveFileId = receipt.driveFileId ?: "",
            previousMetadataFileId = receipt.driveMetadataFileId ?: "",
            deletionReason = deletionReason,
            status = "DELETED"
        )

        if (accessToken.isNullOrBlank() || config == null) {
            localRepository.softDelete(
                id = receipt.id,
                status = "DELETE_PENDING",
                deletedAt = now,
                deletedBy = deletedBy,
                deletionId = deletionUuid,
                reason = deletionReason
            )
            return DeletionResult.PendingOffline(tombstone, "Google Drive nicht erreichbar. Löschung als ausstehend gespeichert.")
        }

        try {
            // Step 2.2 & 2.3: Upload and verify tombstone
            val uploadRes = uploadTombstone(accessToken, config, tombstone)
            if (!uploadRes.success) {
                DiagnosticLog.e(TAG, "Tombstone upload failed")
                localRepository.softDelete(
                    id = receipt.id,
                    status = "DELETE_PENDING",
                    deletedAt = now,
                    deletedBy = deletedBy,
                    deletionId = deletionUuid,
                    reason = deletionReason
                )
                return DeletionResult.PendingOffline(tombstone, "Tombstone konnte auf Google Drive nicht verifiziert werden: ${uploadRes.errorMessage}")
            }

            // Step 2.4: Update receipt-index.json
            val indexEntry = ReceiptIndexEntry(
                internalId = receipt.internalId,
                displayId = receipt.displayId,
                metadataFileId = receipt.driveMetadataFileId ?: "",
                mainDriveFileId = receipt.driveFileId ?: "",
                aussteller = receipt.aussteller,
                rechnungsnummer = "",
                datum = receipt.datum,
                bruttobetragCent = receipt.bruttobetrag.toCent(),
                hauptkategorie = receipt.hauptkategorie,
                unterkategorie = receipt.unterkategorie,
                wohneinheit = receipt.wohneinheit,
                massnahme = "",
                pruefstatus = receipt.pruefstatus,
                freigabestatus = "OFFEN",
                exportstatus = receipt.exportStatus,
                syncStatus = "DELETED",
                updatedAt = now
            )
            updateReceiptIndexInDrive(accessToken, config, indexEntry)

            // Step 2.5: Update metadata JSON & appProperties on Drive if metadata file exists
            if (!receipt.driveMetadataFileId.isNullOrBlank()) {
                try {
                    val currentMetaJsonStr = GoogleDriveClient.downloadJson(accessToken, receipt.driveMetadataFileId)
                    if (currentMetaJsonStr.isNotBlank()) {
                        val metaObj = JSONObject(currentMetaJsonStr)
                        metaObj.put("deletionStatus", "DELETED")
                        metaObj.put("deletedAt", now)
                        metaObj.put("deletionId", deletionUuid)
                        metaObj.put("deletionReason", deletionReason)

                        GoogleDriveClient.updateJson(
                            accessToken = accessToken,
                            fileId = receipt.driveMetadataFileId,
                            json = metaObj.toString(4)
                        )
                    }
                } catch (e: Exception) {
                    e.rethrowDriveControlFailure()
                    DiagnosticLog.w(TAG, "Error updating metadata JSON on Drive for deletion")
                }
            }

            // Update local Room database
            localRepository.softDelete(
                id = receipt.id,
                status = "DELETED",
                deletedAt = now,
                deletedBy = deletedBy,
                deletionId = deletionUuid,
                reason = deletionReason
            )

            return DeletionResult.Success(tombstone)
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error during deleteReceiptWithSync")
            localRepository.softDelete(
                id = receipt.id,
                status = "DELETE_PENDING",
                deletedAt = now,
                deletedBy = deletedBy,
                deletionId = deletionUuid,
                reason = deletionReason
            )
            return DeletionResult.PendingOffline(tombstone, e.message ?: e.toString())
        }
      }
    }

    suspend fun processPendingDeletions(accessToken: String, config: DriveAppConfig): Int {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val pendingList = localRepository.getPendingDeletionReceipts()
        var count = 0
        for (receipt in pendingList) {
            val result = deleteReceiptWithSync(
                accessToken = accessToken,
                config = config,
                receipt = receipt,
                deletedBy = receipt.deletedBy ?: "LocalUser",
                deletionReason = receipt.deletionReason ?: "Ausstehende Löschung synchronisiert"
            )
            if (result is DeletionResult.Success) {
                count++
            }
        }
        return count
      }
    }

    suspend fun restoreDeletedReceipt(
        accessToken: String?,
        config: DriveAppConfig?,
        receipt: Receipt
    ): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())

        if (!accessToken.isNullOrBlank() && config != null) {
            try {
                val tombstone = ReceiptTombstone(
                    internalId = receipt.internalId,
                    displayId = receipt.getEffectiveDisplayId(),
                    deletedAt = now,
                    status = "RESTORED"
                )
                uploadTombstone(accessToken, config, tombstone)

                val indexEntry = ReceiptIndexEntry(
                    internalId = receipt.internalId,
                    displayId = receipt.displayId,
                    metadataFileId = receipt.driveMetadataFileId ?: "",
                    mainDriveFileId = receipt.driveFileId ?: "",
                    aussteller = receipt.aussteller,
                    rechnungsnummer = "",
                    datum = receipt.datum,
                    bruttobetragCent = receipt.bruttobetrag.toCent(),
                    hauptkategorie = receipt.hauptkategorie,
                    unterkategorie = receipt.unterkategorie,
                    wohneinheit = receipt.wohneinheit,
                    massnahme = "",
                    pruefstatus = receipt.pruefstatus,
                    freigabestatus = "OFFEN",
                    exportstatus = receipt.exportStatus,
                    syncStatus = "SYNCED",
                    updatedAt = now
                )
                updateReceiptIndexInDrive(accessToken, config, indexEntry)

                if (!receipt.driveMetadataFileId.isNullOrBlank()) {
                    val currentMetaJsonStr = GoogleDriveClient.downloadJson(accessToken, receipt.driveMetadataFileId)
                    if (currentMetaJsonStr.isNotBlank()) {
                        val metaObj = JSONObject(currentMetaJsonStr)
                        metaObj.put("deletionStatus", "ACTIVE")
                        metaObj.remove("deletedAt")
                        metaObj.remove("deletionId")

                        GoogleDriveClient.updateJson(
                            accessToken = accessToken,
                            fileId = receipt.driveMetadataFileId,
                            json = metaObj.toString(4)
                        )
                    }
                }
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                DiagnosticLog.e(TAG, "Error restoring receipt on Drive")
            }
        }

        localRepository.softDelete(
            id = receipt.id,
            status = "ACTIVE",
            deletedAt = "",
            deletedBy = "",
            deletionId = "",
            reason = ""
        )
        return true
      }
    }

    suspend fun permanentlyDeleteReceipt(
        accessToken: String?,
        config: DriveAppConfig?,
        receipt: Receipt,
        deleteLocal: suspend () -> Unit = { localRepository.deleteById(receipt.id) }
    ): PermanentDeleteResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        if (!accessToken.isNullOrBlank() && config != null) {
            try {
                GoogleDriveClient.validateStorageConfig(accessToken, config)
                GoogleDriveClient.validateDataReferences(accessToken, JSONObject()
                    .put("driveFileId", receipt.driveFileId ?: JSONObject.NULL)
                    .put("driveMetadataFileId", receipt.driveMetadataFileId ?: JSONObject.NULL).toString())
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                return PermanentDeleteResult.Error("Sicherheitsprüfung fehlgeschlagen: Fremde oder ungültige Drive-Referenz. Es wurden keine Daten gelöscht.")
            }
        }
        // Requirement 9 Safety Checks
        val allReceipts = localRepository.getAllReceiptsIncludingDeletedList()
        val otherReceiptsWithMainFile = allReceipts.filter { it.id != receipt.id && !it.driveFileId.isNullOrBlank() && it.driveFileId == receipt.driveFileId }
        if (otherReceiptsWithMainFile.isNotEmpty()) {
            return PermanentDeleteResult.Error("Sicherheitsprüfung fehlgeschlagen: Die Hauptdatei '${receipt.driveFileId}' wird noch von einem anderen Beleg (${otherReceiptsWithMainFile[0].getEffectiveDisplayId()}) verwendet.")
        }

        val otherReceiptsWithMetaFile = allReceipts.filter { it.id != receipt.id && !it.driveMetadataFileId.isNullOrBlank() && it.driveMetadataFileId == receipt.driveMetadataFileId }
        if (otherReceiptsWithMetaFile.isNotEmpty()) {
            return PermanentDeleteResult.Error("Sicherheitsprüfung fehlgeschlagen: Die Metadaten-Datei '${receipt.driveMetadataFileId}' wird noch von einem anderen Beleg (${otherReceiptsWithMetaFile[0].getEffectiveDisplayId()}) verwendet.")
        }

        if (!accessToken.isNullOrBlank() && config != null) {
            try {
                if (!receipt.driveFileId.isNullOrBlank()) {
                    GoogleDriveClient.deleteFile(accessToken, receipt.driveFileId)
                }

                if (!receipt.driveMetadataFileId.isNullOrBlank()) {
                    GoogleDriveClient.deleteFile(accessToken, receipt.driveMetadataFileId)
                }

                val deletionsFolderId = getOrCreateDeletionsFolder(accessToken, config)
                if (deletionsFolderId != null) {
                    val tombstoneFileId = GoogleDriveClient.findFileByName(accessToken, deletionsFolderId, "${receipt.internalId}.json")
                    if (tombstoneFileId != null) {
                        GoogleDriveClient.deleteFile(accessToken, tombstoneFileId)
                    }
                }

                val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex")
                if (indexFile != null) {
                    val indexJsonStr = GoogleDriveClient.downloadJson(accessToken, indexFile.id)
                    if (indexJsonStr.isNotBlank()) {
                        val root = JSONObject(indexJsonStr)
                        val array = root.optJSONArray("entries") ?: JSONArray()
                        val newArray = JSONArray()
                        for (i in 0 until array.length()) {
                            val obj = array.getJSONObject(i)
                            if (obj.optString("internalId") != receipt.internalId) {
                                newArray.put(obj)
                            }
                        }
                        root.put("entries", newArray)
                        uploadOrUpdateJson(accessToken, config.systemFolderId, "receiptIndex", "receipt-index.json", root.toString(4))
                    }
                }
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                DiagnosticLog.e(TAG, "Error deleting Drive files during permanent deletion")
            }
        }

        deleteLocal()
        return PermanentDeleteResult.Success
      }
    }

    private class RejectedRestoreConfiguration(val error: RestoreError) : Exception()

    suspend fun buildRestoreSnapshot(accessToken: String, config: DriveAppConfig): RestoreSnapshot = try {
        GoogleDriveClient.withReadProof(accessToken) {
            val snapshot = readRestoreSnapshot(accessToken, config)
            // Configuration rejection precedes every data read. Preserve that exact blocking
            // diagnosis instead of re-attesting the rejected namespace as an inventory result.
            snapshot.errors.firstOrNull { it.code == "DRIVE_NAMESPACE_MISMATCH" }?.let { throw RejectedRestoreConfiguration(it) }
            snapshot
        }
    } catch (rejected: RejectedRestoreConfiguration) {
        RestoreSnapshot(errors = listOf(rejected.error))
    }

    private suspend fun readRestoreSnapshot(accessToken: String, config: DriveAppConfig): RestoreSnapshot {
        val warnings = mutableListOf<RestoreWarning>()
        val errors = mutableListOf<RestoreError>()

        if (managedDocumentDriveGateway is GoogleManagedDocumentDriveGateway) {
            try { GoogleDriveClient.validateStorageConfig(accessToken, config) }
            catch (e: Exception) {
                e.rethrowDriveControlFailure()
                return RestoreSnapshot(errors = listOf(RestoreError("DRIVE_NAMESPACE_MISMATCH",
                    e.message ?: "Drive-Konfiguration gehört nicht zu dieser App.", isBlocking = true)))
            }
        }

        if (config.schemaVersion > 1) {
            errors.add(RestoreError("UNSUPPORTED_SCHEMA", "Schema-Version ${config.schemaVersion} wird nicht unterstützt", isBlocking = true))
        }

        var propertyMetadata: PropertyMetadata? = null
        val metaFile = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "propertyMetadata")
        if (metaFile != null) {
            try {
                val json = managedDocumentDriveGateway.downloadJson(accessToken, metaFile.id)
                propertyMetadata = parsePropertyMetadata(json)
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                errors.add(RestoreError("PROPERTY_META_READ_ERROR", "Gesicherte Immobiliendaten sind beschädigt. Bitte prüfen.", isBlocking = true))
            }
        }

        var units = emptyList<WohneinheitStatus>()
        val unitsFile = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "units")
        if (unitsFile != null) {
            try {
                val json = managedDocumentDriveGateway.downloadJson(accessToken, unitsFile.id)
                units = parseWohneinheiten(json)
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                errors.add(RestoreError("UNITS_READ_ERROR", "Gesicherte Einheitsdaten sind beschädigt. Bitte prüfen.", isBlocking = true))
            }
        }

        var datevProfiles = emptyList<DatevProfile>()
        val datevFile = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "datevProfiles")
        if (datevFile != null) {
            try {
                val json = managedDocumentDriveGateway.downloadJson(accessToken, datevFile.id)
                val profile = deserializeDatevProfile(json)
                if (profile != null) datevProfiles = listOf(profile)
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                warnings.add(RestoreWarning("DATEV_READ_ERROR", "datevProfiles unlesbar: ${e.message}"))
            }
        }

        var aiLearnedRules = emptyList<LearnedVendorRule>()
        val rulesFile = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "aiLearnedRules")
        if (rulesFile != null) {
            try {
                val json = managedDocumentDriveGateway.downloadJson(accessToken, rulesFile.id)
                aiLearnedRules = parseLearnedRules(json)
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                warnings.add(RestoreWarning("AI_RULES_READ_ERROR", "aiLearnedRules unlesbar: ${e.message}"))
            }
        }

        val receipts = mutableListOf<PersistedReceipt>()
        val indexFile = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "receiptIndex")
        if (indexFile != null) {
            try {
                val indexRead = managedDocumentDriveGateway.downloadRestoreJson(accessToken, indexFile.id)
                val root = JSONObject(indexRead.json)
                val array = root.getJSONArray("entries")
                var indexEntries = mutableListOf<ReceiptIndexEntry>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    indexEntries.add(
                        ReceiptIndexEntry(
                            internalId = obj.optString("internalId", ""),
                            displayId = if (obj.isNull("displayId")) null else obj.optString("displayId"),
                            metadataFileId = obj.optString("metadataFileId", ""),
                            mainDriveFileId = obj.optString("mainDriveFileId", ""),
                            filelessLogbookEvidence = FilelessLogbookContract.read(obj),
                            aussteller = obj.optString("aussteller", ""),
                            rechnungsnummer = obj.optString("rechnungsnummer", ""),
                            datum = obj.optString("datum", ""),
                            bruttobetragCent = obj.optLong("bruttobetragCent", 0L),
                            hauptkategorie = obj.optString("hauptkategorie", ""),
                            unterkategorie = obj.optString("unterkategorie", ""),
                            wohneinheit = obj.optString("wohneinheit", ""),
                            massnahme = obj.optString("massnahme", ""),
                            pruefstatus = obj.optString("pruefstatus", ""),
                            freigabestatus = obj.optString("freigabestatus", ""),
                            exportstatus = obj.optString("exportstatus", ""),
                            syncStatus = obj.optString("syncStatus", "SYNCED"),
                            updatedAt = obj.optString("updatedAt", "")
                        )
                    )
                }
                indexEntries = sanitizeIndexEntries(indexEntries, accessToken).toMutableList()

                val seenInternalIds = mutableSetOf<String>()
                val seenMetadataFileIds = mutableSetOf<String>()
                var eligibleIndexEntryCount = 0
                val tombstones = getAllTombstonesFromDrive(accessToken, config)

                for (entry in indexEntries) {
                    val tombstone = tombstones[entry.internalId]
                    if (!RestoreEligibilityPolicy.shouldRestore(entry.syncStatus, tombstone?.status)) {
                        DiagnosticLog.i(TAG, "Beleg")
                        continue
                    }

                    eligibleIndexEntryCount++

                    if (entry.internalId.isBlank()) {
                        errors.add(RestoreError("BLANK_INTERNAL_ID", "Indexeintrag ohne internalId gefunden", isBlocking = true))
                        continue
                    }
                    if (!seenInternalIds.add(entry.internalId)) {
                        errors.add(RestoreError("DUPLICATE_INTERNAL_ID", "Doppelte internalId im Index: ${entry.internalId}", targetId = entry.internalId, isBlocking = true))
                    }
                    if (entry.metadataFileId.isBlank()) {
                        errors.add(RestoreError("MISSING_METADATA_FILE_ID", "Fehlende metadataFileId für Beleg '${entry.displayId ?: entry.internalId}'", targetId = entry.internalId, isBlocking = true))
                        continue
                    }
                    if (!seenMetadataFileIds.add(entry.metadataFileId)) {
                        errors.add(RestoreError("DUPLICATE_METADATA_FILE_ID", "Doppelte metadataFileId (${entry.metadataFileId}) für Beleg '${entry.displayId ?: entry.internalId}'", targetId = entry.internalId, isBlocking = true))
                    }

                    try {
                        val metadataRead = managedDocumentDriveGateway.downloadRestoreJson(accessToken, entry.metadataFileId)
                        val persisted = parsePersistedReceipt(metadataRead.json)
                        val unavailable = metadataRead.unavailableOriginalIds +
                            indexRead.unavailableOriginalIds.filter { it == entry.mainDriveFileId }
                        unavailable.forEach { _ ->
                            warnings.add(RestoreWarning("UNAVAILABLE_ORIGINAL",
                                "Originaldatei für Beleg '${persisted.displayId ?: persisted.aussteller ?: "ohne Belegnummer"}' nicht erreichbar (HTTP 404). Belegdaten und Dateiverweis bleiben erhalten.",
                                targetId = entry.internalId))
                        }
                        FilelessLogbookContract.validatePair(entry, persisted)

                        val candidate = persisted.toLocalReceipt(entry.metadataFileId)
                        val amountValid = persisted.bruttobetragCent != null &&
                            com.example.ui.ReceiptInputValidation.amount(
                                com.example.ui.GermanNumberInput.formatForInput(candidate.bruttobetrag)) != null &&
                            (candidate.bruttobetrag >= 0.0 || com.example.util.DatevMappingService.isCreditNote(candidate))
                        if (!amountValid) {
                            errors.add(RestoreError("INVALID_AMOUNT", "Ungültiger Bruttobetrag (${persisted.bruttobetragCent}) in Beleg '${persisted.displayId ?: persisted.internalId}'", targetId = persisted.internalId, isBlocking = true))
                        }

                        if (entry.mainDriveFileId.isBlank() && !FilelessLogbookContract.validIndex(entry)) {
                            warnings.add(RestoreWarning("MISSING_MAIN_DOC", "Hauptdokument fehlt für Beleg '${persisted.displayId ?: persisted.internalId}'", targetId = persisted.internalId))
                        }

                        receipts.add(
                            persisted.copy(
                                driveFileId = entry.mainDriveFileId,
                                metadataFileId = entry.metadataFileId
                            )
                        )
                    } catch (e: Exception) {
                        e.rethrowDriveControlFailure()
                        errors.add(RestoreError("UNREADABLE_METADATA_JSON", "Die gesicherten Daten für Beleg '${entry.displayId ?: entry.internalId}' sind unvollständig oder ungültig. Bitte prüfen.", targetId = entry.internalId, isBlocking = true))
                    }
                }

                if (eligibleIndexEntryCount != receipts.size) {
                    errors.add(
                        RestoreError(
                            "INDEX_COUNT_MISMATCH",
                            "Index enthält $eligibleIndexEntryCount wiederherstellbare Einträge, aber nur ${receipts.size} Metadatendateien wurden geladen",
                            isBlocking = true
                        )
                    )
                }
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                errors.add(RestoreError("INDEX_READ_ERROR", "receipt-index.json unlesbar: ${e.message}", isBlocking = true))
            }
        }

        val nowStr = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
        if (receipts.any { it.filelessLogbookEvidence != null }) {
            try {
                val supplemental = managedDocumentDriveGateway.findJsonFile(accessToken, config.systemFolderId, "supplementalBackup")
                    ?: throw IOException("Fahrtenbuch-Sicherung für dateilose Belege fehlt.")
                FilelessLogbookContract.validateSupplemental(receipts,
                    JSONObject(managedDocumentDriveGateway.downloadJson(accessToken, supplemental.id)))
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                errors.add(RestoreError("FILELESS_LOGBOOK_MISMATCH", e.message ?: "Fahrtnachweis ist unvollständig.", isBlocking = true))
            }
        }

        return RestoreSnapshot(
            schemaVersion = config.schemaVersion,
            createdAt = nowStr,
            propertyMetadata = propertyMetadata,
            units = units,
            datevProfiles = datevProfiles,
            aiLearnedRules = aiLearnedRules,
            receipts = receipts,
            warnings = warnings,
            errors = errors
        )
    }

    suspend fun executeFullDriveRestore(
        accessToken: String,
        config: DriveAppConfig,
        requestedMode: RestoreMode = RestoreMode.REPLACE_FULL
    ): DriveRestoreReport {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val nowStr = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
        // Empty receipts do not mean empty properties, bank assignments, trips or preferences.
        val mode = requestedMode

        if (mode == RestoreMode.CANCEL) {
            return DriveRestoreReport(
                timestamp = nowStr,
                errorCount = 1,
                errors = listOf("Wiederherstellung durch Nutzer abgebrochen."),
                isSuccess = false
            )
        }

        var journal = RestoreJournal(
            restoreId = java.util.UUID.randomUUID().toString(),
            startedAt = nowStr,
            mode = mode.name,
            phase = FullRestorePhase.DOWNLOAD.name
        )
        saveRestoreJournal(journal)

        val snapshot = try {
            buildRestoreSnapshot(accessToken, config)
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            RestoreSnapshot(errors = listOf(RestoreError("INVENTORY_READ_ERROR",
                "Drive-Bestand konnte nicht vollständig geprüft werden. Es wurden keine Daten übernommen.", isBlocking = true)))
        }

        journal = journal.copy(phase = FullRestorePhase.VALIDATION.name, snapshotReceiptCount = snapshot.receipts.size)
        saveRestoreJournal(journal)

        val blockingErrors = snapshot.errors.filter { it.isBlocking }
        if (blockingErrors.isNotEmpty()) {
            val errMsgs = blockingErrors.map { "${it.code}: ${it.message}" } + snapshot.warnings.map { "Warnung: ${it.message}" }
            journal = journal.copy(phase = "FAILED", error = errMsgs.joinToString("; "))
            saveRestoreJournal(journal)
            return DriveRestoreReport(
                timestamp = nowStr,
                errorCount = errMsgs.size,
                errors = errMsgs,
                isSuccess = false
            )
        }

        val sourceIds = snapshot.receipts.mapNotNull { it.receiptId }
        if (sourceIds.distinct().size != sourceIds.size || (mode == RestoreMode.MERGE && snapshot.receipts.any { incoming ->
            val occupied = incoming.receiptId?.let { localRepository.getReceiptById(it) }
            occupied != null && occupied.internalId != incoming.internalId &&
                !(incoming.driveFileId.isNotBlank() && occupied.driveFileId == incoming.driveFileId)
        })) {
            return DriveRestoreReport(timestamp = nowStr, errorCount = 1,
                errors = listOf("Gesicherte Beleg-IDs stehen im Konflikt mit vorhandenen Daten. Bitte prüfen; es wurden keine Daten übernommen."), isSuccess = false)
        }
        journal = journal.copy(phase = FullRestorePhase.CORE_IMPORT.name)
        saveRestoreJournal(journal)

        val db = AppDatabase.getDatabase(context, CoroutineScope(Dispatchers.IO))
        var receiptsRestored = 0
        var mainDocsLinked = 0
        var metadataFilesLoaded = snapshot.receipts.size
        var itemsRestored = 0
        var splitsRestored = 0
        var proposalsRestored = 0
        var exportsRestored = 0

        try {
            db.withTransaction {
                // Receipt indexing may create/update document rows during import. Conflict
                // evidence must refer to actual local metadata before this restore started.
                val localOriginalsBefore = localRepository.getAllManagedDocuments().associateBy { it.documentId }
                if (mode == RestoreMode.REPLACE_FULL) {
                    localRepository.clearCoreRestoreRelevantTables()
                }

                snapshot.propertyMetadata?.let {
                    restorePropertyMetadata(it, mode)
                }

                for (persisted in snapshot.receipts) {
                    val restoredReceipt = persisted.toLocalReceipt(persisted.metadataFileId).copy(
                        syncStatus = "SYNCED",
                        lastSyncedAt = nowStr,
                        isArchivedToDrive = true
                    )
                    val resolution = localRepository.upsertRestoredReceipt(restoredReceipt, mode, preserveIncomingId = persisted.receiptId != null)
                    receiptsRestored++

                    if (!restoredReceipt.driveFileId.isNullOrBlank()) {
                        mainDocsLinked++
                    }

                    for (doc in persisted.documents) {
                        val mapped = doc.copy(receiptInternalId = resolution.receipt.internalId)
                        val current = localRepository.getDocumentsForReceipt(mapped.receiptInternalId).firstOrNull { it.id == mapped.id }
                        if (mode != RestoreMode.MERGE || current == null) localRepository.insertDocument(mapped)
                    }
                    restoreReceiptOriginalMetadata(persisted.internalId, resolution.receipt,
                        persisted.originalDocuments, mode, localOriginalsBefore)

                    itemsRestored += persisted.positionen.size
                    splitsRestored += persisted.allocations.size
                    proposalsRestored += persisted.bookingProposals.size

                    if (!persisted.exportstatus.isNullOrBlank() && persisted.exportstatus != "EXPORTBEREIT") {
                        exportsRestored++
                    }
                }

                if (mode == RestoreMode.REPLACE_FULL || mode == RestoreMode.REPLACE_EMPTY) {
                    val importedCount = localRepository.getAllReceiptsList().size
                    check(importedCount == snapshot.receipts.size) {
                        "Nachkontrolle fehlgeschlagen: Erwartet ${snapshot.receipts.size} Belege, in DB $importedCount"
                    }
                }
            }
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Room Transaction error during restore")
            journal = journal.copy(phase = "FAILED", error = "Room Transaktion fehlgeschlagen: ${e.message}")
            saveRestoreJournal(journal)
            return DriveRestoreReport(
                timestamp = nowStr,
                errorCount = 1,
                errors = listOf("Kritischer Fehler bei Room-Transaktion (Rollback durchgeführt): ${e.message}"),
                isSuccess = false
            )
        }

        journal = journal.copy(phase = FullRestorePhase.CORE_VERIFY.name, importedReceiptCount = receiptsRestored)
        saveRestoreJournal(journal)

        try {
            if (snapshot.units.isNotEmpty()) {
                saveWohneinheitenToPrefs(snapshot.units, mode, snapshot.propertyMetadata?.propertyId ?: StableDocumentIdentity.LEGACY_PROPERTY_ID)
            }
            if (snapshot.datevProfiles.isNotEmpty() && (mode != RestoreMode.MERGE ||
                !com.example.data.PersistentPreferenceInventory.open(context, "datev_kanzleiprofil_prefs").contains("active_profile_json"))) {
                DatevProfileService.saveActiveProfile(context, snapshot.datevProfiles.first())
            }
            if (snapshot.aiLearnedRules.isNotEmpty()) {
                saveLearnedRulesToPrefs(snapshot.aiLearnedRules, mode)
            }
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.w(TAG, "Warnung beim Schreiben der SharedPreferences nach Restore")
        }

        journal = journal.copy(phase = FullRestorePhase.COMPLETE.name, completedAt = nowStr)
        saveRestoreJournal(journal)

        val reportErrors = snapshot.warnings.map { "Warnung: ${it.message}" }
        return DriveRestoreReport(
            timestamp = nowStr,
            propertiesRestored = if (snapshot.propertyMetadata != null) 1 else 0,
            unitsRestored = snapshot.units.size,
            receiptsRestored = receiptsRestored,
            mainDocsLinked = mainDocsLinked,
            metadataFilesLoaded = metadataFilesLoaded,
            itemsRestored = itemsRestored,
            splitsRestored = splitsRestored,
            proposalsRestored = proposalsRestored,
            exportsRestored = exportsRestored,
            datevProfilesRestored = snapshot.datevProfiles.size,
            learnedRulesRestored = snapshot.aiLearnedRules.size,
            errorCount = reportErrors.size,
            errors = reportErrors,
            isSuccess = true
        )
      }
    }

    internal suspend fun restoreReceiptOriginalMetadata(
        sourceReceiptId: String,
        resolvedReceipt: Receipt,
        originals: List<ManagedDocument>,
        mode: RestoreMode,
        localOriginalsBefore: Map<String, ManagedDocument>
    ) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        originals.forEach { original ->
            val mapped = original.copy(receiptInternalId = resolvedReceipt.internalId,
                documentId = if (original.documentId == StableDocumentIdentity.receiptDocumentId(sourceReceiptId))
                    StableDocumentIdentity.receiptDocumentId(resolvedReceipt.internalId) else original.documentId,
                propertyId = resolvedReceipt.propertyId)
            localRepository.upsertManagedDocument(SupplementalDriveBackup.mergeManagedDocument(
                context, localOriginalsBefore[mapped.documentId], mapped, mode))
        }
      }
    }

    suspend fun auditOriginalReceipts(
        accessToken: String,
        config: DriveAppConfig
    ): OriginalReceiptAuditReport {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val nowStr = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
        DiagnosticLog.i(TAG, "Starting read-only Originalbelege Magic-Bytes Audit...")

        val auditItems = mutableListOf<OriginalReceiptAuditItem>()

        // 1. Fetch index file from Drive
        val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex")
        data class AuditCandidate(
            val internalId: String,
            val displayId: String?,
            val metadataFileId: String,
            val mainDriveFileId: String,
            val aussteller: String?,
            val datum: String?,
            val filelessLogbookEvidence: String? = null
        )

        val indexEntries = mutableListOf<AuditCandidate>()

        if (indexFile != null) {
            try {
                val jsonStr = GoogleDriveClient.downloadJson(accessToken, indexFile.id)
                val root = JSONObject(jsonStr)
                val array = root.optJSONArray("entries") ?: JSONArray()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    indexEntries.add(
                        AuditCandidate(
                            internalId = obj.optString("internalId"),
                            displayId = if (obj.isNull("displayId")) null else obj.optString("displayId"),
                            metadataFileId = obj.optString("metadataFileId"),
                            mainDriveFileId = obj.optString("mainDriveFileId"),
                            filelessLogbookEvidence = FilelessLogbookContract.read(obj),
                            aussteller = if (obj.isNull("aussteller")) null else obj.optString("aussteller"),
                            datum = if (obj.isNull("datum")) null else obj.optString("datum")
                        )
                    )
                }
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                DiagnosticLog.e(TAG, "Error downloading index file for audit")
            }
        }

        // Get all local DB receipts to complement metadata
        val localReceipts = localRepository.getAllReceiptsList().associateBy { it.internalId }

        if (indexEntries.isEmpty()) {
            for (local in localReceipts.values) {
                if (!local.driveFileId.isNullOrBlank()) {
                    indexEntries.add(
                        AuditCandidate(
                            internalId = local.internalId,
                            displayId = local.getEffectiveDisplayId(),
                            metadataFileId = local.driveMetadataFileId ?: "",
                            mainDriveFileId = local.driveFileId ?: "",
                            aussteller = local.aussteller,
                            datum = local.datum
                        )
                    )
                }
            }
        }

        // Process each receipt index entry (100% READ-ONLY)
        for (entry in indexEntries) {
            if (entry.filelessLogbookEvidence != null) {
                val verified = runCatching {
                    val persisted = parsePersistedReceipt(GoogleDriveClient.downloadJson(accessToken, entry.metadataFileId))
                    require(entry.mainDriveFileId.isBlank() && entry.internalId == persisted.internalId &&
                        entry.filelessLogbookEvidence == persisted.filelessLogbookEvidence)
                }.isSuccess
                if (verified) continue // No original exists or is required; never manufacture one.
            }
            val internalId = entry.internalId
            val localMatch = localReceipts[internalId]

            val rawDisplayId = entry.displayId ?: localMatch?.getEffectiveDisplayId() ?: "BLG-UNBEKANNT"
            val displayId = if (rawDisplayId.startsWith("BLG-BLG-")) rawDisplayId.substring(4) else rawDisplayId
            val aussteller = entry.aussteller ?: localMatch?.aussteller ?: "Unbekannter Lieferant"
            val datum = entry.datum ?: localMatch?.datum ?: ""
            val mainDriveFileId = entry.mainDriveFileId

            val storedMime = localMatch?.originalMimeType ?: "application/pdf"
            val storedFilename = localMatch?.storedFilename ?: "beleg.pdf"

            if (mainDriveFileId.isBlank()) {
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = "",
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = "Keine Datei",
                        detectedMimeType = "",
                        detectedExtension = "",
                        sizeBytes = 0L,
                        status = AuditStatus.RED,
                        cause = "Keine mainDriveFileId im Belegindex hinterlegt."
                    )
                )
                continue
            }

            // Fetch file info and partial magic bytes header from Drive
            val fileInfo = GoogleDriveClient.fetchDriveFileInfoAndHeader(accessToken, mainDriveFileId, maxHeaderBytes = 2048)

            if (!fileInfo.isReachable) {
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = mainDriveFileId,
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = "Nicht erreichbar",
                        detectedMimeType = "",
                        detectedExtension = "",
                        sizeBytes = 0L,
                        status = AuditStatus.RED,
                        cause = "Datei in Google Drive nicht erreichbar (${fileInfo.errorMessage ?: "404 Not Found"})."
                    )
                )
                continue
            }

            if (fileInfo.sizeBytes == 0L) {
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = mainDriveFileId,
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = "Leere Datei",
                        detectedMimeType = "",
                        detectedExtension = "",
                        sizeBytes = 0L,
                        status = AuditStatus.RED,
                        cause = "Datei ist leer (0 Bytes) in Google Drive."
                    )
                )
                continue
            }

            // Detect format via Magic Bytes
            val detection = detectMagicBytesFormat(fileInfo.headerBytes)

            if (!detection.isValidReceiptFormat) {
                val causeMsg = if (detection.formatName.contains("JSON")) {
                    "Datei ist eine Test-/JSON-Datei anstelle eines echten Originalbelegs (z. B. E2E Testbeleg)."
                } else {
                    "Ungültiges oder nicht zugelassenes Dateiformat: ${detection.formatName}."
                }
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = mainDriveFileId,
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = detection.formatName,
                        detectedMimeType = detection.standardMimeType,
                        detectedExtension = detection.standardExtension,
                        sizeBytes = fileInfo.sizeBytes,
                        status = AuditStatus.RED,
                        cause = causeMsg
                    )
                )
                continue
            }

            // Valid receipt format detected (PDF, JPEG, PNG, WEBP) -> Check MIME and extension compatibility
            val mimeMatches = storedMime.equals(detection.standardMimeType, ignoreCase = true) ||
                    (detection.standardMimeType == "image/jpeg" && storedMime.equals("image/jpg", ignoreCase = true))
            val extMatches = storedFilename.endsWith(".${detection.standardExtension}", ignoreCase = true) ||
                    (detection.standardExtension == "jpg" && storedFilename.endsWith(".jpeg", ignoreCase = true))

            if (!mimeMatches || !extMatches) {
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = mainDriveFileId,
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = detection.formatName,
                        detectedMimeType = detection.standardMimeType,
                        detectedExtension = detection.standardExtension,
                        sizeBytes = fileInfo.sizeBytes,
                        status = AuditStatus.YELLOW,
                        cause = "Dateiformat ist ${detection.formatName}, aber gespeicherter MIME-Typ ist '$storedMime' (Dateiname: '$storedFilename')."
                    )
                )
            } else {
                auditItems.add(
                    OriginalReceiptAuditItem(
                        internalId = internalId,
                        displayId = displayId,
                        aussteller = aussteller,
                        datum = datum,
                        mainDriveFileId = mainDriveFileId,
                        storedMimeType = storedMime,
                        storedFilename = storedFilename,
                        detectedFormatName = detection.formatName,
                        detectedMimeType = detection.standardMimeType,
                        detectedExtension = detection.standardExtension,
                        sizeBytes = fileInfo.sizeBytes,
                        status = AuditStatus.GREEN,
                        cause = "Gültiger Originalbeleg (${detection.formatName}, ${String.format(Locale.GERMANY, "%.1f", fileInfo.sizeBytes / 1024.0)} KB)."
                    )
                )
            }
        }

        val validCount = auditItems.count { it.status == AuditStatus.GREEN }
        val warningCount = auditItems.count { it.status == AuditStatus.YELLOW }
        val invalidCount = auditItems.count { it.status == AuditStatus.RED }

        return OriginalReceiptAuditReport(
            totalChecked = auditItems.size,
            validCount = validCount,
            warningCount = warningCount,
            invalidCount = invalidCount,
            items = auditItems,
            timestamp = nowStr
        )
      }
    }

    suspend fun correctReceiptMetadata(
        accessToken: String,
        config: DriveAppConfig,
        internalId: String,
        newMimeType: String,
        newFilename: String
    ): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val local = localRepository.getAllReceiptsList().find { it.internalId == internalId } ?: return false
        val updated = local.copy(
            originalMimeType = newMimeType,
            storedFilename = newFilename
        )
        localRepository.insert(updated)
        if (accessToken.isNotBlank()) {
            syncReceiptToDrive(accessToken, config, updated)
        }
        return true
      }
    }

    suspend fun downloadDocumentOnDemand(accessToken: String, receipt: Receipt, forceRemote: Boolean = false): String {
        OfflineBackupCoordinator.shared.beginWrite().use {
        localRepository.requireUniqueReceiptIdentity(receipt)
            val documents = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == receipt.internalId }
            val references = localRepository.getDocumentsForReceipt(receipt.internalId)
            if (documents.isNotEmpty() || references.size > 1) {
                return downloadReceiptOriginals(accessToken, receipt, documents, references, forceRemote = forceRemote)
            }
            val fileId = receipt.driveFileId ?: throw Exception("Keine Drive-ID für diesen Beleg vorhanden.")
            try {
                val fileBytes = managedDocumentDriveGateway.downloadFileBytes(accessToken, fileId)
                    ?: throw Exception("Datei in Google Drive nicht gefunden oder unlesbar.")

                if (fileBytes.isEmpty()) {
                    throw Exception("Geleerte Datei (0 Bytes) aus Google Drive erhalten.")
                }

                // Detect real format via magic bytes
                var detectedExt: String? = null
                var detectedFormatName = "Unbekannt"
                val header = fileBytes.take(16).toByteArray()
                val hex = header.joinToString(" ") { b -> "%02X".format(b) }

                if (header.size >= 4 && header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
                    detectedExt = "pdf"
                    detectedFormatName = "PDF"
                } else if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
                    detectedExt = "jpg"
                    detectedFormatName = "JPEG"
                } else if (header.size >= 8 && header.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
                    detectedExt = "png"
                    detectedFormatName = "PNG"
                } else if (header.size >= 12 && header.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
                    detectedExt = "webp"
                    detectedFormatName = "WEBP"
                }

                val mime = receipt.originalMimeType ?: ""
                val ext = detectedExt ?: when {
                    mime.contains("pdf", ignoreCase = true) -> "pdf"
                    mime.contains("png", ignoreCase = true) -> "png"
                    mime.contains("jpeg", ignoreCase = true) || mime.contains("jpg", ignoreCase = true) -> "jpg"
                    mime.contains("webp", ignoreCase = true) -> "webp"
                    mime.contains("xml", ignoreCase = true) -> "xml"
                    mime.contains("text/plain", ignoreCase = true) -> "txt"
                    else -> "bin"
                }

                // Generate filename based on actual extension
                var filename = receipt.storedFilename
                if (filename.isNullOrEmpty() || (detectedExt != null && !filename.endsWith(".$detectedExt", ignoreCase = true))) {
                    val base = filename?.substringBeforeLast(".") ?: "original"
                    filename = "$base.$ext"
                }

                val targetFile = ReceiptOriginalStorage(context).storeDownloadedVersion(fileBytes, filename)

                // Make sure we only update the local fields, not anything that would trigger sync
                val updatedReceipt = receipt.copy(imageUrl = LocalOriginalPath.store(context, targetFile),
                    lastSyncedAt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()))
                localRepository.insert(updatedReceipt)
                return targetFile.absolutePath
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                DiagnosticLog.e(TAG, "Error downloading document on demand for fileId")
                throw e
            }
        }
    }

    internal suspend fun downloadReceiptOriginals(
        accessToken: String,
        receipt: Receipt,
        knownDocuments: List<ManagedDocument>? = null,
        references: List<ReceiptDocumentReference>? = null,
        forceRemote: Boolean = false
    ): String {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val candidates = (knownDocuments ?: localRepository.getAllManagedDocuments().filter { it.receiptInternalId == receipt.internalId }).toMutableList()
            (references ?: localRepository.getDocumentsForReceipt(receipt.internalId)).forEachIndexed { index, reference ->
                if (candidates.none { it.driveFileId == reference.driveFileId }) {
                    candidates += ManagedDocument(
                        documentId = if (reference.role == ReceiptDocumentRole.MAIN_RECEIPT.name)
                            StableDocumentIdentity.receiptDocumentId(receipt.internalId) else reference.id,
                        receiptInternalId = receipt.internalId, propertyId = receipt.propertyId,
                        originalFilename = reference.filename, storedFilename = reference.filename,
                        mimeType = reference.mimeType, driveFileId = reference.driveFileId,
                        driveFolderId = reference.driveFolderId, fileSizeBytes = reference.sizeBytes ?: 0L,
                        createdAt = reference.createdAt, documentDate = receipt.datum,
                        source = DocumentSource.RECEIPT.name,
                        extractedFieldsJson = JSONObject().put("_receiptOriginalOrder", if (reference.role == "MAIN_RECEIPT") 0 else index + 1).toString()
                    )
                }
            }
            check(candidates.isNotEmpty()) { "Keine Originalreferenzen für diesen Beleg vorhanden." }
            val downloaded = ReceiptOriginalChain.ordered(candidates).map { document ->
                val local = document.localUri.takeIf(String::isNotBlank)?.let {
                    runCatching { LocalOriginalPath.resolve(context, it) }.getOrNull()
                }
                val reuseLocal = local?.isFile == true && !forceRemote
                val bytes = if (reuseLocal) requireNotNull(local).readBytes() else {
                    val fileId = document.driveFileId ?: error("Eine Originalseite besitzt keine gesicherte Dateireferenz.")
                    managedDocumentDriveGateway.downloadFileBytes(accessToken, fileId)
                        ?: error("Eine Originalseite konnte nicht aus Google Drive geladen werden.")
                }
                check(bytes.isNotEmpty()) { "Eine Originalseite ist leer." }
                val sha = getSha256(bytes)
                check(document.sha256.isBlank() || document.sha256 == sha) { "Prüfsumme einer Originalseite stimmt nicht überein." }
                val targetPath = if (reuseLocal) document.localUri else
                    ReceiptOriginalStorage(context).storeDownloadedOriginal(document, bytes).localUri
                document.copy(localUri = targetPath, sha256 = sha, fileSizeBytes = bytes.size.toLong())
            }
            // All pages have passed validation before any receipt reference is changed.
            downloaded.forEach { localRepository.upsertManagedDocument(it) }
            val current = localRepository.getReceiptByInternalId(receipt.internalId) ?: receipt
            val paths = com.example.data.ReceiptOriginalChain.encodePaths(downloaded.map { it.localUri })
            if (current.imageUrl != paths) localRepository.insert(current.copy(imageUrl = paths))
            return LocalOriginalPath.resolve(context, downloaded.first().localUri).absolutePath
        }
    }

    suspend fun runFullRestoreEndToEndTest(accessToken: String, config: DriveAppConfig): DriveRestoreReport {
      OfflineBackupCoordinator.shared.beginWrite().use {
        DiagnosticLog.d(TAG, "Starting E2E Non-Destructive Restore Test...")
        val snapshot = buildRestoreSnapshot(accessToken, config)
        val blockingErrors = snapshot.errors.filter { it.isBlocking }
        if (blockingErrors.isNotEmpty()) {
            return DriveRestoreReport(
                timestamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date()),
                errorCount = blockingErrors.size,
                errors = blockingErrors.map { "${it.code}: ${it.message}" },
                isSuccess = false
            )
        }

        val localCountBefore = localRepository.getAllReceiptsList().size
        DiagnosticLog.d(TAG, "Non-destructive dry-run snapshot test succeeded. Local count")

        // A dry run must never import, replace, or otherwise mutate local data.
        // Report the validated snapshot contents without invoking executeFullDriveRestore.
        return DriveRestoreReport(
            timestamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date()),
            propertiesRestored = if (snapshot.propertyMetadata != null) 1 else 0,
            unitsRestored = snapshot.units.size,
            receiptsRestored = snapshot.receipts.size,
            mainDocsLinked = snapshot.receipts.count { receipt ->
                receipt.driveFileId.isNotBlank() || receipt.documents.isNotEmpty()
            },
            metadataFilesLoaded = snapshot.receipts.size,
            itemsRestored = snapshot.receipts.sumOf { it.positionen.size },
            splitsRestored = snapshot.receipts.sumOf { it.allocations.size },
            proposalsRestored = snapshot.receipts.sumOf { it.bookingProposals.size },
            exportsRestored = snapshot.exportRuns.size,
            datevProfilesRestored = snapshot.datevProfiles.size,
            learnedRulesRestored = snapshot.aiLearnedRules.size,
            errorCount = 0,
            errors = snapshot.warnings.map { "Warnung: ${it.message}" },
            isSuccess = true
        )
      }
    }

    suspend fun restoreReceiptsFromDrive(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val report = executeFullDriveRestore(accessToken, config)
        return report.isSuccess
      }
    }

    /** Reversible local retirement of the exact synthetic row written by the legacy probe. */
    internal suspend fun retireLegacyDriveDiagnostic() {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val row = localRepository.getReceiptById(999999) ?: return
        if (!isLegacyDriveDiagnostic(row) || row.deletionStatus == "DELETED") return
        localRepository.insert(row.copy(deletionStatus = "DELETED", syncStatus = "SYNCED", syncError = null,
            deletedAt = java.time.Instant.now().toString(), deletedBy = "Drive-Diagnose",
            deletionReason = "Technischer Testbeleg der früheren Drive-Prüfung; keine Buchung. Datensatz bleibt lokal erhalten."))
      }
    }

    internal fun isLegacyDriveDiagnostic(row: Receipt): Boolean = row.id == 999999 &&
        row.displayId.orEmpty().startsWith("TEST-BLG-") && row.aussteller == "Test Baustoffhandel GmbH" &&
        row.beschreibung == "E2E Testbeleg für Google Drive Speichertest" && row.bruttobetrag == 119.0 && row.uhrzeit == "12:00"

    suspend fun testDriveReceiptStorage(accessToken: String, config: DriveAppConfig): DriveReceiptTestResult = try {
      OfflineBackupCoordinator.shared.beginWrite().use {
        GoogleDriveClient.validateStorageConfig(accessToken, config)
        val folder = GoogleDriveClient.getOrCreateFolder(accessToken, "drive-diagnostics", config.systemFolderId)
            ?: throw IOException("Diagnoseordner konnte nicht bereitgestellt werden.")
        val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            java.io.ByteArrayOutputStream().use { output ->
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
        val originalId = GoogleDriveClient.writeDiagnosticFile(accessToken, folder, false, bytes)
        val downloaded = GoogleDriveClient.downloadFileBytes(accessToken, originalId)
            ?: throw IOException("Diagnosedatei konnte nicht zurückgelesen werden.")
        require(downloaded.contentEquals(bytes)) { "Diagnosedatei stimmt nach Upload nicht überein." }
        val json = JSONObject().put("probeVersion", 1).put("purpose", "drive-diagnostic-only")
            .put("mainDriveFileId", originalId).put("sha256", getSha256(bytes)).toString()
        val metadataId = GoogleDriveClient.writeDiagnosticFile(accessToken, folder, true, json.toByteArray(Charsets.UTF_8))
        val restored = JSONObject(GoogleDriveClient.downloadJson(accessToken, metadataId))
        require(restored.getString("purpose") == "drive-diagnostic-only" &&
            restored.getString("mainDriveFileId") == originalId && restored.getString("sha256") == getSha256(bytes)) {
            "Diagnose-Metadaten stimmen nach Upload nicht überein."
        }
        DriveReceiptTestResult(success = true, testInternalId = "drive-diagnostic-v1",
            mainDriveFileId = originalId, metadataFileId = metadataId,
            metadataPath = "_BelegApp-Daten/drive-diagnostics/drive-probe.json")
      }
    } catch (e: Exception) {
        e.rethrowDriveControlFailure()
        DriveReceiptTestResult(success = false,
            errorMessage = "Drive-Schreib-/Lesetest: ${DriveConnectionFailure.from(e).message}")
    }

    suspend fun getDriveAppConfig(accessToken: String): DriveAppConfig? {
        return when (val initRes = initializeDriveStorage(accessToken)) {
            is DriveInitializationResult.SuccessLoadedExisting -> initRes.config
            is DriveInitializationResult.SuccessCreatedNew -> initRes.config
            else -> null
        }
    }

    /** Loads existing Drive configuration without creating folders or restoring local data. */
    suspend fun getExistingDriveAppConfigReadOnly(accessToken: String): DriveAppConfig? {
        val systemFolder = GoogleDriveClient.findAppDataFolder(accessToken) ?: return null
        val configFile = GoogleDriveClient.findFileByAppProperty(accessToken, systemFolder.id, "appConfig", failOnError = true) ?: return null
        return try {
            parseDriveAppConfig(GoogleDriveClient.downloadJson(accessToken, configFile.id)).also {
                GoogleDriveClient.validateStorageConfig(accessToken, it)
            }
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Bestehende Drive-Konfiguration konnte nicht gelesen werden")
            null
        }
    }

    private fun extractYear(datum: String): String {
        return datum.trim().split("-", ".", "/").firstOrNull { it.length == 4 }
            ?: if (datum.length >= 4) datum.take(4) else "2026"
    }

    fun generateStandardizedReceiptFilename(receipt: Receipt, extension: String): String {
        return DocumentFilenameGenerator.receipt(receipt, extension)
    }

    suspend fun upsertReceiptMetadata(accessToken: String, config: DriveAppConfig, receipt: Receipt): String? =
        upsertReceiptMetadata(accessToken, config, receipt, null)

    private suspend fun upsertReceiptMetadata(
        accessToken: String,
        config: DriveAppConfig,
        receipt: Receipt,
        sourceSnapshot: com.example.api.DriveJsonSnapshot?
    ): String? = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.METADATA, receipt.internalId,
        outcome = { id: String? -> if (id == null) com.example.api.DriveSyncOutcome.FAILED else com.example.api.DriveSyncOutcome.SUCCESS }) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val mutex = getMetadataMutex(receipt.internalId)
        mutex.withLock {
            try {
                // 1. Get the latest state of the receipt from the database
                val currentReceipt = localRepository.getReceiptById(receipt.id) ?: receipt
                if (currentReceipt.driveAuthoredState() != receipt.driveAuthoredState())
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                var driveMetadataFileId = currentReceipt.driveMetadataFileId

                // 2. Prepare metadata content
                val filelessEvidence = filelessEvidenceFor(currentReceipt)
                val allDocs = localRepository.getDocumentsForReceipt(currentReceipt.internalId)
                val originals = localRepository.getAllManagedDocuments().filter { it.receiptInternalId == currentReceipt.internalId }
                val persistedReceipt = PersistedReceipt(
                    schemaVersion = 2,
                    filelessLogbookEvidence = filelessEvidence,
                    receiptId = currentReceipt.id,
                    zahlungsart = currentReceipt.zahlungsart, zahlungsartQuelle = currentReceipt.zahlungsartQuelle,
                    zahlungsartConfidence = currentReceipt.zahlungsartConfidence,
                    unitId = currentReceipt.unitId, exportlaufId = currentReceipt.exportlaufId,
                    kontoNr = currentReceipt.kontoNr, isEigenleistungSanierung = currentReceipt.isEigenleistungSanierung,
                    uhrzeit = currentReceipt.uhrzeit, mieter = currentReceipt.mieter,
                    deletionStatus = currentReceipt.deletionStatus, deletedAt = currentReceipt.deletedAt,
                    deletedBy = currentReceipt.deletedBy, deletionId = currentReceipt.deletionId,
                    deletionReason = currentReceipt.deletionReason,
                    beschreibung = currentReceipt.beschreibung,
                    revision = (currentReceipt.driveRevision ?: 0L) + 1L,
                    internalId = currentReceipt.internalId,
                    displayId = currentReceipt.displayId,
                    documents = if (filelessEvidence == null) allDocs else emptyList(),
                    originalDocuments = if (filelessEvidence == null) originals else emptyList(),
                    driveFileId = currentReceipt.driveFileId ?: "",
                    driveFolderId = currentReceipt.driveFolderId,
                    filename = currentReceipt.storedFilename ?: "",
                    mimeType = currentReceipt.originalMimeType ?: "",
                    aussteller = currentReceipt.aussteller,
                    rechnungsnummer = "",
                    datum = currentReceipt.datum,
                    nettobetragCent = currentReceipt.bruttobetrag.toCent() - (currentReceipt.bruttobetrag * 0.19).toCent(),
                    steuerbetragCent = (currentReceipt.bruttobetrag * 0.19).toCent(),
                    bruttobetragCent = currentReceipt.bruttobetrag.toCent(),
                    hauptkategorie = currentReceipt.hauptkategorie,
                    unterkategorie = currentReceipt.unterkategorie,
                    wohneinheit = currentReceipt.wohneinheit,
                    propertyId = currentReceipt.propertyId,
                    massnahme = "",
                    positionen = currentReceipt.getPositionenList().toPersistedItems(),
                    allocations = AccountingApprovalJson.decodeAllocations(currentReceipt.allocationsJson),
                    bookingProposals = AccountingApprovalJson.decodeBookingProposals(currentReceipt.bookingProposalsJson),
                    rawAllocationsJson = currentReceipt.allocationsJson,
                    rawBookingProposalsJson = currentReceipt.bookingProposalsJson,
                    zahlungsstatus = "BEZAHLT",
                    zahlungsdatum = currentReceipt.datum,
                    zahlungsreferenz = "",
                    pruefstatus = currentReceipt.pruefstatus,
                    freigabestatus = currentReceipt.freigabestatus,
                    exportstatus = currentReceipt.exportStatus,
                    createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date()),
                    updatedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date()),
                    lastSyncedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).format(Date())
                )

                val metadataFilename = "${persistedReceipt.internalId}.json"

                // 3. Search on Drive if ID is not known locally
                if (driveMetadataFileId.isNullOrEmpty()) {
                    driveMetadataFileId = managedDocumentDriveGateway.findReceiptJsonFile(accessToken, config.receiptsFolderId, currentReceipt.internalId)
                }
                val source = sourceSnapshot ?: driveMetadataFileId?.takeIf {
                    managedDocumentDriveGateway is GoogleManagedDocumentDriveGateway
                }?.let { GoogleDriveClient.downloadSyncJsonSnapshot(accessToken, it) }
                if (source != null) {
                    val remote = parsePersistedReceipt(source.read.json)
                    if (remote.internalId != currentReceipt.internalId || remote.driveFileId != currentReceipt.driveFileId.orEmpty())
                        throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.NAMESPACE)
                    if (!currentReceipt.driveMetadataFileId.isNullOrBlank() && currentReceipt.driveMetadataFileId != source.fileId)
                        throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                    // A lost CREATE acknowledgement can leave this one technical ID unbound.
                    // Body identity, original ID and authored data must still match exactly.
                    val same = comparableReceipt(currentReceipt.copy(driveMetadataFileId = source.fileId), remote.schemaVersion < 2) ==
                        comparableReceipt(remote.toLocalReceipt(source.fileId), remote.schemaVersion < 2) &&
                        com.example.api.canonicalDriveJson(ReceiptOriginalChain.metadataJson(originals)) ==
                        com.example.api.canonicalDriveJson(ReceiptOriginalChain.metadataJson(remote.originalDocuments)) && allDocs == remote.documents
                    if (same) {
                        val latest = localRepository.getReceiptById(currentReceipt.id) ?: currentReceipt
                        localRepository.updateDriveSyncFields(latest.copy(driveMetadataFileId = source.fileId, driveRevision = remote.revision))
                        return@withLock source.fileId
                    }
                    if (remote.revision != currentReceipt.driveRevision)
                        throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                }
                val updatedJson = if (source != null) {
                    val previous = JSONObject(source.read.json)
                    val next = JSONObject(persistedReceipt.toJson())
                    // Preserve cloud fields with no editable local Receipt representation.
                    val fields = setOf("schemaVersion", "filelessLogbookEvidence", "revision", "receiptId", "unitId", "exportlaufId", "kontoNr", "isEigenleistungSanierung",
                        "uhrzeit", "mieter", "deletionStatus", "deletedAt", "deletedBy", "deletionId", "deletionReason", "displayId",
                        "driveFileId", "driveFolderId", "filename", "mimeType", "documents", "originalDocuments", "aussteller", "beschreibung",
                        "datum", "bruttobetragCent", "hauptkategorie", "unterkategorie", "wohneinheit", "propertyId", "positionen",
                        "allocations", "bookingProposals", "rawAllocationsJson", "rawBookingProposalsJson", "pruefstatus", "freigabestatus", "exportstatus", "updatedAt", "lastSyncedAt")
                    fields.forEach { key -> if (next.has(key)) previous.put(key, next.get(key)) }
                    previous.put("zahlungsart", currentReceipt.zahlungsart).put("zahlungsartQuelle", currentReceipt.zahlungsartQuelle)
                        .put("zahlungsartConfidence", currentReceipt.zahlungsartConfidence)
                    previous.toString(4)
                } else persistedReceipt.toJson()
                if (source != null) DrivePendingWrites(context).rememberReceiptIndexPending(source.fileId)
                val uploadRes = if (source != null) GoogleDriveClient.updateSyncJson(accessToken, source.fileId, updatedJson, source)
                else managedDocumentDriveGateway.writeReceiptJson(
                    accessToken, driveMetadataFileId, config.receiptsFolderId, metadataFilename,
                    updatedJson, mapOf("appName" to DriveEnvironment.appIdentifier, "entityType" to "receiptMetadata",
                        "receiptInternalId" to persistedReceipt.internalId, "displayId" to persistedReceipt.displayId.orEmpty(), "schemaVersion" to "2"))

                if (uploadRes.success) {
                    val finalFileId = uploadRes.fileId ?: driveMetadataFileId
                    if (!finalFileId.isNullOrEmpty()) {
                        driveMetadataFileId = finalFileId
                        DrivePendingWrites(context).rememberReceiptIndexPending(finalFileId)
                        
                        // 5. Save the obtained metadataFileId immediately locally
                        val dbReceipt2 = localRepository.getReceiptById(currentReceipt.id) ?: currentReceipt
                        val updatedReceipt = dbReceipt2.copy(driveMetadataFileId = driveMetadataFileId)
                        localRepository.updateDriveSyncFields(updatedReceipt)
                        DiagnosticLog.d(TAG, "Metadata successfully saved to local database")
                    }
                    driveMetadataFileId
                } else {
                    DiagnosticLog.e(TAG, "Failed to upload or update metadata on Drive")
                    null
                }
            } catch (e: Exception) {
                e.rethrowDriveControlFailure()
                com.example.api.DriveSyncTrace.failure(e)
                DiagnosticLog.e(TAG, "Exception in upsertReceiptMetadata")
                null
            }
        }
      }
    }

    private suspend fun uploadReceiptMetadata(
        accessToken: String,
        config: DriveAppConfig,
        receipt: Receipt
    ): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        return upsertReceiptMetadata(accessToken, config, receipt) != null
      }
    }

    suspend fun repairAndUploadOriginalDocument(
        context: Context,
        accessToken: String,
        config: DriveAppConfig,
        receipt: Receipt,
        localFile: File,
        validationResult: com.example.ui.FileValidationResult
    ): RepairResult {
      OfflineBackupCoordinator.shared.beginWrite().use {
        localRepository.requireUniqueReceiptIdentity(receipt)
        try {
            DiagnosticLog.d(TAG, "Starting repair and upload for receipt internalId")
            require(receipt.internalId.isNotBlank()) { "Der Beleg hat keine stabile Identität." }

            // 1. Resolve Drive target folder
            val targetFolderId = getReceiptTargetFolderId(
                accessToken, config.rootFolderId, receipt, config.systemFolderId, context,
                localRepository.getPropertyMetadata()
            )

            // 2. Generate standardized filename
            val ext = validationResult.formatName.lowercase()
            val newFilename = generateStandardizedReceiptFilename(receipt, ext)

            // 3. Read local file bytes
            val fileBytes = localFile.readBytes()
            if (fileBytes.isEmpty()) {
                return RepairResult(false, errorMessage = "Lokale Belegdatei ist leer.")
            }

            // 4. Upload to Drive with required appProperties
            val appProps = mapOf(
                "receiptInternalId" to receipt.internalId,
                "displayId" to (receipt.displayId ?: ""),
                "documentRole" to "ORIGINAL",
                "schemaVersion" to "1"
            )
            val uploadedFileId = GoogleDriveClient.uploadFile(
                accessToken = accessToken,
                folderId = targetFolderId,
                filename = newFilename,
                mimeType = validationResult.mimeType,
                fileContent = fileBytes,
                appProperties = appProps
            )

            if (uploadedFileId.isNullOrEmpty()) {
                return RepairResult(false, errorMessage = "Upload zu Google Drive ist fehlgeschlagen.")
            }

            // 5. Post-Upload Verification
            DiagnosticLog.d(TAG, "Performing post-upload verification for fileId")
            val checkBytes = GoogleDriveClient.downloadFileBytes(accessToken, uploadedFileId)
            if (checkBytes == null || checkBytes.isEmpty()) {
                return RepairResult(false, errorMessage = "Verifikation fehlgeschlagen: Hochgeladene Datei konnte nicht zurückgeladen werden.")
            }
            if (checkBytes.size.toLong() != validationResult.sizeBytes) {
                return RepairResult(false, errorMessage = "Verifikation fehlgeschlagen: Dateigröße auf Drive (${checkBytes.size}) weicht ab von Quellgröße (${validationResult.sizeBytes}).")
            }

            val downloadedSha256 = calculateSha256Bytes(checkBytes)
            if (downloadedSha256 != validationResult.sha256) {
                return RepairResult(false, errorMessage = "Verifikation fehlgeschlagen: SHA-256 Prüfsumme nach Upload stimmt nicht überein.")
            }

            // Verify Magic Bytes on downloaded content
            val checkHeader = checkBytes.take(16).toByteArray()
            var checkExt = ""
            if (checkHeader.size >= 4 && checkHeader.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
                checkExt = "pdf"
            } else if (checkHeader.size >= 3 && checkHeader[0] == 0xFF.toByte() && checkHeader[1] == 0xD8.toByte() && checkHeader[2] == 0xFF.toByte()) {
                checkExt = "jpg"
            } else if (checkHeader.size >= 8 && checkHeader.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
                checkExt = "png"
            } else if (checkHeader.size >= 12 && checkHeader.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && checkHeader.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
                checkExt = "webp"
            }
            if (checkExt.isEmpty() || checkExt != ext.replace("jpeg", "jpg")) {
                return RepairResult(false, errorMessage = "Verifikation fehlgeschlagen: Formatsignatur der heruntergeladenen Datei ist ungültig ($checkExt).")
            }

            // 6. Copy local file to app private storage as permanent local document
            val localDocDir = File(context.filesDir, "receipt_documents")
            if (!localDocDir.exists()) localDocDir.mkdirs()
            val permanentFile = File(localDocDir, "repaired_${receipt.internalId}_${System.currentTimeMillis()}.$ext")
            permanentFile.writeBytes(checkBytes)

            // 7. Preserve old mainDriveFileId
            val legacyFileId = receipt.driveFileId

            // 8. Atomic receipt update
            val nowStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
            val updatedReceipt = receipt.copy(
                driveFileId = uploadedFileId, // new mainDriveFileId
                driveFolderId = targetFolderId,
                // driveMetadataFileId stays UNCHANGED!
                storedFilename = newFilename,
                originalMimeType = validationResult.mimeType,
                fileSizeBytes = validationResult.sizeBytes,
                imageUrl = LocalOriginalPath.store(context, permanentFile),
                syncStatus = "SYNCED",
                syncError = null,
                lastSyncedAt = nowStr
            )

            val database = AppDatabase.getDatabase(this.context, CoroutineScope(Dispatchers.IO))
            localRepository.saveRepairedOriginal(database, updatedReceipt, downloadedSha256)

            // Update in-place in receipt-index.json
            val indexEntry = ReceiptIndexEntry(
                internalId = updatedReceipt.internalId,
                displayId = updatedReceipt.displayId,
                metadataFileId = updatedReceipt.driveMetadataFileId ?: "",
                mainDriveFileId = uploadedFileId,
                aussteller = updatedReceipt.aussteller,
                rechnungsnummer = null,
                datum = updatedReceipt.datum,
                bruttobetragCent = updatedReceipt.bruttobetrag.toCent(),
                hauptkategorie = updatedReceipt.hauptkategorie,
                unterkategorie = updatedReceipt.unterkategorie,
                wohneinheit = updatedReceipt.wohneinheit,
                massnahme = null,
                pruefstatus = updatedReceipt.pruefstatus,
                freigabestatus = "FREIGEGEBEN",
                exportstatus = updatedReceipt.exportStatus,
                syncStatus = "SYNCED",
                updatedAt = nowStr
            )
            val indexUpdateOk = updateReceiptIndexInDrive(accessToken, config, indexEntry)
            if (!indexUpdateOk) {
                DiagnosticLog.w(TAG, "Index update warning during repair: Index file could not be updated in Drive.")
            }

            // Update metadata.json in Drive
            val metaUpdateOk = uploadReceiptMetadata(accessToken, config, updatedReceipt)
            if (!metaUpdateOk) {
                DiagnosticLog.w(TAG, "Metadata update warning during repair: Metadata file could not be updated in Drive.")
            }

            DiagnosticLog.i(TAG, "Repair and upload completed successfully for")
            return RepairResult(
                success = true,
                updatedReceipt = updatedReceipt,
                newDriveFileId = uploadedFileId,
                legacyInvalidFileId = legacyFileId
            )
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error in repairAndUploadOriginalDocument")
            return RepairResult(false, errorMessage = "Exception während Reparatur: ${e.message}")
        }
      }
    }

    suspend fun replaceReceiptIndexEntries(
        accessToken: String,
        config: DriveAppConfig,
        entries: List<ReceiptIndexEntry>
    ): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val validation = validateIndex(entries)
        if (!validation.isValid) {
            throw IllegalStateException(
                "Bereinigter receipt-index.json ist ungültig: ${validation.errorMessage}"
            )
        }
        val entriesArray = JSONArray()
        entries.forEach { entry ->
            entriesArray.put(JSONObject().apply {
                put("internalId", entry.internalId)
                put("displayId", entry.displayId ?: JSONObject.NULL)
                put("metadataFileId", entry.metadataFileId)
                put("mainDriveFileId", entry.mainDriveFileId)
                put("aussteller", entry.aussteller ?: JSONObject.NULL)
                put("rechnungsnummer", entry.rechnungsnummer ?: JSONObject.NULL)
                put("datum", entry.datum ?: JSONObject.NULL)
                put("bruttobetragCent", entry.bruttobetragCent ?: JSONObject.NULL)
                put("hauptkategorie", entry.hauptkategorie ?: JSONObject.NULL)
                put("unterkategorie", entry.unterkategorie ?: JSONObject.NULL)
                put("wohneinheit", entry.wohneinheit ?: JSONObject.NULL)
                put("massnahme", entry.massnahme ?: JSONObject.NULL)
                put("pruefstatus", entry.pruefstatus ?: JSONObject.NULL)
                put("freigabestatus", entry.freigabestatus ?: JSONObject.NULL)
                put("exportstatus", entry.exportstatus ?: JSONObject.NULL)
                put("syncStatus", entry.syncStatus)
                put("updatedAt", entry.updatedAt)
            })
        }
        val indexJson = JSONObject().apply {
            put("version", 1)
            put("entries", entriesArray)
        }.toString(4)
        return uploadOrUpdateJson(
            accessToken,
            config.systemFolderId,
            "receiptIndex",
            "receipt-index.json",
            indexJson
        ).success
      }
    }

    private fun calculateSha256Bytes(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    suspend fun getReceiptIndexFromDrive(accessToken: String, config: DriveAppConfig): List<ReceiptIndexEntry> {
        val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "receiptIndex")
            ?: return emptyList()
        return try {
            val jsonStr = GoogleDriveClient.downloadJson(accessToken, indexFile.id)
            val root = JSONObject(jsonStr)
            val array = root.optJSONArray("entries") ?: org.json.JSONArray()
            val entries = mutableListOf<ReceiptIndexEntry>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                entries.add(
                    ReceiptIndexEntry(
                        internalId = obj.optString("internalId", ""),
                        displayId = if (obj.isNull("displayId")) null else obj.optString("displayId"),
                        metadataFileId = obj.optString("metadataFileId", ""),
                        mainDriveFileId = obj.optString("mainDriveFileId", ""),
                            filelessLogbookEvidence = FilelessLogbookContract.read(obj),
                        aussteller = obj.optString("aussteller", ""),
                        rechnungsnummer = obj.optString("rechnungsnummer", ""),
                        datum = obj.optString("datum", ""),
                        bruttobetragCent = obj.optLong("bruttobetragCent", 0L),
                        hauptkategorie = obj.optString("hauptkategorie", ""),
                        unterkategorie = obj.optString("unterkategorie", ""),
                        wohneinheit = obj.optString("wohneinheit", ""),
                        massnahme = obj.optString("massnahme", ""),
                        pruefstatus = obj.optString("pruefstatus", ""),
                        freigabestatus = obj.optString("freigabestatus", ""),
                        exportstatus = obj.optString("exportstatus", ""),
                        syncStatus = obj.optString("syncStatus", "SYNCED"),
                        updatedAt = obj.optString("updatedAt", "")
                    )
                )
            }
            entries
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "Error getting index from Drive")
            emptyList()
        }
    }

    suspend fun getDocumentIndexFromDrive(accessToken: String, config: DriveAppConfig): List<DocumentIndexEntry> {
        val indexFile = GoogleDriveClient.findFileByAppProperty(accessToken, config.systemFolderId, "documentIndex")
            ?: return emptyList()
        return try {
            val root = JSONObject(GoogleDriveClient.downloadJson(accessToken, indexFile.id))
            val documents = root.optJSONArray("documents") ?: JSONArray()
            buildList {
                for (index in 0 until documents.length()) {
                    val item = documents.getJSONObject(index)
                    add(DocumentIndexEntry(
                        documentId = item.optString("documentId", ""),
                        propertyId = item.optString("propertyId", ""),
                        unitId = if (item.isNull("unitId")) "" else item.optString("unitId", ""),
                        receiptInternalId = if (item.isNull("receiptInternalId")) "" else item.optString("receiptInternalId", ""),
                        documentType = item.optString("documentType", ManagedDocumentType.SONSTIGES.name),
                        documentDate = item.optString("documentDate", ""),
                        storedFilename = item.optString("storedFilename", ""),
                        driveFileId = if (item.isNull("driveFileId")) "" else item.optString("driveFileId", ""),
                        driveFolderId = if (item.isNull("driveFolderId")) "" else item.optString("driveFolderId", ""),
                        sha256 = item.optString("sha256", "")
                    ))
                }
            }
        } catch (e: Exception) {
            e.rethrowDriveControlFailure()
            DiagnosticLog.e(TAG, "document-index.json konnte für die Inventur nicht gelesen werden")
            emptyList()
        }
    }

    suspend fun generateMetadataDuplicateReport(
        accessToken: String,
        config: DriveAppConfig
    ): MetadataDuplicateReport {
        val allFiles = GoogleDriveClient.listAllReceiptMetadataFiles(accessToken, config.receiptsFolderId)
        val indexEntries = getReceiptIndexFromDrive(accessToken, config)
        
        // Keep every index reference. Legacy indexes may contain more than one metadata file for
        // the same internalId; such groups are ambiguous and must remain read-only.
        val indexReferencesByInternalId = indexEntries
            .filter { it.internalId.isNotBlank() && it.metadataFileId.isNotBlank() }
            .groupBy { it.internalId }
            .mapValues { (_, entries) -> entries.map { it.metadataFileId }.toSet() }
        
        // Group all found files by their receiptInternalId
        val groupedFiles = allFiles.groupBy { it.receiptInternalId }
        
        val reportGroups = mutableListOf<MetadataDuplicateGroup>()
        var totalGroupsWithDuplicates = 0
        var totalDuplicateFilesCount = 0
        
        for ((internalId, files) in groupedFiles) {
            if (internalId.isBlank()) continue
            
            val referencedMetadataFileIds =
                indexReferencesByInternalId[internalId].orEmpty()
            val referencedFileIdInIndex = referencedMetadataFileIds.singleOrNull()
            
            val details = files.map { file ->
                MetadataFileDetails(
                    driveId = file.id,
                    name = file.name,
                    createdTime = file.createdTime,
                    modifiedTime = file.modifiedTime,
                    isReferencedInIndex = file.id in referencedMetadataFileIds
                )
            }
            
            // Check if there are duplicates: i.e., more than 1 file for this internalId
            val isDuplicate = files.size > 1
            if (isDuplicate) {
                totalGroupsWithDuplicates++
                totalDuplicateFilesCount += (files.size - 1)
            }
            
            reportGroups.add(
                MetadataDuplicateGroup(
                    internalId = internalId,
                    files = details,
                    referencedFileIdInIndex = referencedFileIdInIndex,
                    referencedMetadataFileIds = referencedMetadataFileIds
                )
            )
        }
        
        return MetadataDuplicateReport(
            totalGroupsWithDuplicates = totalGroupsWithDuplicates,
            totalDuplicateFilesCount = totalDuplicateFilesCount,
            groups = reportGroups
        )
    }

    private suspend fun ensureDocumentFolder(
        accessToken: String,
        config: DriveAppConfig,
        property: PropertyMetadata,
        type: ManagedDocumentType,
        date: String,
        unitId: String? = null,
        unitLabel: String? = null
    ): String? {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, type, date, unitId, unitLabel)
        var parent = config.rootFolderId
        route.segments.forEachIndexed { index, segment ->
            parent = managedDocumentDriveGateway.getOrCreateFolder(
                accessToken, segment, parent,
                canonicalPathKey = if (index == 0) "documents/${property.propertyId}/root"
                    else "documents/${property.propertyId}/${route.segments.drop(1).take(index).joinToString("/") { normalizePathSegment(it) }}",
                systemFolderId = config.systemFolderId
            ) ?: return null
        }
        return parent
      }
    }

    suspend fun ensurePropertyDocumentStructure(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val property = localRepository.getPropertyMetadata() ?: PropertyMetadata()
        val rootName = DocumentDrivePathResolver.propertyFolderName(property.name, property.adresse)
        val root = GoogleDriveClient.getOrCreateFolder(
            accessToken, rootName, config.rootFolderId, "documents/${property.propertyId}/root", config.systemFolderId, context
        ) ?: return false
        val paths = listOf(
            listOf("00_Stammdaten", "01_Kauf_Eigentum"), listOf("00_Stammdaten", "02_Grundstueck_Gebaeude"),
            listOf("00_Stammdaten", "03_Energie_Technik"), listOf("00_Stammdaten", "04_Versicherungen"),
            listOf("00_Stammdaten", "05_Steuer_Grundlagen"), listOf("00_Stammdaten", "06_Sonstige_Objektunterlagen"),
            listOf("01_Einheiten"), listOf("02_Belege"), listOf("03_Finanzierung_AfA", "Darlehen"),
            listOf("03_Finanzierung_AfA", "Zinsunterlagen"), listOf("03_Finanzierung_AfA", "Kaufpreisaufteilung"),
            listOf("03_Finanzierung_AfA", "AfA"), listOf("04_Sanierungen"), listOf("05_Steuerberater_Exporte"), listOf("_System")
        )
        for (path in paths) {
            var parent = root
            path.forEachIndexed { index, segment ->
                val canonical = "documents/${property.propertyId}/${path.take(index + 1).joinToString("/") { normalizePathSegment(it) }}"
                parent = GoogleDriveClient.getOrCreateFolder(accessToken, segment, parent, canonical, config.systemFolderId, context) ?: return false
            }
        }
        return true
      }
    }

    /** Uploads a non-receipt document exactly once. Existing originals are only verified, never overwritten. */
    suspend fun syncManagedDocumentToDrive(
        accessToken: String,
        config: DriveAppConfig,
        documentId: String
    ): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val document = localRepository.getManagedDocument(documentId) ?: return false
        val property = localRepository.getPropertyByPropertyId(document.propertyId)
            ?: localRepository.getPropertyMetadata()
            ?: PropertyMetadata()
        val type = runCatching { ManagedDocumentType.valueOf(document.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)
        val unit = localRepositoryUnitLabel(document.unitId)
        val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, type, document.documentDate, document.unitId, unit)
        val existingDriveId = document.driveFileId?.takeIf(String::isNotBlank)
        if (existingDriveId != null && managedDocumentDriveGateway is GoogleManagedDocumentDriveGateway) {
            val metadata = GoogleDriveClient.getFileMetadataChecked(accessToken, existingDriveId)
            val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(accessToken, existingDriveId)
            if (document.sha256.isNotBlank() && fingerprint.sha256 == document.sha256 &&
                fingerprint.size == document.fileSizeBytes && metadata.parentIds == listOf(document.driveFolderId) &&
                metadata.name == document.storedFilename) {
                val local = document.localUri.takeIf(String::isNotBlank)?.let {
                    runCatching { LocalOriginalPath.resolve(context, it) }.getOrNull()
                }
                if (local?.isFile == true && getSha256(local.readBytes()) != document.sha256)
                    throw com.example.api.DriveSyncConflict(com.example.api.DriveSyncCheck.LOCAL_PRECONDITION)
                val linkedOriginal = document.migrationStatus == "IDENTISCHES_ORIGINAL_VERKNUEPFT"
                val extension = metadata.name.substringAfterLast('.', "bin")
                val canonicalName = DocumentFilenameGenerator.document(type, document.documentDate, document.title, extension, document.documentId)
                if (linkedOriginal || (metadata.name == canonicalName && ensureDocumentFolder(accessToken, config,
                        property, type, document.documentDate, document.unitId, unit) == document.driveFolderId)) {
                    // A saved standalone hash is independent evidence too. Preserve the same
                    // proof when an older manifest still lacks this already verified hash.
                    rememberBackupOriginal(accessToken, config, document, fingerprint)
                    return updateManagedDocumentIndex(accessToken, config)
                }
            }
        }
        if (existingDriveId != null) {
            val metadata = managedDocumentDriveGateway.getFileMetadata(accessToken, existingDriveId)
            val driveBytes = if (metadata != null) managedDocumentDriveGateway.downloadFileBytes(accessToken, existingDriveId) else null
            if (metadata == null || driveBytes == null) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "DRIVE_DATEI_NICHT_ERREICHBAR"))
                return false
            }
            val beforeHash = getSha256(driveBytes)
            if (document.sha256.isNotBlank() && !document.sha256.equals(beforeHash, ignoreCase = true)) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = DocumentReviewStatus.MIGRATION_PRUEFEN.name))
                return false
            }
            if (metadata.parentIds.size != 1) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "MIGRATION_PRUEFEN:AMBIGUOUS_PARENT"))
                return false
            }
            val referenceCount = localRepository.getAllManagedDocuments().count { it.driveFileId == existingDriveId }
            if (referenceCount > 1) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "MIGRATION_PRUEFEN:MULTIPLE_LOCAL_REFERENCES"))
                return false
            }
            val folderId = ensureDocumentFolder(accessToken, config, property, type, document.documentDate, document.unitId, unit)
                ?: return false
            val extension = metadata.name.substringAfterLast('.', document.storedFilename.substringAfterLast('.', document.originalFilename.substringAfterLast('.', "bin")))
            val targetFilename = DocumentFilenameGenerator.document(type, document.documentDate, document.title, extension, document.documentId)
            val plan = ManagedDocumentDriveReorganization.plan(
                reachable = true, currentParentIds = metadata.parentIds, currentFilename = metadata.name,
                targetFolderId = folderId, targetFilename = targetFilename,
                expectedSha256 = document.sha256, actualSha256 = beforeHash, referenceCount = referenceCount
            )
            if (!plan.canApply) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "MIGRATION_PRUEFEN:${plan.reason}"))
                return false
            }
            if (plan.action != DocumentMigrationAction.UNVERAENDERT &&
                !managedDocumentDriveGateway.moveAndRenameFile(accessToken, existingDriveId, folderId, metadata.parentIds, targetFilename)) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "DRIVE_MOVE_FEHLGESCHLAGEN"))
                return false
            }
            val afterMetadata = managedDocumentDriveGateway.getFileMetadata(accessToken, existingDriveId)
            val afterBytes = managedDocumentDriveGateway.downloadFileBytes(accessToken, existingDriveId)
            val afterHash = afterBytes?.let { getSha256(it) }.orEmpty()
            val verified = ManagedDocumentDriveReorganization.isSameVerifiedOriginal(
                expectedDriveFileId = existingDriveId,
                actualDriveFileId = afterMetadata?.id,
                beforeSha256 = beforeHash,
                afterSha256 = afterHash
            ) && afterMetadata?.parentIds?.singleOrNull() == folderId && afterMetadata?.name == targetFilename
            if (!verified) {
                localRepository.updateManagedDocumentDriveFields(document, document.copy(migrationStatus = "DRIVE_VERIFY_FEHLGESCHLAGEN"))
                return false
            }
            if (plan.action != DocumentMigrationAction.UNVERAENDERT && managedDocumentDriveGateway is GoogleManagedDocumentDriveGateway)
                GoogleDriveClient.reconfirmOriginalBinding(accessToken, existingDriveId, folderId, targetFilename, metadata.mimeType, beforeHash)
            val updated = document.copy(
                driveFileId = existingDriveId, driveFolderId = folderId, storedFilename = targetFilename,
                documentCategory = route.segments.drop(1).joinToString("/"), sha256 = beforeHash,
                fileSizeBytes = afterBytes?.size?.toLong() ?: document.fileSizeBytes,
                legacyDriveFolderId = metadata.parentIds.singleOrNull()?.takeIf { it != folderId } ?: document.legacyDriveFolderId,
                migrationStatus = "SYNCED"
            )
            if (localRepository.updateManagedDocumentDriveFields(document, updated) == null) return false
            if (!updateManagedDocumentIndex(accessToken, config)) {
                localRepository.updateManagedDocumentDriveFields(updated, updated.copy(migrationStatus = "DOCUMENT_INDEX_PRUEFEN"))
                return false
            }
            return true
        }
        val localFile = document.localUri.takeIf(String::isNotBlank)?.let {
            runCatching { LocalOriginalPath.resolve(context, it) }.getOrNull()
        } ?: return false
        if (!localFile.isFile) return false
        val bytes = localFile.readBytes()
        val hash = getSha256(bytes)
        val folderId = ensureDocumentFolder(accessToken, config, property, type, document.documentDate, document.unitId, unit) ?: return false
        val existingCandidates = localRepository.getAllManagedDocuments().filter {
            it.documentId != document.documentId && it.sha256 == hash && it.fileSizeBytes == bytes.size.toLong() && !it.driveFileId.isNullOrBlank()
        }
        var unavailableCandidate = false
        for (candidate in existingCandidates) {
            val id = requireNotNull(candidate.driveFileId)
            val metadata: com.example.api.DriveManagedFile
            val actualHash: String
            try {
                if (managedDocumentDriveGateway is GoogleManagedDocumentDriveGateway) {
                    metadata = GoogleDriveClient.getFileMetadataChecked(accessToken, id)
                    val fingerprint = GoogleDriveClient.getOriginalFingerprintChecked(accessToken, id)
                    actualHash = fingerprint.sha256.ifBlank { getSha256(GoogleDriveClient.downloadFileBytesChecked(accessToken, id)) }
                    if (fingerprint.size != bytes.size.toLong()) continue
                } else {
                    val found = managedDocumentDriveGateway.getFileMetadata(accessToken, id)
                    val content = if (found != null) managedDocumentDriveGateway.downloadFileBytes(accessToken, id) else null
                    if (found == null || content == null) { unavailableCandidate = true; continue }
                    metadata = found
                    actualHash = getSha256(content)
                }
            } catch (error: Exception) {
                error.rethrowDriveControlFailure()
                if (DriveEnvironment.isMissingTarget(error, id)) { unavailableCandidate = true; continue }
                throw error // An ancestor 404, permission failure or DNS error is never absence.
            }
            if (actualHash != hash || metadata.parentIds.size != 1) continue
            if (localRepository.updateManagedDocumentDriveFields(document, document.copy(
                driveFileId = id, driveFolderId = metadata.parentIds.single(), storedFilename = metadata.name,
                mimeType = metadata.mimeType, sha256 = hash, fileSizeBytes = bytes.size.toLong(),
                migrationStatus = "IDENTISCHES_ORIGINAL_VERKNUEPFT")) == null) return false
            return updateManagedDocumentIndex(accessToken, config)
        }
        if (unavailableCandidate) throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.HTTP, 404)
        val fileId = managedDocumentDriveGateway.uploadFile(
            accessToken, folderId, document.storedFilename, document.mimeType, bytes,
            appProperties = mapOf(
                "appName" to DriveEnvironment.appIdentifier, "entityType" to "managedDocument",
                "documentId" to document.documentId, "propertyId" to document.propertyId,
                "contentSha256" to hash, "schemaVersion" to "1"
            )
        ) ?: return false
        if (localRepository.updateManagedDocumentDriveFields(document, document.copy(
            driveFileId = fileId, driveFolderId = folderId, sha256 = hash, fileSizeBytes = bytes.size.toLong())) == null) return false
        val uploaded = managedDocumentDriveGateway.downloadFileBytes(accessToken, fileId)
        if (uploaded == null || getSha256(uploaded) != hash) return false
        localRepository.updateManagedDocumentDriveFields(document, document.copy(
            driveFileId = fileId, driveFolderId = folderId, sha256 = hash,
            fileSizeBytes = bytes.size.toLong(), migrationStatus = "SYNCED"
        ))
        return updateManagedDocumentIndex(accessToken, config)
      }
    }

    private fun rememberBackupOriginal(token: String, config: DriveAppConfig, document: ManagedDocument,
                                       verified: com.example.api.DriveOriginalFingerprint) {
        GoogleDriveClient.rememberBackupOriginal(token, document, verified,
            DrivePendingWrites(context).backupOriginalPreimages(config.rootFolderId, document, verified.sha256, verified.size))
    }

    /** Called only after BOTH backup manifests acknowledged the complete current run. */
    suspend fun acknowledgeOriginalBackupChanges(token: String, config: DriveAppConfig) {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val scope = DriveEnvironment.currentReadProof(token)?.takeIf { it.syncCacheEnabled } ?: return
        val pending = DrivePendingWrites(context)
        for (document in localRepository.getAllManagedDocuments()) {
            val proof = scope.backupOriginals[document.documentId] ?: continue
            if (proof.ownPreimages.isNotEmpty() && document.driveFileId == proof.fileId &&
                document.sha256 == proof.sha256 && document.fileSizeBytes == proof.size)
                pending.completedBackupOriginal(config.rootFolderId, proof.fileId)
        }
      }
    }

    suspend fun updateManagedDocumentIndex(accessToken: String, config: DriveAppConfig): Boolean {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val documents = localRepository.getAllManagedDocuments()
        val json = JSONObject().apply {
            put("schemaVersion", 1)
            put("documents", JSONArray().apply {
                documents.forEach { document -> put(JSONObject().apply {
                    put("documentId", document.documentId); put("propertyId", document.propertyId)
                    put("unitId", document.unitId ?: JSONObject.NULL); put("receiptInternalId", document.receiptInternalId ?: JSONObject.NULL)
                    put("documentType", document.documentType); put("documentDate", document.documentDate)
                    put("storedFilename", document.storedFilename); put("driveFileId", document.driveFileId ?: JSONObject.NULL)
                    put("driveFolderId", document.driveFolderId ?: JSONObject.NULL); put("sha256", document.sha256)
                    put("fileSizeBytes", document.fileSizeBytes); put("reviewStatus", document.reviewStatus); put("updatedAt", document.updatedAt)
                }) }
            })
        }
        return managedDocumentDriveGateway.upsertJson(
            accessToken,
            config.systemFolderId,
            "documentIndex",
            "document-index.json",
            json.toString(4)
        ).success
      }
    }

    private fun localRepositoryUnitLabel(unitId: String?): String? {
        if (unitId.isNullOrBlank()) return null
        val prefs = com.example.data.PersistentPreferenceInventory.open(context, "wohneinheiten_prefs")
        return prefs.all.keys.firstOrNull { it.startsWith("unit_id_") && prefs.getString(it, null) == unitId }
            ?.removePrefix("unit_id_")
    }

    /** Read-only, app-root-bounded inventory: it never creates folders or changes a Drive file. */
    suspend fun previewReceiptDocumentMigration(accessToken: String, config: DriveAppConfig): DocumentMigrationPreview {
        val property = localRepository.getPropertyMetadata() ?: PropertyMetadata()
        val localReceipts = localRepository.getAllReceiptsList()
        val localDocuments = localRepository.getAllManagedDocuments()
        val receiptIndex = getReceiptIndexFromDrive(accessToken, config)
        val documentIndex = getDocumentIndexFromDrive(accessToken, config)
        val references = mutableListOf<DriveInventoryReference>()

        localReceipts.filter { !it.driveFileId.isNullOrBlank() }.forEach { receipt ->
            val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, ManagedDocumentType.RECHNUNG, receipt.datum)
            val extension = receipt.storedFilename?.substringAfterLast('.', "bin") ?: "bin"
            references += DriveInventoryReference(
                driveFileId = requireNotNull(receipt.driveFileId), receiptInternalId = receipt.internalId,
                source = DriveDocumentInventorySource.LOCAL_RECEIPT, targetPath = route.displayPath,
                targetFilename = generateStandardizedReceiptFilename(receipt, extension)
            )
        }
        receiptIndex.filter { it.mainDriveFileId.isNotBlank() }.forEach { entry ->
            val localReceipt = localReceipts.firstOrNull { it.internalId == entry.internalId }
            val receipt = localReceipt ?: Receipt(
                aussteller = entry.aussteller.orEmpty(), datum = entry.datum.orEmpty(), uhrzeit = "",
                bruttobetrag = (entry.bruttobetragCent ?: 0L) / 100.0, hauptkategorie = entry.hauptkategorie.orEmpty(),
                unterkategorie = entry.unterkategorie.orEmpty(), kontoNr = "", beschreibung = "",
                internalId = entry.internalId, displayId = entry.displayId
            )
            val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, ManagedDocumentType.RECHNUNG, receipt.datum)
            references += DriveInventoryReference(
                driveFileId = entry.mainDriveFileId, receiptInternalId = entry.internalId,
                source = DriveDocumentInventorySource.RECEIPT_INDEX, targetPath = route.displayPath,
                targetFilename = localReceipt?.let {
                    generateStandardizedReceiptFilename(it, it.storedFilename?.substringAfterLast('.', "bin") ?: "bin")
                }.orEmpty()
            )
        }
        localDocuments.filter { !it.driveFileId.isNullOrBlank() }.forEach { document ->
            val type = runCatching { ManagedDocumentType.valueOf(document.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)
            val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, type, document.documentDate, document.unitId, localRepositoryUnitLabel(document.unitId))
            references += DriveInventoryReference(
                driveFileId = requireNotNull(document.driveFileId), receiptInternalId = document.receiptInternalId.orEmpty(),
                documentId = document.documentId, source = DriveDocumentInventorySource.MANAGED_DOCUMENT,
                targetPath = route.displayPath, targetFilename = document.storedFilename, sha256 = document.sha256
            )
        }
        documentIndex.filter { it.driveFileId.isNotBlank() }.forEach { document ->
            val type = runCatching { ManagedDocumentType.valueOf(document.documentType) }.getOrDefault(ManagedDocumentType.SONSTIGES)
            val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, type, document.documentDate, document.unitId, localRepositoryUnitLabel(document.unitId))
            references += DriveInventoryReference(
                driveFileId = document.driveFileId, receiptInternalId = document.receiptInternalId,
                documentId = document.documentId, source = DriveDocumentInventorySource.DOCUMENT_INDEX,
                targetPath = route.displayPath, targetFilename = document.storedFilename, sha256 = document.sha256
            )
        }

        val tree = GoogleDriveClient.listAppTreeFiles(accessToken, config.rootFolderId)
        val folders = tree.filter { it.mimeType == "application/vnd.google-apps.folder" }.associateBy { it.id }
        fun isBelow(folderId: String, ancestorId: String): Boolean {
            var current = folderId
            val visited = mutableSetOf<String>()
            while (current.isNotBlank() && visited.add(current)) {
                if (current == ancestorId) return true
                current = folders[current]?.parentIds?.singleOrNull().orEmpty()
            }
            return false
        }
        val referencedIds = references.map { it.driveFileId }.toSet()
        val inventoryFiles = tree
            .filter { it.mimeType != "application/vnd.google-apps.folder" }
            .mapNotNull { file ->
                val props = file.appProperties
                val legacyFolder = file.parentIds.any { isBelow(it, config.receiptsFolderId) } &&
                    !file.name.endsWith(".json", ignoreCase = true)
                val entityType = props["entityType"].orEmpty()
                val knownNonOriginal = file.name.endsWith(".json", ignoreCase = true) || entityType in setOf(
                    "appConfig", "propertyMetadata", "units", "datevProfiles", "aiLearnedRules", "receiptIndex",
                    "documentIndex", "supplementalBackup", "receiptMetadata", "exportRun", "tombstone"
                )
                val appRelevant =
                    props["receiptInternalId"].orEmpty().isNotBlank() || props["documentId"].orEmpty().isNotBlank() ||
                    props["documentRole"] == "ORIGINAL" || entityType == "managedDocument" ||
                    (props["appName"] == config.appIdentifier && !knownNonOriginal)
                if (!appRelevant && !legacyFolder && file.id !in referencedIds) return@mapNotNull null
                val bytes = GoogleDriveClient.downloadFileBytes(accessToken, file.id)
                DriveInventoryFile(
                    driveFileId = file.id, name = file.name, mimeType = file.mimeType, parentIds = file.parentIds,
                    sizeBytes = file.sizeBytes, sha256 = bytes?.let { getSha256(it) }.orEmpty(),
                    receiptInternalId = props["receiptInternalId"].orEmpty(), documentId = props["documentId"].orEmpty(),
                    documentRole = props["documentRole"].orEmpty(), entityType = entityType,
                    appRelevant = appRelevant, legacyFolder = legacyFolder, reachable = bytes != null
                )
            }
        val inventory = DriveDocumentInventoryPlanner.build(inventoryFiles, references)

        val items = localReceipts.mapNotNull { receipt ->
            val fileId = receipt.driveFileId?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val meta = GoogleDriveClient.getFileMetadata(accessToken, fileId)
            val route = DocumentDrivePathResolver.route(property.propertyId, property.name, property.adresse, ManagedDocumentType.RECHNUNG, receipt.datum)
            val ext = meta?.name?.substringAfterLast('.', receipt.storedFilename?.substringAfterLast('.', "bin") ?: "bin") ?: "bin"
            val linkedDocument = localRepository.getManagedDocument(StableDocumentIdentity.receiptDocumentId(receipt.internalId))
            val knownCurrentLayout = linkedDocument?.documentCategory == "02_Belege/${receipt.datum.take(4)}" &&
                linkedDocument.driveFolderId == meta?.parentIds?.singleOrNull()
            val contentHash = GoogleDriveClient.downloadFileBytes(accessToken, fileId)?.let(::getSha256).orEmpty()
            DocumentMigrationCandidate(
                receiptInternalId = receipt.internalId,
                driveFileId = fileId,
                currentFolderId = meta?.parentIds?.singleOrNull().orEmpty(),
                currentFilename = meta?.name ?: receipt.storedFilename.orEmpty(),
                targetFolderId = if (knownCurrentLayout) meta?.parentIds?.singleOrNull().orEmpty() else "PATH:${route.displayPath}",
                targetFilename = generateStandardizedReceiptFilename(receipt, ext),
                beforeSha256 = contentHash,
                ambiguous = meta == null || meta.parentIds.size != 1 || contentHash.isBlank() ||
                    (inventory.firstOrNull { it.driveFileId == fileId }?.status?.let { status ->
                        status in setOf(
                            DriveDocumentInventoryStatus.MULTIPLE_REFERENCES,
                            DriveDocumentInventoryStatus.POSSIBLE_DUPLICATE,
                            DriveDocumentInventoryStatus.MIGRATION_PRUEFEN
                        )
                    } == true)
            )
        }
        return DocumentStorageMigrationPlanner.preview(items).copy(inventoryItems = inventory)
    }

    /** Executes only after explicit UI confirmation. Every item is journaled and content-verified. */
    suspend fun executeReceiptDocumentMigration(
        accessToken: String,
        config: DriveAppConfig,
        preview: DocumentMigrationPreview
    ): DocumentMigrationPreview {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val property = localRepository.getPropertyMetadata() ?: PropertyMetadata()
        val results = preview.items.map { planned ->
            val candidate = planned.candidate
            if (planned.action == DocumentMigrationAction.PRUEFEN) {
                localRepository.getManagedDocument(StableDocumentIdentity.receiptDocumentId(candidate.receiptInternalId))?.let {
                    localRepository.upsertManagedDocument(it.copy(migrationStatus = DocumentReviewStatus.MIGRATION_PRUEFEN.name, updatedAt = java.time.Instant.now().toString()))
                }
                return@map planned
            }
            val receipt = localRepository.getReceiptByInternalId(candidate.receiptInternalId)
                ?: return@map planned.copy(action = DocumentMigrationAction.PRUEFEN)
            val meta = GoogleDriveClient.getFileMetadata(accessToken, candidate.driveFileId)
                ?: return@map planned.copy(action = DocumentMigrationAction.PRUEFEN)
            val targetFolder = ensureDocumentFolder(accessToken, config, property, ManagedDocumentType.RECHNUNG, receipt.datum)
                ?: return@map planned.copy(action = DocumentMigrationAction.PRUEFEN)
            val bytesBefore = GoogleDriveClient.downloadFileBytes(accessToken, candidate.driveFileId)
                ?: return@map planned.copy(action = DocumentMigrationAction.PRUEFEN)
            val concrete = candidate.copy(currentFolderId = meta.parentIds.singleOrNull().orEmpty(), currentFilename = meta.name, targetFolderId = targetFolder, beforeSha256 = getSha256(bytesBefore))
            val concretePlan = DocumentStorageMigrationPlanner.preview(listOf(concrete)).items.single()
            val journal = DocumentStorageMigrationPlanner.journal(concretePlan)
            localRepository.upsertDocumentMigrationJournal(journal)
            if (concretePlan.action != DocumentMigrationAction.UNVERAENDERT && !GoogleDriveClient.moveAndRenameFile(accessToken, concrete.driveFileId, targetFolder, meta.parentIds, concrete.targetFilename)) {
                localRepository.upsertDocumentMigrationJournal(journal.copy(state = "FAILED", lastError = "Drive-Datei konnte nicht verschoben werden", updatedAt = java.time.Instant.now().toString()))
                return@map concretePlan.copy(action = DocumentMigrationAction.PRUEFEN)
            }
            val after = GoogleDriveClient.downloadFileBytes(accessToken, concrete.driveFileId)
            if (after == null || !DocumentMigrationVerifier.isContentPreserved(concrete.beforeSha256, getSha256(after))) {
                localRepository.upsertDocumentMigrationJournal(journal.copy(state = "VERIFY_FAILED", lastError = "Hashprüfung fehlgeschlagen", updatedAt = java.time.Instant.now().toString()))
                return@map concretePlan.copy(action = DocumentMigrationAction.PRUEFEN)
            }
            if (concretePlan.action != DocumentMigrationAction.UNVERAENDERT)
                GoogleDriveClient.reconfirmOriginalBinding(accessToken, concrete.driveFileId, targetFolder, concrete.targetFilename, meta.mimeType, concrete.beforeSha256)
            val migratedReceipt = receipt.copy(driveFolderId = targetFolder, storedFilename = concrete.targetFilename)
            localRepository.insert(migratedReceipt)
            localRepository.getDocumentsForReceipt(receipt.internalId)
                .filter { it.driveFileId == concrete.driveFileId }
                .forEach { reference ->
                    localRepository.insertDocument(reference.copy(driveFolderId = targetFolder, filename = concrete.targetFilename))
                }
            if (!uploadReceiptMetadata(accessToken, config, migratedReceipt)) {
                localRepository.upsertDocumentMigrationJournal(journal.copy(state = "METADATA_REVIEW", lastError = "Belegmetadaten konnten nicht aktualisiert werden", updatedAt = java.time.Instant.now().toString()))
                return@map concretePlan.copy(action = DocumentMigrationAction.PRUEFEN)
            }
            localRepository.getManagedDocument(StableDocumentIdentity.receiptDocumentId(receipt.internalId))?.let { document ->
                localRepository.upsertManagedDocument(document.copy(
                    driveFolderId = targetFolder,
                    storedFilename = concrete.targetFilename,
                    documentCategory = "02_Belege/${receipt.datum.take(4)}",
                    migrationStatus = "COMPLETED",
                    legacyDriveFolderId = concrete.currentFolderId.takeIf { it != targetFolder },
                    updatedAt = java.time.Instant.now().toString()
                ), receipt)
            }
            localRepository.upsertDocumentMigrationJournal(journal.copy(state = "COMPLETED", updatedAt = java.time.Instant.now().toString()))
            concretePlan
        }
        return preview.copy(items = results)
      }
    }

    suspend fun resumeInterruptedDocumentMigration(accessToken: String, config: DriveAppConfig): DocumentMigrationPreview {
      OfflineBackupCoordinator.shared.beginWrite().use {
        val pending = DocumentStorageMigrationPlanner.resume(localRepository.getDocumentMigrationJournal())
        return executeReceiptDocumentMigration(accessToken, config, pending)
      }
    }
}

data class MetadataFileDetails(
    val driveId: String,
    val name: String,
    val createdTime: String,
    val modifiedTime: String,
    val isReferencedInIndex: Boolean
)

data class MetadataDuplicateGroup(
    val internalId: String,
    val files: List<MetadataFileDetails>,
    val referencedFileIdInIndex: String?,
    val referencedMetadataFileIds: Set<String> =
        referencedFileIdInIndex?.let { setOf(it) } ?: emptySet()
)

data class MetadataDuplicateReport(
    val totalGroupsWithDuplicates: Int,
    val totalDuplicateFilesCount: Int,
    val groups: List<MetadataDuplicateGroup>
)

data class RepairResult(
    val success: Boolean,
    val updatedReceipt: Receipt? = null,
    val newDriveFileId: String? = null,
    val legacyInvalidFileId: String? = null,
    val errorMessage: String? = null
)

// --- Data Classes for PersistedReceipt Structure ---

data class PersistedReceipt(
    val schemaVersion: Int = 1,
    val revision: Long = 1L,
    val receiptId: Int? = null,
    val unitId: String = "",
    val exportlaufId: String = "",
    val kontoNr: String? = null,
    val isEigenleistungSanierung: Boolean = false,
    val uhrzeit: String = "",
    val mieter: String = "",
    val deletionStatus: String = "ACTIVE",
    val deletedAt: String? = null,
    val deletedBy: String? = null,
    val deletionId: String? = null,
    val deletionReason: String? = null,
    val internalId: String,
    val displayId: String?,
    val documents: List<ReceiptDocumentReference> = emptyList(),
    val originalDocuments: List<ManagedDocument> = emptyList(),
    val metadataFileId: String = "",
    val driveFileId: String = "",
    val driveFolderId: String? = null,
    val filename: String = "",
    val mimeType: String = "",
    val aussteller: String?,
    val rechnungsnummer: String?,
    val beschreibung: String? = null,
    val datum: String?,
    val leistungsdatum: String? = null,
    val leistungszeitraumVon: String? = null,
    val leistungszeitraumBis: String? = null,
    val nettobetragCent: Long?,
    val steuerbetragCent: Long?,
    val bruttobetragCent: Long?,
    val waehrung: String = "EUR",
    val hauptkategorie: String?,
    val unterkategorie: String?,
    val wohneinheit: String?,
    val propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID,
    val massnahme: String?,
    val positionen: List<PersistedReceiptItem>,
    val allocations: List<PersistedAllocation> = emptyList(),
    val bookingProposals: List<PersistedBookingProposal> = emptyList(),
    val zahlungsstatus: String?,
    val zahlungsdatum: String?,
    val zahlungsreferenz: String? = null,
    val zahlungsart: String = "Unbekannt",
    val zahlungsartQuelle: String = "UNBEKANNT",
    val zahlungsartConfidence: Double = 0.0,
    val notizSteuerberater: String? = null,
    val pruefstatus: String?,
    val freigabestatus: String? = "OFFEN",
    val exportstatus: String?,
    val exportIds: List<String> = emptyList(),
    val aiAnalysis: PersistedAiAnalysis? = null,
    val analysisRecords: List<AnalysisRecord> = emptyList(),
    val createdAt: String,
    val updatedAt: String,
    val lastSyncedAt: String?,
    val rawAllocationsJson: String? = null,
    val rawBookingProposalsJson: String? = null,
    val filelessLogbookEvidence: String? = null
)

data class PersistedAiAnalysis(
    val ocrRawText: String? = null,
    val extractedPdfText: String? = null,
    val modelName: String? = null,
    val analyzedAt: String? = null,
    val fields: Map<String, PersistedAiField> = emptyMap()
)

data class PersistedAiField(
    val rawValue: String? = null,
    val normalizedValue: String? = null,
    val confidence: Double? = null,
    val source: String? = null,
    val confirmed: Boolean = false
)

data class DriveReceiptTestResult(
    val success: Boolean,
    val errorMessage: String? = null,
    val testInternalId: String = "",
    val mainDriveFileId: String = "",
    val metadataFileId: String = "",
    val metadataPath: String = ""
)

data class PersistedReceiptItem(
    val id: String,
    val bezeichnung: String,
    val menge: Double,
    val einzelpreisCent: Long,
    val gesamtpreisCent: Long,
    val hauptkategorie: String,
    val unterkategorie: String,
    val wohneinheit: String,
    val massnahme: String,
    val konto: String,
    val gegenkonto: String = "",
    val buSchluessel: String,
    val steuersatz: Double,
    val privatanteilProzent: Double,
    val zuordnungsstatus: String = "ZUGEORDNET"
)

data class PersistedAllocation(
    val id: String,
    val description: String,
    val percent: Double,
    val amountCent: Long
)

data class PersistedBookingProposal(
    val id: String,
    val konto: String,
    val gegenkonto: String,
    val betragCent: Long,
    val buSchluessel: String
)

data class AnalysisRecord(
    val id: String,
    val receiptInternalId: String,
    val modelName: String?,
    val parserVersion: String?,
    val promptVersion: String?,
    val extractedPdfText: String?,
    val ocrRawText: String?,
    val fields: Map<String, ExtractedFieldRecord>,
    val analyzedAt: String
)

data class ExtractedFieldRecord(
    val rawValue: String?,
    val normalizedValue: String?,
    val confidence: Double?,
    val source: String?,
    val confirmed: Boolean
)

data class ReceiptIndexEntry(
    val internalId: String,
    val displayId: String?,
    val metadataFileId: String,
    val mainDriveFileId: String,
    val aussteller: String?,
    val rechnungsnummer: String?,
    val datum: String?,
    val bruttobetragCent: Long?,
    val hauptkategorie: String?,
    val unterkategorie: String?,
    val wohneinheit: String?,
    val massnahme: String?,
    val pruefstatus: String?,
    val freigabestatus: String?,
    val exportstatus: String?,
    val syncStatus: String,
    val updatedAt: String,
    val filelessLogbookEvidence: String? = null
)

data class DocumentIndexEntry(
    val documentId: String,
    val propertyId: String,
    val unitId: String,
    val receiptInternalId: String,
    val documentType: String,
    val documentDate: String,
    val storedFilename: String,
    val driveFileId: String,
    val driveFolderId: String,
    val sha256: String
)

data class PersistedCategory(
    val id: String = "",
    val key: String = "",
    val name: String = ""
)

data class PersistedPayment(
    val id: String = "",
    val internalId: String = "",
    val datum: String = "",
    val betragCent: Long = 0L,
    val empfaenger: String = ""
)

data class PersistedExportRun(
    val id: String = "",
    val exportDatum: String = "",
    val format: String = "",
    val count: Int = 0
)

data class RestoreWarning(
    val code: String,
    val message: String,
    val targetId: String? = null
)

data class RestoreError(
    val code: String,
    val message: String,
    val targetId: String? = null,
    val isBlocking: Boolean = true
)

data class RestoreSnapshot(
    val schemaVersion: Int = 1,
    val createdAt: String = "",
    val propertyMetadata: PropertyMetadata? = null,
    val units: List<WohneinheitStatus> = emptyList(),
    val categories: List<PersistedCategory> = emptyList(),
    val categoryFolderMappings: List<CategoryFolderMapping> = emptyList(),
    val datevProfiles: List<DatevProfile> = emptyList(),
    val aiLearnedRules: List<LearnedVendorRule> = emptyList(),
    val receipts: List<PersistedReceipt> = emptyList(),
    val payments: List<PersistedPayment> = emptyList(),
    val exportRuns: List<PersistedExportRun> = emptyList(),
    val warnings: List<RestoreWarning> = emptyList(),
    val errors: List<RestoreError> = emptyList()
)

data class RestoreJournal(
    val restoreId: String = java.util.UUID.randomUUID().toString(),
    val startedAt: String = "",
    val mode: String = "REPLACE_FULL",
    val phase: String = "PREPARING",
    val snapshotReceiptCount: Int = 0,
    val importedReceiptCount: Int = 0,
    val completedAt: String? = null,
    val error: String? = null
)

enum class RestoreMode {
    REPLACE_EMPTY,
    MERGE,
    REPLACE_FULL,
    CANCEL
}
