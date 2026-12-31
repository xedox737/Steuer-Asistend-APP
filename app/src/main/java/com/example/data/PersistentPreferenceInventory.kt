package com.example.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Explicit inventory. Mixed stores export only the named non-credential fields. */
internal object PersistentPreferenceInventory {
    enum class Kind { BACKUP, SECRET, LOCAL_ONLY, CACHE }
    data class Store(val name: String, val kind: Kind, val payloadKey: String? = null,
                     val allowedKeys: Set<String>? = null,
                     /** Ab dieser Datenbankversion darf der Speicher in einer Vollsicherung vorkommen; 0 = immer Pflicht. */
                     val sinceArchive: Int = 0)

    val stores = listOf(
        Store("rent_plan_prefs", Kind.BACKUP, "rentPlanPrefs"),
        Store("tenant_history_prefs", Kind.BACKUP, "tenantHistoryPrefs"),
        Store("loan_interest_assignments", Kind.BACKUP, "loanInterestAssignments"),
        Store("annual_tax_approval_prefs", Kind.BACKUP, "annualTaxApprovalPrefs"),
        Store("afa_confirmed_values_prefs", Kind.BACKUP, "confirmedAfaValuesPrefs"),
        Store("wohneinheiten_prefs", Kind.BACKUP, "propertyUnitPrefs"),
        Store("datev_kanzleiprofil_prefs", Kind.BACKUP, "datevProfilePrefs", setOf("active_profile_json")),
        Store("property_tasks_prefs", Kind.BACKUP, "propertyTaskPrefs"),
        Store(RenovationReviewStore.PREFS, Kind.BACKUP, RenovationReviewStore.PAYLOAD_KEY),
        Store("unit_status_meta_prefs", Kind.BACKUP, "unitStatusMetaPrefs"),
        Store("unit_rental_detail_prefs", Kind.BACKUP, "unitRentalDetailPrefs"),
        // Fertige Nebenkostenabrechnungen und Verbrauchswerte; ältere Vollsicherungen enthalten sie noch nicht.
        Store("utility_statement_prefs", Kind.BACKUP, "utilityStatementPrefs", sinceArchive = 35),
        Store("bank_transaction_notes", Kind.BACKUP, "bankTransactionNotes"),
        Store("ki_learned_rules_prefs", Kind.BACKUP, "learnedRulePrefs"),
        Store("logbook_drafts", Kind.BACKUP, "logbookDraftPrefs"),
        Store("ai_provider_settings", Kind.BACKUP, "aiSelectionPrefs",
            setOf("receipt_analysis_provider", "openai_model", "ai_enabled")),
        Store("google_drive_prefs", Kind.BACKUP, "appSettingPrefs",
            setOf("selected_property_id", "auto_backup")),
        // Folder IDs belong to the connected Drive, and are resolved from its mappings file.
        Store("category_folder_mappings_prefs", Kind.CACHE),
        Store("app_installation_prefs", Kind.LOCAL_ONLY),
        // Hell/Dunkel, Bilder und Vorschaugröße gehören zum Bildschirm dieses Geräts, nicht zum Datenbestand.
        Store("display_prefs", Kind.LOCAL_ONLY),
        // Was der Assistent allein darf: Auf einem neuen Gerät schlägt er erst einmal wieder nur vor.
        Store("assistant_autonomy_prefs", Kind.LOCAL_ONLY),
        Store("restore_journal_prefs", Kind.LOCAL_ONLY),
        Store("duplicate_cleanup_journals", Kind.LOCAL_ONLY),
        Store("metadata_duplicate_cleanup_audit", Kind.LOCAL_ONLY)
    )

    fun open(context: Context, name: String): SharedPreferences {
        val store = requireNotNull(stores.singleOrNull { it.name == name }) {
            "Unbekannter Preference-Speicher benötigt eine explizite Sicherungszuordnung."
        }
        val preferences = context.getSharedPreferences(store.name, Context.MODE_PRIVATE)
        return if (store.kind == Kind.BACKUP) OfflineBackupCoordinator.shared.trackPreferences(preferences) else preferences
    }

