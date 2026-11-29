package com.example.data

import com.example.util.DiagnosticLog

import android.content.Context
import com.example.ui.WohneinheitStatus
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

object FirestoreService {
    private const val TAG = "FirestoreService"
    private const val OPT_IN_PREFS = "firebase_cloud_prefs"
    private const val OPT_IN_KEY = "cloud_opt_in"
    private var isInitialized = false
    private var firestoreInstance: FirebaseFirestore? = null
    private var authInstance: FirebaseAuth? = null

    fun isOptInEnabled(context: Context): Boolean =
        context.getSharedPreferences(OPT_IN_PREFS, Context.MODE_PRIVATE)
            .getBoolean(OPT_IN_KEY, false)

    fun setOptIn(context: Context, enabled: Boolean): Boolean {
        context.getSharedPreferences(OPT_IN_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OPT_IN_KEY, enabled)
            .apply()
        return if (enabled) {
            initialize(context)
            isCloudActive()
        } else {
            firestoreInstance = null
            authInstance = null
            isInitialized = false
            false
        }
    }

    fun initialize(context: Context) {
        if (isInitialized) return
        if (!isOptInEnabled(context)) {
            isInitialized = false
            firestoreInstance = null
            authInstance = null
            DiagnosticLog.i(TAG, "Firebase cloud sync is disabled (opt-in not granted).")
            return
        }
        try {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                firestoreInstance = FirebaseFirestore.getInstance()
                authInstance = FirebaseAuth.getInstance()
                isInitialized = true
                DiagnosticLog.i(TAG, "Firebase initialized via auto-configuration.")
                return
            }

            // Fallback config so the app runs and compiles anywhere
            val options = FirebaseOptions.Builder()
                .setApplicationId("1:417852369012:android:9d365bc7e89ab01")
                .setApiKey("mock-key-ai-studio-firestore-integration")
                .setProjectId("ai-studio-firestore-project")
                .build()

            FirebaseApp.initializeApp(context, options)
            firestoreInstance = FirebaseFirestore.getInstance()
            authInstance = FirebaseAuth.getInstance()
            isInitialized = true
            DiagnosticLog.i(TAG, "Firebase initialized programmatically.")
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Firebase init error")
            isInitialized = false
            firestoreInstance = null
            authInstance = null
        }
    }

    fun isCloudActive(): Boolean {
        return isInitialized && firestoreInstance != null
    }

    fun getCurrentUser(): FirebaseUser? {
        return authInstance?.currentUser
    }

    suspend fun signIn(email: String, password: String): FirebaseUser? {
        val auth = authInstance ?: return null
        return try {
            val result = auth.signInWithEmailAndPassword(email, password).await()
            result.user
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "SignIn error")
            throw e
        }
    }

    suspend fun signUp(email: String, password: String): FirebaseUser? {
        val auth = authInstance ?: return null
        return try {
            val result = auth.createUserWithEmailAndPassword(email, password).await()
            result.user
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "SignUp error")
            throw e
        }
    }

    fun signOut() {
        authInstance?.signOut()
    }

    private fun getReceiptsCollection(uid: String): CollectionReference? {
        val db = firestoreInstance ?: return null
        return db.collection("users").document(uid).collection("receipts")
    }

    private fun getWohneinheitenCollection(uid: String): CollectionReference? {
        val db = firestoreInstance ?: return null
        return db.collection("users").document(uid).collection("wohneinheiten")
    }

    suspend fun saveReceipt(receipt: Receipt): Boolean {
        if (!isCloudActive()) return false
        val uid = getCurrentUser()?.uid ?: return false
        return try {
            val col = getReceiptsCollection(uid) ?: return false
            val data = receiptToMap(receipt)
            col.document(receipt.id.toString())
                .set(data)
                .await()
            true
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error saving receipt to Firestore")
            false
        }
    }

    suspend fun deleteReceipt(receiptId: Int): Boolean {
        if (!isCloudActive()) return false
        val uid = getCurrentUser()?.uid ?: return false
        return try {
            val col = getReceiptsCollection(uid) ?: return false
            col.document(receiptId.toString())
                .delete()
                .await()
            true
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error deleting receipt from Firestore")
            false
        }
    }

    internal fun unitDocumentKey(propertyId: String, unitId: String): String =
        StableDocumentIdentity.sha256(org.json.JSONArray(listOf(propertyId, unitId)).toString().toByteArray(Charsets.UTF_8))

    suspend fun saveWohneinheit(unit: WohneinheitStatus, propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID): Boolean {
        if (unit.unitId.isBlank() || propertyId.isBlank()) return false
        if (runCatching { NumericWriteBoundary.float(unit.kaltmiete); NumericWriteBoundary.float(unit.wohnflaeche) }.isFailure) return false
        if (!isCloudActive()) return false
        val uid = getCurrentUser()?.uid ?: return false
        return try {
            val col = getWohneinheitenCollection(uid) ?: return false
            val data = wohneinheitToMap(unit) + ("propertyId" to propertyId)
            col.document(unitDocumentKey(propertyId, unit.unitId))
                .set(data)
                .await()
            true
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error saving wohneinheit to Firestore")
            false
        }
    }

    suspend fun getWohneinheiten(propertyId: String = StableDocumentIdentity.LEGACY_PROPERTY_ID): List<WohneinheitStatus>? {
        if (!isCloudActive()) return null
        val uid = getCurrentUser()?.uid ?: return null
        return try {
            val col = getWohneinheitenCollection(uid) ?: return null
            val snapshot = col.get().await()
            snapshot.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                if ((data["propertyId"] as? String ?: StableDocumentIdentity.LEGACY_PROPERTY_ID) != propertyId) return@mapNotNull null
                mapToWohneinheit(data)
            }
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error fetching wohneinheiten")
            null
        }
    }

    suspend fun getReceipts(): List<Receipt>? {
        if (!isCloudActive()) return null
        val uid = getCurrentUser()?.uid ?: return null
        return try {
            val col = getReceiptsCollection(uid) ?: return null
            val snapshot = col.get().await()
            snapshot.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                mapToReceipt(data)
            }
        } catch (e: Exception) {
            DiagnosticLog.e(TAG, "Error fetching receipts")
            null
        }
    }

    private fun receiptToMap(receipt: Receipt): Map<String, Any> {
        return mapOf(
            "id" to receipt.id,
            "aussteller" to receipt.aussteller,
            "datum" to receipt.datum,
            "uhrzeit" to receipt.uhrzeit,
            "bruttobetrag" to receipt.bruttobetrag,
            "hauptkategorie" to receipt.hauptkategorie,
            "unterkategorie" to receipt.unterkategorie,
            "kontoNr" to receipt.kontoNr,
            "beschreibung" to receipt.beschreibung,
            "isEigenleistungSanierung" to receipt.isEigenleistungSanierung,
            "imageUrl" to receipt.imageUrl,
            "wohneinheit" to receipt.wohneinheit,
            "propertyId" to receipt.propertyId,
            "mieter" to receipt.mieter,
            "isArchivedToDrive" to receipt.isArchivedToDrive
        )
    }

    private fun mapToReceipt(map: Map<String, Any>): Receipt {
        return Receipt(
            id = (map["id"] as? Long)?.toInt() ?: (map["id"] as? Double)?.toInt() ?: 0,
            aussteller = map["aussteller"] as? String ?: "",
            datum = map["datum"] as? String ?: "",
            uhrzeit = map["uhrzeit"] as? String ?: "",
            bruttobetrag = (map["bruttobetrag"] as? Double) ?: (map["bruttobetrag"] as? Long)?.toDouble() ?: 0.0,
            hauptkategorie = map["hauptkategorie"] as? String ?: "",
            unterkategorie = map["unterkategorie"] as? String ?: "",
            kontoNr = map["kontoNr"] as? String ?: "",
            beschreibung = map["beschreibung"] as? String ?: "",
            isEigenleistungSanierung = map["isEigenleistungSanierung"] as? Boolean ?: false,
            imageUrl = map["imageUrl"] as? String ?: "",
            wohneinheit = map["wohneinheit"] as? String ?: "",
            propertyId = map["propertyId"] as? String ?: StableDocumentIdentity.LEGACY_PROPERTY_ID,
            mieter = map["mieter"] as? String ?: "",
            isArchivedToDrive = map["isArchivedToDrive"] as? Boolean ?: false
        )
    }

    private fun wohneinheitToMap(unit: WohneinheitStatus): Map<String, Any> {
        return mapOf(
            "name" to unit.name,
            "label" to unit.label,
            "status" to unit.status,
            "mieter" to unit.mieter,
            "kaltmiete" to unit.kaltmiete,
            "wohnflaeche" to unit.wohnflaeche,
            "mietvertragsstart" to unit.mietvertragsstart,
            "unitId" to unit.unitId
        )
    }

    private fun mapToWohneinheit(map: Map<String, Any>): WohneinheitStatus {
        return WohneinheitStatus(
            name = map["name"] as? String ?: "",
            label = map["label"] as? String ?: "",
            status = map["status"] as? String ?: "",
            mieter = map["mieter"] as? String ?: "",
            kaltmiete = (map["kaltmiete"] as? Double) ?: (map["kaltmiete"] as? Long)?.toDouble() ?: 0.0,
            wohnflaeche = (map["wohnflaeche"] as? Double) ?: (map["wohnflaeche"] as? Long)?.toDouble() ?: 0.0,
            mietvertragsstart = map["mietvertragsstart"] as? String ?: "",
            unitId = map["unitId"] as? String ?: ""
        )
    }
}