    private val secretKey = Regex(
        "(?i)(^|[_-])(api[_-]?key|key[_-]?(ciphertext|iv)|ciphertext|token|pin|tan|password|secret|credential)([_-]|$)"
    )

    // A visible legacy unit name (e.g. "token") is data, never a credential field name.
    // Keep the existing credential filter for actual keys; recognize only existing domain-key grammars.
    private val unitDataKey = Regex("^(unit_(id|status|label|mieter|rent|area|start)_.+|property_.+_unit(id)?_.+_(id|status|label|mieter|rent|area|start))$", RegexOption.DOT_MATCHES_ALL)
    private val rentDataKey = Regex("^((nk|other)_.+|v2_.+_(nk|other))$", RegexOption.DOT_MATCHES_ALL)
    private val unitStatusDataKey = Regex("^.+_(status|effectiveDate)$", RegexOption.DOT_MATCHES_ALL)
    private val unitRentalDataKey = Regex("^.+_(paymentMethod|dueDate|deposit|rooms)$", RegexOption.DOT_MATCHES_ALL)
    private fun businessKey(store: Store, key: String): Boolean = when (store.name) {
        "wohneinheiten_prefs" -> unitDataKey.matches(key)
        "rent_plan_prefs" -> rentDataKey.matches(key)
        "tenant_history_prefs" -> key.startsWith("history_")
        "unit_status_meta_prefs" -> unitStatusDataKey.matches(key)
        "unit_rental_detail_prefs" -> unitRentalDataKey.matches(key)
        "ki_learned_rules_prefs" -> key.startsWith("rule_") || key.startsWith("ruhe_") || key.startsWith("notiz_") || key.startsWith("protokoll_")
        "utility_statement_prefs" -> key.startsWith("statement_") || key.startsWith("consumption_")
        else -> false
    }

    internal fun permits(store: Store, key: String): Boolean =
        store.kind == Kind.BACKUP && (store.allowedKeys?.contains(key) ?: (businessKey(store, key) || !secretKey.containsMatchIn(key)))

    fun hasBackupValues(context: Context, store: Store): Boolean =
        open(context, store.name).all.keys.any { permits(store, it) }

    fun writePayload(context: Context, root: JSONObject) {
        stores.filter { it.kind == Kind.BACKUP }.forEach { store ->
            val values = JSONObject()
            open(context, store.name).all.forEach { (key, value) ->
                if (permits(store, key)) {
                    val typed = when (value) {
                        is String -> entry("string", value)
                        is Int -> entry("int", value)
                        is Long -> entry("long", value)
                        is Float -> entry("float", value.toDouble())
                        is Boolean -> entry("boolean", value)
                        is Set<*> -> entry("stringSet", JSONArray(value.filterIsInstance<String>().sorted()))
                        else -> null
                    }
                    if (typed != null) values.put(key, typed)
                }
            }
            root.put(requireNotNull(store.payloadKey), values)
        }
    }

    /** Streaming equivalent of writePayload for bounded private rollback staging. */
    internal fun writePayload(context: Context, writer: android.util.JsonWriter, checkpoint: () -> Unit) {
        writer.beginObject()
        stores.filter { it.kind == Kind.BACKUP }.forEach { store ->
            checkpoint()
            writer.name(requireNotNull(store.payloadKey)).beginObject()
            open(context, store.name).all.toSortedMap().forEach { (key, value) ->
                checkpoint()
                if (permits(store, key)) {
                    val type = when (value) {
                        is String -> "string"
                        is Int -> "int"
                        is Long -> "long"
                        is Float -> "float"
                        is Boolean -> "boolean"
                        is Set<*> -> "stringSet"
                        else -> null
                    }
                    if (type != null) {
                        writer.name(key).beginObject().name("type").value(type).name("value")
                        when (value) {
                            is String -> writer.value(value)
                            is Int -> writer.value(value.toLong())
                            is Long -> writer.value(value)
                            is Float -> writer.value(value.toDouble())
                            is Boolean -> writer.value(value)
                            is Set<*> -> { writer.beginArray(); value.filterIsInstance<String>().sorted().forEach { writer.value(it) }; writer.endArray() }
                        }
                        writer.endObject()
                    }
                }
            }
            writer.endObject()
        }
        writer.endObject()
    }

    fun validatePayload(root: JSONObject) {
        stores.filter { it.kind == Kind.BACKUP }.forEach { store ->
            val payloadKey = requireNotNull(store.payloadKey)
            if (!root.has(payloadKey)) return@forEach
            val values = root.getJSONObject(payloadKey)
            values.keys().forEach { key ->
                if (permits(store, key)) {
                    val value = values.getJSONObject(key)
                    require(store.name != RenovationReviewStore.PREFS || value.getString("type") == "string") {
                        "Ungültiger Datentyp in der Sanierungs-Sicherung."
                    }
                    when (value.getString("type")) {
                        "string" -> value.getString("value").also { raw ->
                            if (store.name == RenovationReviewStore.PREFS) RenovationReviewStore.validateEntry(key, raw)
                        }
                        "int" -> value.getInt("value")
                        "long" -> value.getLong("value")
                        "float" -> NumericWriteBoundary.float(value.getDouble("value"),
                            nonNegative = store.name in setOf("wohneinheiten_prefs", "rent_plan_prefs"))
                        "boolean" -> value.getBoolean("value")
                        "stringSet" -> value.getJSONArray("value").let { array ->
                            (0 until array.length()).forEach { array.getString(it) }
                        }
                        else -> error("Unbekannter Preference-Typ in der Sicherung.")
                    }
                }
            }
        }
    }

    fun restorePayload(
        context: Context,
        root: JSONObject,
        mode: RestoreMode = RestoreMode.MERGE
    ) {
        OfflineBackupCoordinator.shared.beginWrite().use {
            stores.filter { it.kind == Kind.BACKUP }.forEach { store ->
                val values = root.optJSONObject(requireNotNull(store.payloadKey)) ?: return@forEach
                val prefs = open(context, store.name)
                val editor = prefs.edit()

                if (mode == RestoreMode.REPLACE_FULL) {
                    prefs.all.keys.filter { permits(store, it) }.forEach(editor::remove)
                }

                values.keys().forEach entryLoop@ { key ->
                    if (!permits(store, key)) return@entryLoop
                    val value = values.optJSONObject(key) ?: return@entryLoop

                    if (mode == RestoreMode.MERGE &&
                        prefs.contains(key) &&
                        store.name in setOf("tenant_history_prefs", "property_tasks_prefs")
                    ) {
                        val merged = mergeStructuredStringValue(store.name, prefs.all[key] as? String, value)
                        if (merged != null) editor.putString(key, merged)
                        return@entryLoop
                    }

                    // No per-field version exists in the remaining stores. A snapshot must not
                    // roll back unit values, rent, assignments, notes, drafts or settings.
                    if (mode == RestoreMode.MERGE && prefs.contains(key)) {
                        if (value.optString("type") == "stringSet" && prefs.all[key] is Set<*>) {
                            val array = value.getJSONArray("value")
                            editor.putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() +
                                (0 until array.length()).map { array.getString(it) })
                        }
                        return@entryLoop
                    }

                    when (value.optString("type")) {
                        "string" -> editor.putString(key, value.getString("value"))
                        "int" -> editor.putInt(key, value.getInt("value"))
                        "long" -> editor.putLong(key, value.getLong("value"))
                        "float" -> editor.putFloat(key, NumericWriteBoundary.float(value.getDouble("value"),
                            nonNegative = store.name in setOf("wohneinheiten_prefs", "rent_plan_prefs")))
                        "boolean" -> editor.putBoolean(key, value.getBoolean("value"))
                        "stringSet" -> {
                            val array = value.getJSONArray("value")
                            editor.putStringSet(key, (0 until array.length()).map { array.getString(it) }.toSet())
                        }
                        else -> error("Unbekannter Preference-Typ in der Sicherung.")
                    }
                }
                check(editor.commit()) { "Einstellungen konnten nicht dauerhaft wiederhergestellt werden." }
            }
        }
    }

    private fun mergeStructuredStringValue(
        storeName: String,
        localRaw: String?,
        backupEntry: JSONObject
    ): String? {
        if (backupEntry.optString("type") != "string" || localRaw == null) return null
        val backupRaw = backupEntry.optString("value", "")
        return runCatching {
            when (storeName) {
                "tenant_history_prefs" -> mergeTenantHistory(localRaw, backupRaw)
                "property_tasks_prefs" -> mergeTasks(localRaw, backupRaw)
                else -> null
            }
        }.getOrNull()
    }

    private fun mergeTenantHistory(localRaw: String, backupRaw: String): String {
        val local = JSONArray(localRaw)
        val backup = JSONArray(backupRaw)
        val merged = linkedMapOf<String, JSONObject>()

        fun tenantKey(item: JSONObject): String? {
            val id = item.optLong("id", Long.MIN_VALUE)
            if (id != Long.MIN_VALUE && id != 0L) return "id:$id"
            return null
        }

        for (i in 0 until local.length()) {
            val item = local.getJSONObject(i)
            merged[tenantKey(item) ?: "unidentified-local:$i"] = JSONObject(item.toString())
        }
        for (i in 0 until backup.length()) {
            val incoming = backup.getJSONObject(i)
            // Without a stable ID there is no safe way to match an old period to local work.
            val key = tenantKey(incoming) ?: continue
            val current = merged[key]
            merged[key] = if (current == null) JSONObject(incoming.toString()) else mergeTenantPeriod(current, incoming)
        }

        return JSONArray().apply {
            merged.values.sortedBy { it.optString("startDate", "") }.forEach(::put)
        }.toString()
    }

    private fun mergeTenantPeriod(local: JSONObject, backup: JSONObject): JSONObject {
        val result = JSONObject(local.toString())
        val byDate = linkedMapOf<String, JSONObject>()

        fun collect(source: JSONArray?) {
            if (source == null) return
            for (i in 0 until source.length()) {
                val change = source.optJSONObject(i) ?: continue
                val effective = change.optString("effectiveDate", "")
                if (effective.isBlank()) continue
                byDate.putIfAbsent(effective, JSONObject(change.toString()))
            }
        }

        collect(local.optJSONArray("rentChanges"))
        collect(backup.optJSONArray("rentChanges"))
        result.put("rentChanges", JSONArray().apply {
            byDate.toSortedMap().values.forEach(::put)
        })
        // Der Kontakt auf dem Gerät hat Vorrang; nur eine fehlende Angabe kommt aus der Sicherung.
        listOf("telefon", "email").forEach { key ->
            if (result.optString(key).isBlank() && backup.optString(key).isNotBlank()) result.put(key, backup.getString(key))
        }
        return result
    }

    private fun mergeTasks(localRaw: String, backupRaw: String): String {
        val local = JSONArray(localRaw)
        val backup = JSONArray(backupRaw)
        val merged = linkedMapOf<String, JSONObject>()

        fun taskKey(item: JSONObject): String? =
            item.optString("id", "").takeIf(String::isNotBlank)

        for (i in 0 until local.length()) {
            val item = local.getJSONObject(i)
            merged[taskKey(item) ?: "unidentified-local:$i"] = JSONObject(item.toString())
        }
        for (i in 0 until backup.length()) {
            val incoming = backup.getJSONObject(i)
            val key = taskKey(incoming) ?: continue
            val current = merged[key]
            merged[key] = when {
                current == null -> JSONObject(incoming.toString())
                backupIsNewer(current.optString("updatedAt"), incoming.optString("updatedAt")) ->
                    JSONObject(incoming.toString())
                else -> current
            }
        }

        return JSONArray().apply {
            merged.values.sortedWith(
                compareBy<JSONObject> { it.optBoolean("done", false) }
                    .thenBy { it.optString("dueDate", "").ifBlank { "9999-99-99" } }
                    .thenBy { it.optString("id", "") }
            ).forEach(::put)
        }.toString()
    }

    private fun backupIsNewer(localUpdatedAt: String, backupUpdatedAt: String): Boolean {
        val local = runCatching { Instant.parse(localUpdatedAt) }.getOrNull() ?: return false
        val backup = runCatching { Instant.parse(backupUpdatedAt) }.getOrNull() ?: return false
        return backup.isAfter(local)
    }

    private fun entry(type: String, value: Any) = JSONObject().put("type", type).put("value", value)
}
