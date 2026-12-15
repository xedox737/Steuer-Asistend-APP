package com.example.ui

import com.example.util.DateFormatUtils

import com.example.util.DiagnosticLog

import com.example.data.driveAuthoredState
import com.example.data.parseCamtV8
import android.app.Application
import androidx.room.withTransaction
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.api.ExtractedReceipt
import com.example.api.GeminiClient
import com.example.api.GoogleDriveClient
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.OpenAiAnalysisException
import com.example.api.OpenAiClient
import com.example.api.ReceiptAnalysisProvider
import com.example.data.AppDatabase
import com.example.data.Receipt
import com.example.data.ReceiptRepository
import com.example.data.PropertyMetadata
import com.example.data.toEntity
import com.example.util.PdfExporter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import com.example.data.DriveAuthorizationRequired
import com.example.data.DriveConnectionFailure
import com.example.data.FirestoreService

enum class AppScreen {
    DASHBOARD,
    RECEIPTS_LIST,
    ADD_RECEIPT,
    LOGBOOK,
    LEDGER,
    RENT_OVERVIEW,
    TAX_CALCULATOR,
    DOCUMENTS,
    PROPERTIES,
    BANK,
    RECEIPT_DETAIL,
    DATEV_EXPORT,
    MORE
}

sealed interface ScanUiState {
    object Idle : ScanUiState
    object Loading : ScanUiState
    data class Success(val receipt: ExtractedReceipt, val localImagePaths: String = "") : ScanUiState
    data class Error(val message: String) : ScanUiState
}

data class MockReceiptTemplate(
    val title: String,
    val text: String,
    val filename: String
)

data class BankUndoNotice(val id: Long = 0L, val message: String = "")

data class WohneinheitStatus(
    val name: String,
    val label: String,
    val status: String, // "Vermietet", "Leerstand", "Sanierung"
    val mieter: String,
    val kaltmiete: Double,
    val wohnflaeche: Double,
    val mietvertragsstart: String = "",
    val unitId: String = ""
)

data class LearnedVendorRule(
    val aussteller: String,
    val hauptkategorie: String,
    val unterkategorie: String,
    val kontoNr: String,
    val wohneinheit: String = "",
    val count: Int = 1
)

class ReceiptViewModel(application: Application) : AndroidViewModel(application) {
    private val driveSession = java.util.concurrent.atomic.AtomicLong()
    private var driveInitializationJob: Job? = null
    private var pendingDriveInitializationRetrySession: Long? = null
    private var driveSyncJob: Job? = null
    private val driveMutationGate = kotlinx.coroutines.sync.Mutex()
    private val database = AppDatabase.getDatabase(application, viewModelScope)
    private val renovationStore = com.example.data.RenovationReviewStore(application)
    val renovationReview = renovationStore.snapshot
    private val _renovationError = MutableStateFlow<String?>(null)
    val renovationError = _renovationError.asStateFlow()
    private val _receiptCreationPropertyId = MutableStateFlow<String?>(null)
    val receiptCreationPropertyId = _receiptCreationPropertyId.asStateFlow()
    init { viewModelScope.launch { renovationStore.refresh() } }

    internal fun bankPhase2DServiceForUi(): com.example.data.BankPhase2DService = com.example.data.BankPhase2DService(
        database, com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")
    )
    private val repository = ReceiptRepository(
        database.receiptDao(),
        database.propertyDao(),
        database.receiptEntityDao(),
        database.belegDao(),
        database.exportAuditDao(),
        database.receiptDocumentDao(),
        database.managedDocumentDao()
    )
    val drivePersistenceRepository = com.example.data.DrivePersistenceRepository(application, repository)
    private val managedDocumentService = com.example.data.ManagedDocumentService(application, repository)
    private val _localOriginalMigration = MutableStateFlow<com.example.data.LocalOriginalMigration.Report?>(null)
    internal val localOriginalMigration = _localOriginalMigration.asStateFlow()
    private val _localOriginalRecoveryStatus = MutableStateFlow<String?>(null)
    internal val localOriginalRecoveryStatus = _localOriginalRecoveryStatus.asStateFlow()
    private val localOriginalRecoveryGate = kotlinx.coroutines.sync.Mutex()
    val managedDocuments: StateFlow<List<com.example.data.ManagedDocument>> = repository.allManagedDocuments.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )
    private val _documentSearchResults = MutableStateFlow<List<com.example.data.ManagedDocument>>(emptyList())
    val documentSearchResults: StateFlow<List<com.example.data.ManagedDocument>> = _documentSearchResults.asStateFlow()
    private val _documentOperationStatus = MutableStateFlow<String?>(null)
    val documentOperationStatus: StateFlow<String?> = _documentOperationStatus.asStateFlow()
    private val _pendingDocumentDuplicate = MutableStateFlow<Pair<com.example.data.ManagedDocument, com.example.data.ManagedDocument>?>(null)
    val pendingDocumentDuplicate = _pendingDocumentDuplicate.asStateFlow()
    private var pendingDocumentDuplicateUri: android.net.Uri? = null
    internal val documentAiReviewStore = DocumentAiReviewStore()
    internal val documentAiReviewState = documentAiReviewStore.state
    private val _documentMigrationPreview = MutableStateFlow<com.example.data.DocumentMigrationPreview?>(null)
    val documentMigrationPreview = _documentMigrationPreview.asStateFlow()

    val logbookTrips: StateFlow<List<com.example.data.LogbookTrip>> =
        database.logbookDao().observeTrips().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )
    val standardRoutes: StateFlow<List<com.example.data.StandardRoute>> =
        database.logbookDao().observeStandardRoutes().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private var routeDistanceService: com.example.data.RouteDistanceService =
        com.example.data.GoogleRoutesDistanceService(application) {
            AiProviderSettings.getGoogleRoutesKey(application)
        }

    internal fun setRouteDistanceServiceForTesting(service: com.example.data.RouteDistanceService) {
        routeDistanceService = service
    }


    private val sharedPrefs = com.example.data.PersistentPreferenceInventory.open(application, "google_drive_prefs")
    private val _aiProviderState = MutableStateFlow(AiProviderSettings.loadState(application))
    val aiProviderState: StateFlow<AiProviderState> = _aiProviderState.asStateFlow()

    fun saveAiProviderSettings(
        provider: ReceiptAnalysisProvider,
        model: String,
        newOpenAiKey: String,
        newGeminiKey: String,
        newGoogleRoutesKey: String = ""
    ): String? {
        return try {
            com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
                if (newOpenAiKey.isNotBlank()) {
                    AiProviderSettings.storeOpenAiKey(
                        getApplication(),
                        newOpenAiKey.toCharArray()
                    )
                }
                if (newGeminiKey.isNotBlank()) {
                    AiProviderSettings.storeGeminiKey(
                        getApplication(),
                        newGeminiKey.toCharArray()
                    )
                }
                if (newGoogleRoutesKey.isNotBlank()) {
                    AiProviderSettings.storeGoogleRoutesKey(
                        getApplication(),
                        newGoogleRoutesKey.toCharArray()
                    )
                }
                val onlyGoogleUpdate = newGoogleRoutesKey.isNotBlank() &&
                    newOpenAiKey.isBlank() && newGeminiKey.isBlank() &&
                    selectedProviderIsUnavailable(provider)
                if (onlyGoogleUpdate) {
                    _aiProviderState.value = AiProviderSettings.loadState(getApplication())
                    return null
                }
                _aiProviderState.value = AiProviderSettings.saveSelection(
                    context = getApplication(),
                    provider = provider,
                    model = model
                )
                null
            }
        } catch (e: IllegalArgumentException) {
            e.message ?: "KI-Einstellungen konnten nicht gespeichert werden."
        } catch (_: Exception) {
            "Der API-Schlüssel konnte auf diesem Gerät nicht sicher gespeichert werden."
        }
    }

    private fun selectedProviderIsUnavailable(provider: ReceiptAnalysisProvider): Boolean {
        val state = AiProviderSettings.loadState(getApplication())
        return when (provider) {
            ReceiptAnalysisProvider.OPENAI -> !state.hasOpenAiKey
            ReceiptAnalysisProvider.GEMINI -> !state.hasGeminiKey
        }
    }

    private suspend fun <T> withGeminiKey(block: suspend (CharArray) -> T): T? {
        val key = AiProviderSettings.getGeminiKey(getApplication()) ?: return null
        return try {
            block(key)
        } finally {
            key.fill('\u0000')
        }
    }

    fun deleteOpenAiKey() {
        _aiProviderState.value = AiProviderSettings.clearOpenAiKey(getApplication())
    }

    fun deleteGoogleRoutesKey() {
        _aiProviderState.value = AiProviderSettings.clearGoogleRoutesKey(getApplication())
    }

    fun deleteGeminiKey() {
        _aiProviderState.value = AiProviderSettings.clearGeminiKey(getApplication())
    }
    private val learnedRulesPrefs = com.example.data.PersistentPreferenceInventory.open(application, "ki_learned_rules_prefs")

    // KI Adaptive Learning Rules State
    private val _learnedRules = MutableStateFlow<List<LearnedVendorRule>>(emptyList())
    val learnedRules: StateFlow<List<LearnedVendorRule>> = _learnedRules.asStateFlow()

    val learnedRulesCount: StateFlow<Int> = _learnedRules.map { it.size }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    // --- 5 NEW GEMINI KI FEATURES STATE ---
    private val _taxPlausibilityReport = MutableStateFlow<com.example.api.TaxPlausibilityReport?>(null)
    val taxPlausibilityReport = _taxPlausibilityReport.asStateFlow()
    private val _isAnalyzingTaxPlausibility = MutableStateFlow(false)
    val isAnalyzingTaxPlausibility = _isAnalyzingTaxPlausibility.asStateFlow()

    private val _tenantUtilityStatement = MutableStateFlow<com.example.api.TenantUtilityStatement?>(null)
    val tenantUtilityStatement = _tenantUtilityStatement.asStateFlow()
    private val _isGeneratingUtilityStatement = MutableStateFlow(false)
    val isGeneratingUtilityStatement = _isGeneratingUtilityStatement.asStateFlow()

    private val _rentYieldReport = MutableStateFlow<com.example.api.RentYieldOptimizationReport?>(null)
    val rentYieldReport = _rentYieldReport.asStateFlow()
    private val _isOptimizingRentYield = MutableStateFlow(false)
    val isOptimizingRentYield = _isOptimizingRentYield.asStateFlow()

    private val _damageAssessment = MutableStateFlow<com.example.api.DamageAssessmentResult?>(null)
    val damageAssessment = _damageAssessment.asStateFlow()
    private val _isAssessingDamage = MutableStateFlow(false)
    val isAssessingDamage = _isAssessingDamage.asStateFlow()

    private val _contractAnalysis = MutableStateFlow<com.example.api.ContractAnalysisResult?>(null)
    val contractAnalysis = _contractAnalysis.asStateFlow()
    private val _isAnalyzingContract = MutableStateFlow(false)
    val isAnalyzingContract = _isAnalyzingContract.asStateFlow()

    private val _bankStatementResult = MutableStateFlow<com.example.api.BankStatementReconciliationResult?>(null)
    val bankStatementResult = _bankStatementResult.asStateFlow()
    private val _isMatchingBankStatement = MutableStateFlow(false)
    val isMatchingBankStatement = _isMatchingBankStatement.asStateFlow()
    private val _bankStatementResetVersion = MutableStateFlow(0)
    val bankStatementResetVersion = _bankStatementResetVersion.asStateFlow()
    private val _bankImportStatus = MutableStateFlow<String?>(null)
    val bankImportStatus: StateFlow<String?> = _bankImportStatus.asStateFlow()
    private val _pendingBankAccountImports = MutableStateFlow<List<com.example.data.BankImportBatch>>(emptyList())
    val pendingBankAccountImports = _pendingBankAccountImports.asStateFlow()

    fun cancelBankAccountImport() {
        _pendingBankAccountImports.value = emptyList()
        _bankImportStatus.value = "Import abgebrochen. Es wurden keine Buchungen übernommen."
    }

    fun confirmBankAccountImport(accountId: String? = null, newAccountName: String = "") {
        val batches = _pendingBankAccountImports.getAndUpdate { emptyList() }
        if (batches.isEmpty()) return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val selected = accountId?.let { database.bankDao().getAccount(it) }
                    ?: newAccountName.trim().takeIf(String::isNotBlank)?.let {
                        com.example.data.BankAccount("bank-${java.util.UUID.randomUUID()}", it)
                    } ?: throw IllegalArgumentException("Bitte ein vorhandenes Konto wählen oder einen Kontonamen eingeben.")
                val (inserted, duplicates) = persistBankImportBatches(batches, selected)
                _bankImportStatus.value = "$inserted neue Buchungen • $duplicates Dubletten." +
                    batches.flatMap { it.errors }.joinToString("\n", prefix = if (batches.any { it.errors.isNotEmpty() }) "\n" else "") { it.message }
            } catch (e: Exception) {
                _pendingBankAccountImports.compareAndSet(emptyList(), batches)
                _bankImportStatus.value = "Import fehlgeschlagen: ${e.message}"
            }
        }
    }

    private suspend fun persistBankImportBatches(
        batches: List<com.example.data.BankImportBatch>,
        selected: com.example.data.BankAccount? = null
    ): Pair<Int, Int> = database.withTransaction {
        var inserted = 0
        var duplicates = 0
        for (batch in batches) {
            val dao = database.bankDao()
            val resolved = com.example.data.BankImportAccountResolver.resolve(batch, dao.getAllAccounts(), selected)
            dao.upsertAccount(resolved.account)
            val results = dao.insertTransactions(resolved.transactions)
            val added = results.count { it != -1L }
            inserted += added
            duplicates += resolved.transactions.size - added
        }
        inserted to duplicates
    }
    private val _bankUndoNotice = MutableStateFlow(BankUndoNotice())
    val bankUndoNotice: StateFlow<BankUndoNotice> = _bankUndoNotice.asStateFlow()
    private var bankUndoSnapshot: List<com.example.data.BankTransaction> = emptyList()
    private val _pendingBankTransactionId = MutableStateFlow<String?>(null)
    val pendingBankTransactionId: StateFlow<String?> = _pendingBankTransactionId.asStateFlow()
    private val _bankTransactionDetailsReturnId = MutableStateFlow<String?>(null)
    val bankTransactionDetailsReturnId: StateFlow<String?> = _bankTransactionDetailsReturnId.asStateFlow()

    // Connected means a linked credential without an explicit authorization rejection.
    // Availability/folder validation belongs to sync status/error, never to this account flag.
    // Only explicit disconnect, HTTP401 or a typed Google auth failure makes it false.
    private val _googleAccountEmail = MutableStateFlow<String?>(null)
    val googleAccountEmail: StateFlow<String?> = _googleAccountEmail.asStateFlow()

    private val _isDriveConnected = MutableStateFlow(false)
    val isDriveConnected: StateFlow<Boolean> = _isDriveConnected.asStateFlow()

    private val _isDriveSyncing = MutableStateFlow(false)
    val isDriveSyncing: StateFlow<Boolean> = _isDriveSyncing.asStateFlow()

    private val _driveSyncStatus = MutableStateFlow<String?>(null)
    val driveSyncStatus: StateFlow<String?> = _driveSyncStatus.asStateFlow()

    private val _autoDriveBackup = MutableStateFlow(true)
    val autoDriveBackup: StateFlow<Boolean> = _autoDriveBackup.asStateFlow()

    private val _driveSystemFolderStatus = MutableStateFlow("Nicht eingerichtet")
    val driveSystemFolderStatus: StateFlow<String> = _driveSystemFolderStatus.asStateFlow()

    private val _driveSyncReport = MutableStateFlow(com.example.api.DriveSyncReport.fromJson(sharedPrefs.getString("drive_sync_report", null))?.let { previous ->
        if (previous.outcome == com.example.api.DriveSyncOutcome.RUNNING) previous.copy(
            outcome = com.example.api.DriveSyncOutcome.CANCELLED,
            steps = previous.steps.map { step -> if (step.outcome == com.example.api.DriveSyncOutcome.RUNNING)
                step.copy(outcome = com.example.api.DriveSyncOutcome.CANCELLED, endMs = previous.elapsedMs,
                    failure = com.example.api.DriveSyncFailure("PROCESS_RESTART")) else step }) else previous
    })
    val driveSyncReport: StateFlow<com.example.api.DriveSyncReport?> = _driveSyncReport.asStateFlow()

    private val _lastStammdatenBackupTime = MutableStateFlow(sharedPrefs.getString("last_stammdaten_backup_time", "Nie") ?: "Nie")
    val lastStammdatenBackupTime: StateFlow<String> = _lastStammdatenBackupTime.asStateFlow()

    private val _driveSyncError = MutableStateFlow<String?>(sharedPrefs.getString("drive_sync_error", null))
    val driveSyncError: StateFlow<String?> = _driveSyncError.asStateFlow()
    @Volatile private var nativeDriveSignInFailure: com.example.api.NativeDriveSignIn.Result.Rejected? = null

    @Synchronized
    internal fun completeNativeDriveSignIn(session: Long, result: com.example.api.NativeDriveSignIn.Result) {
        if (session != driveSession.get()) return
        when (result) {
            is com.example.api.NativeDriveSignIn.Result.Authorized -> {
                nativeDriveSignInFailure = null
                connectDrive(result.email)
            }
            is com.example.api.NativeDriveSignIn.Result.Rejected -> {
                nativeDriveSignInFailure = result
                _driveSyncStatus.value = result.message
            }
        }
    }

    internal fun nativeDriveSignInSession(): Long = driveSession.get()

    class DriveConsentRequest internal constructor(
        val id: Long, val intent: android.content.Intent, internal val session: Long
    )
    private val consentIds = java.util.concurrent.atomic.AtomicLong()
    private val _driveConsentRequest = MutableStateFlow<DriveConsentRequest?>(null)
    val driveConsentRequest: StateFlow<DriveConsentRequest?> = _driveConsentRequest.asStateFlow()
    private var activeDriveConsent: DriveConsentRequest? = null
    @Volatile private var consentAutomaticRetrySession: Long? = null

    @Synchronized
    fun takeDriveConsent(id: Long): DriveConsentRequest? {
        val request = _driveConsentRequest.value ?: return null
        if (request.id != id || request.session != driveSession.get()) return null
        _driveConsentRequest.value = null
        activeDriveConsent = request
        return request
    }

    @Synchronized
    fun completeDriveConsent(id: Long, granted: Boolean) {
        val request = activeDriveConsent ?: return
        if (request.id != id || request.session != driveSession.get()) return
        activeDriveConsent = null
        if (granted) {
            // Approval is not a token or proof of Drive access. Request and validate again.
            val initialization = driveInitializationJob
            val synchronization = driveSyncJob
            viewModelScope.launch(Dispatchers.IO) {
                initialization?.join()
                synchronization?.join()
                if (request.session == driveSession.get()) {
                    consentAutomaticRetrySession = request.session
                    initializeDrivePersistence()
                }
            }
        } else {
            _driveSyncStatus.value = "Google-Freigabe abgebrochen"
            _driveSyncError.value = "Drive-Freigabe nicht abgeschlossen. Konto und lokale Daten bleiben erhalten. Bitte erneut synchronisieren."
        }
    }

    @Synchronized
    private fun requestDriveConsent(intent: android.content.Intent, session: Long) {
        ensureDriveSession(session)
        if (consentAutomaticRetrySession == session) {
            // Never loop Google dialogs when approval did not resolve the request.
            consentAutomaticRetrySession = null
            return
        }
        if (_driveConsentRequest.value == null && activeDriveConsent == null) {
            _driveConsentRequest.value = DriveConsentRequest(consentIds.incrementAndGet(), intent, session)
        }
    }

    private val _driveTestState = MutableStateFlow<DriveTestState?>(null)
    val driveTestState: StateFlow<DriveTestState?> = _driveTestState.asStateFlow()

    private val _duplicateCleanupState =
        MutableStateFlow<DuplicateCleanupUiState>(DuplicateCleanupUiState.Idle)
    val duplicateCleanupState: StateFlow<DuplicateCleanupUiState> =
        _duplicateCleanupState.asStateFlow()
    private var duplicateCleanupController: DuplicateCleanupController? = null
    private var duplicateCleanupFeature: com.example.data.DuplicateCleanupFeature? = null

    // Google Drive Restore State
    private val _restorePreview = MutableStateFlow<com.example.data.DriveRestorePreviewResult?>(null)
    val restorePreview: StateFlow<com.example.data.DriveRestorePreviewResult?> = _restorePreview.asStateFlow()

    private val _restoreReport = MutableStateFlow<com.example.data.DriveRestoreReport?>(null)
    val restoreReport: StateFlow<com.example.data.DriveRestoreReport?> = _restoreReport.asStateFlow()

    private val _isRestoreRequired = MutableStateFlow(false)
    val isRestoreRequired: StateFlow<Boolean> = _isRestoreRequired.asStateFlow()

    private val _isRestoring = MutableStateFlow(false)
    val isRestoring: StateFlow<Boolean> = _isRestoring.asStateFlow()

    // Wohneinheiten Status State
    private val _wohneinheitenStatus = MutableStateFlow<List<WohneinheitStatus>>(emptyList())
    val wohneinheitenStatus: StateFlow<List<WohneinheitStatus>> = _wohneinheitenStatus.asStateFlow()

    // Firestore Cloud Sync State
    private val _isCloudActive = MutableStateFlow(false)
    val isCloudActive: StateFlow<Boolean> = _isCloudActive.asStateFlow()

    // Firebase Auth State
    private val _currentUser = MutableStateFlow<com.google.firebase.auth.FirebaseUser?>(null)
    val currentUser: StateFlow<com.google.firebase.auth.FirebaseUser?> = _currentUser.asStateFlow()

    // All receipts
    val receipts: StateFlow<List<Receipt>> = repository.allReceipts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val bankAccounts: StateFlow<List<com.example.data.BankAccount>> =
        database.bankDao().observeAccounts().stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val bankTransactions: StateFlow<List<com.example.data.BankTransaction>> =
        database.bankDao().observeTransactions().stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val bankReceiptLinks: StateFlow<List<com.example.data.BankReceiptLink>> =
        database.bankDao().observeLinks().stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val bankLearningRules: StateFlow<List<com.example.data.BankLearningRule>> =
        database.bankLearningRuleDao().observeRules().stateIn(
            scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList()
        )

    val bankRentAssignments: StateFlow<List<com.example.data.BankRentAssignment>> =
        database.bankRentAssignmentDao().observeAll().stateIn(
            scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList()
        )

    val bankLoanAssignments: StateFlow<List<com.example.data.BankLoanAssignment>> =
        database.bankLoanAssignmentDao().observeAll().stateIn(
            scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList()
        )

    val bankRecurringPatterns: StateFlow<List<com.example.data.BankRecurringPattern>> =
        database.bankRecurringPatternDao().observeAll().stateIn(
            scope = viewModelScope, started = SharingStarted.Eagerly, initialValue = emptyList()
        )

    val bankRecurringAnalysis: StateFlow<com.example.data.RecurringPaymentAnalysis> =
        bankTransactions.map { transactions ->
            com.example.data.BankRecurringPaymentDetector.detect(transactions, java.time.LocalDate.now())
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.example.data.RecurringPaymentAnalysis(emptyList(), emptySet(), emptySet())
        )
    private val _dismissedBankLoanTransactions = MutableStateFlow<Set<String>>(emptySet())
    private val _dismissedBankRentTransactions = MutableStateFlow<Set<String>>(emptySet())

    val bankRuleEvaluations: StateFlow<Map<String, com.example.data.BankRuleEvaluation>> =
        combine(bankTransactions, bankLearningRules) { transactions, rules ->
            transactions.associate { it.transactionId to com.example.data.BankRuleEngine.evaluate(it, rules) }
        }.flowOn(Dispatchers.Default).stateIn(scope=viewModelScope, started=SharingStarted.WhileSubscribed(5_000), initialValue=emptyMap())

    val bankMatchSuggestions: StateFlow<Map<String, com.example.data.BankMatchSuggestion>> =
        combine(bankTransactions, receipts, bankReceiptLinks, bankLearningRules) { transactions, currentReceipts, links, rules ->
            val base = com.example.data.BankReceiptMatcher.bestSuggestions(transactions, currentReceipts, links)
            val transactionsById = transactions.associateBy { it.transactionId }
            val receiptsById = currentReceipts.associateBy { it.id }
            base.mapValues { (transactionId, suggestion) ->
                val tx = transactionsById[transactionId]
                val receipt = receiptsById[suggestion.receiptId]
                if (tx != null && receipt != null) com.example.data.BankRuleScoring.enhance(suggestion, tx, receipt, rules) else suggestion
            }
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap()
        )

    val deletedReceipts: StateFlow<List<Receipt>> = repository.deletedReceipts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val receiptEntities: StateFlow<List<com.example.data.ReceiptEntity>> = repository.allReceiptEntities
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val properties: StateFlow<List<PropertyMetadata>> = repository.allProperties
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val renovationSummaries = combine(properties, receipts, renovationReview, managedDocuments) { all, currentReceipts, review, documents ->
        all.associate { property -> property.propertyId to
            com.example.data.RenovationReviewCalculator.calculate(property, currentReceipts, review, documents) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun clearRenovationError() { _renovationError.value = null }

    fun saveRenovationMeasure(measure: com.example.data.RenovationMeasure, onSaved: () -> Unit = {}) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(measure.propertyId)) { "Bitte eine gültige Immobilie wählen." }
                    require(measure.unitId.isBlank() || getWohneinheitenForProperty(property).any { it.unitId == measure.unitId }) { "Die Einheit gehört nicht zur gewählten Immobilie." }
                    val documents = database.managedDocumentDao().getAll().associateBy { it.documentId }
                    val existingRefs = renovationReview.value.measures.firstOrNull { it.id == measure.id }?.evidence.orEmpty()
                    require(measure.evidence.all { it in existingRefs || documents[it.documentId]?.propertyId == property.propertyId }) { "Ein Nachweis fehlt oder gehört zu einem anderen Objekt." }
                    renovationStore.saveMeasure(measure)
                }
                _renovationError.value = null
                onSaved()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Die Maßnahme konnte nicht gespeichert werden." }
        }
    }

    fun saveRenovationRelation(relation: com.example.data.RenovationReceiptRelation, onSaved: () -> Unit = {}) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val receipt = database.receiptDao().getAllReceiptsList().singleOrNull { it.internalId == relation.receiptInternalId }
                    require(receipt?.propertyId == relation.propertyId) { "Beleg und Immobilie passen nicht zusammen. Bitte die Zuordnung erneut prüfen." }
                    val measure = renovationReview.value.measures.firstOrNull { it.id == relation.renovationMeasureId }
                    require(measure?.unitId.isNullOrBlank() || measure?.unitId == receipt?.unitId) { "Beleg und Maßnahme gehören zu unterschiedlichen Einheiten." }
                    require(relation.confirmedNetAmount == null || relation.confirmedNetAmount <= kotlin.math.abs(receipt!!.bruttobetrag) + 0.01) { "Der Nettobetrag darf den Bruttobetrag nicht übersteigen." }
                    renovationStore.saveRelation(relation)
                }
                _renovationError.value = null
                onSaved()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Die Belegzuordnung konnte nicht gespeichert werden." }
        }
    }

    fun exportRenovationReport(propertyId: String, onCreated: (File) -> Unit) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            try {
                val file = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    renovationStore.refresh()
                    val property = requireNotNull(database.propertyDao().getPropertyByPropertyId(propertyId)) { "Die Immobilie ist nicht verfügbar." }
                    val summary = com.example.data.RenovationReviewCalculator.calculate(property,
                        database.receiptDao().getAllReceiptsList(), renovationReview.value, database.managedDocumentDao().getAll())
                    val lines = com.example.util.RenovationAdvisorReport.lines(summary,
                        getWohneinheitenForProperty(property).associate { it.unitId to it.name }, database.managedDocumentDao().getAll())
                    val folder = File(getApplication<Application>().cacheDir, "reports").apply { mkdirs() }
                    File(folder, "Sanierungspruefung-${java.util.UUID.randomUUID()}.pdf").apply {
                        writeBytes(com.example.util.PdfExporter.createRenovationReviewPdf(lines))
                    }
                }
                onCreated(file)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _renovationError.value = e.message ?: "Der Bericht konnte nicht erstellt werden." }
        }
    }

    fun startReceiptForProperty(propertyId: String) {
        setScreen(AppScreen.ADD_RECEIPT)
        _receiptCreationPropertyId.value = propertyId
    }

    private val _selectedPropertyId = MutableStateFlow(sharedPrefs.getString("selected_property_id", "").orEmpty())
    val selectedPropertyId: StateFlow<String> = _selectedPropertyId.asStateFlow()

    val propertyMetadata: StateFlow<PropertyMetadata?> = combine(properties, _selectedPropertyId) { all, selectedId ->
        all.firstOrNull { it.propertyId == selectedId && it.status != "Archiviert" }
            ?: all.firstOrNull { it.status != "Archiviert" }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val bankRentSuggestions: StateFlow<Map<String, List<BankRentSuggestion>>> =
        combine(
            combine(bankTransactions, bankRentAssignments, bankLearningRules) { txs, assignments, rules -> Triple(txs, assignments, rules) },
            combine(properties, receipts, bankReceiptLinks) { props, currentReceipts, links -> Triple(props, currentReceipts, links) },
            _dismissedBankRentTransactions
        ) { core, rentalSources, dismissed ->
            val (transactions, assignments, rules) = core
            val (allProperties, currentReceipts, links) = rentalSources
            val unitsByProperty = allProperties.associate { property ->
                property.propertyId to getWohneinheitenForProperty(property)
            }
            val candidateBatch = BankRentCandidateFactory.Batch(
                context = getApplication(), properties = allProperties, unitsByProperty = unitsByProperty,
                receipts = currentReceipts, assignments = assignments,
                allTransactions = transactions, receiptLinks = links
            )
            transactions.asSequence()
                .filter { it.isIncome && it.transactionId !in dismissed }
                .mapNotNull { transaction ->
                    val candidates = candidateBatch.build(transaction)
                    BankRentMatcher.match(transaction, candidates, rules)
                        .takeIf { it.isNotEmpty() }
                        ?.let { transaction.transactionId to it }
                }.toMap()
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope, started = SharingStarted.WhileSubscribed(5_000), initialValue = emptyMap()
        )

    val propertyReceipts: StateFlow<List<Receipt>> = combine(receipts, propertyMetadata) { items, property ->
        if (property == null) items else items.filter {
            it.propertyId == property.propertyId ||
                (property.id == 1 && it.propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val allLoans: StateFlow<List<com.example.data.Loan>> =
        database.loanDao().getAllLoansFlow()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = emptyList()
            )

    val loans: StateFlow<List<com.example.data.Loan>> = combine(allLoans, propertyMetadata) { items, property ->
        if (property == null) items else items.filter {
            it.propertyId == property.propertyId ||
                (property.id == 1 && it.propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())


    val bankLoanSuggestions: StateFlow<Map<String, List<com.example.data.BankLoanSuggestion>>> =
        combine(bankTransactions, allLoans, bankAccounts, bankLearningRules, _dismissedBankLoanTransactions) { transactions, currentLoans, accounts, rules, dismissed ->
            val accountsById = accounts.associateBy { it.accountId }
            transactions.asSequence()
                .filterNot { it.transactionId in dismissed }
                .filterNot { tx -> bankLoanAssignments.value.any { it.transactionId == tx.transactionId } }
                .mapNotNull { tx ->
                    com.example.data.BankLoanMatcher.suggestions(tx, currentLoans, accountsById[tx.accountId], transactions, rules)
                        .takeIf { it.isNotEmpty() }?.let { tx.transactionId to it }
                }.toMap()
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap()
        )


    val bankPhase2DAnalysis: StateFlow<com.example.data.BankPhase2DAnalysis> =
        combine(
            combine(bankTransactions, receipts, bankReceiptLinks, bankLearningRules) { txs, currentReceipts, links, rules ->
                arrayOf(txs, currentReceipts, links, rules)
            },
            combine(bankMatchSuggestions, bankRentAssignments, bankLoanAssignments, bankRecurringPatterns) { one, rent, loan, recurring ->
                arrayOf(one, rent, loan, recurring)
            }
        ) { base, classified ->
            @Suppress("UNCHECKED_CAST")
            com.example.data.BankPhase2DEngine.analyze(
                transactions = base[0] as List<com.example.data.BankTransaction>,
                receipts = base[1] as List<Receipt>,
                links = base[2] as List<com.example.data.BankReceiptLink>,
                rules = base[3] as List<com.example.data.BankLearningRule>,
                oneToOne = classified[0] as Map<String, com.example.data.BankMatchSuggestion>,
                rentAssignments = classified[1] as List<com.example.data.BankRentAssignment>,
                loanAssignments = classified[2] as List<com.example.data.BankLoanAssignment>,
                recurringPatterns = classified[3] as List<com.example.data.BankRecurringPattern>
            )
        }.flowOn(Dispatchers.Default).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = com.example.data.BankPhase2DAnalysis(emptyList(), emptyList())
        )

    val bankPhase2DCombinations: StateFlow<List<com.example.data.BankCombinationSuggestion>> =
        bankPhase2DAnalysis.map { it.combinations }.stateIn(
            scope = viewModelScope, started = SharingStarted.WhileSubscribed(5_000), initialValue = emptyList()
        )

    val bankPhase2DReviewQueue: StateFlow<List<com.example.data.BankReviewItem>> =
        bankPhase2DAnalysis.map { it.queue }.stateIn(
            scope = viewModelScope, started = SharingStarted.WhileSubscribed(5_000), initialValue = emptyList()
        )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _localOriginalMigration.value = com.example.data.LocalOriginalMigration(application, database).run()
            } catch (error: CancellationException) { throw error
            } catch (_: Exception) {
                _localOriginalMigration.value = com.example.data.LocalOriginalMigration.Report(0,
                    listOf("Die Übernahme älterer Originalverweise konnte nicht abgeschlossen werden. Bitte Datenintegrität prüfen."))
            }
        }
        // Initialize Firestore
        FirestoreService.initialize(application)
        _isCloudActive.value = FirestoreService.isCloudActive()
        _currentUser.value = FirestoreService.getCurrentUser()

        // Automatically connect to Google Drive on app launch
        val isExplicitlyDisconnected = sharedPrefs.getBoolean("user_disconnected", false)
        val savedEmail = sharedPrefs.getString("connected_email", null)?.takeIf { it.isNotBlank() }

        if (!isExplicitlyDisconnected && savedEmail != null) {
            // Restore credentials as stored. Restart is neither a new login nor a token renewal.
            _googleAccountEmail.value = savedEmail
            if (sharedPrefs.getBoolean("drive_reauthorization_required", false)) {
                _driveSyncStatus.value = "Google-Autorisierung erforderlich"
            } else {
                _isDriveConnected.value = true
                initializeDrivePersistence()
            }
        } else {
            _googleAccountEmail.value = savedEmail
            _isDriveConnected.value = false
        }
        
        _autoDriveBackup.value = sharedPrefs.getBoolean("auto_backup", true)
        
        // Initialize residential units status & collect updates from property metadata (Stammdaten)
        _wohneinheitenStatus.value = getWohneinheitenFromPrefs()
        viewModelScope.launch {
            propertyMetadata.collect { meta ->
                if (meta != null && meta.wohneinheiten.isNotEmpty()) {
                    _wohneinheitenStatus.value = getWohneinheitenForProperty(meta)
                }
            }
        }

        // Sync with Firestore Cloud
        syncWithCloud()

        // Automatically trigger Google Drive sync on app call/startup
        if (_isDriveConnected.value && _autoDriveBackup.value) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(1200)
                syncAllToDriveAutomatically()
            }
        }

        // Load KI Learned Vendor Rules
        loadLearnedRules()
    }

    // --- KI ADAPTIVE LEARNING SYSTEM ---
    fun loadLearnedRules() {
        viewModelScope.launch(Dispatchers.IO) {
            val rulesList = mutableListOf<LearnedVendorRule>()
            val allPrefs = learnedRulesPrefs.all
            for ((key, value) in allPrefs) {
                if (key.startsWith("rule_") && value is String) {
                    runCatching { com.example.data.LearnedVendorRuleCodec.decode(value) }
                        .onSuccess { rulesList.add(it) }
                        .onFailure { _driveSyncStatus.value = it.message }

                }
            }
            _learnedRules.value = rulesList.sortedByDescending { it.count }
        }
    }

    fun learnVendorRule(
        aussteller: String,
        hauptkategorie: String,
        unterkategorie: String,
        kontoNr: String,
        wohneinheit: String = ""
    ) {
        val cleanAussteller = aussteller.trim()
        if (cleanAussteller.isEmpty() || cleanAussteller.lowercase().contains("unbekannt")) return

        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val normalizedKey = "rule_" + cleanAussteller.lowercase().replace(Regex("[^a-z0-9]"), "_")
            val existingString = learnedRulesPrefs.getString(normalizedKey, null)
            val previous = existingString?.let { raw ->
                runCatching { com.example.data.LearnedVendorRuleCodec.decode(raw) }.getOrElse {
                    _driveSyncStatus.value = it.message; return@launch
                }
            }
            if (previous != null && !previous.aussteller.equals(cleanAussteller, true)) {
                _driveSyncStatus.value = "Der Händlername kollidiert mit einer vorhandenen Regel. Die bestehende Regel bleibt erhalten."
                return@launch
            }
            val serialized = com.example.data.LearnedVendorRuleCodec.encode(LearnedVendorRule(cleanAussteller,
                hauptkategorie, unterkategorie, kontoNr, wohneinheit, (previous?.count ?: 0) + 1))
            learnedRulesPrefs.edit().putString(normalizedKey, serialized).apply()

            loadLearnedRules()
        }
    }

    fun deleteLearnedRule(aussteller: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val normalizedKey = "rule_" + aussteller.trim().lowercase().replace(Regex("[^a-z0-9]"), "_")
            learnedRulesPrefs.edit().remove(normalizedKey).apply()
            loadLearnedRules()
        }
    }

    fun clearAllLearnedRules() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val editor = learnedRulesPrefs.edit()
            learnedRulesPrefs.all.keys.forEach { k ->
                if (k.startsWith("rule_")) editor.remove(k)
            }
            editor.apply()
            loadLearnedRules()
        }
    }

    fun getUserLearnedRulesPromptContext(): String {
        val explicitRules = _learnedRules.value
        val sb = StringBuilder()

        if (explicitRules.isNotEmpty()) {
            explicitRules.take(20).forEach { r ->
                sb.append("- Händler \"${r.aussteller}\": Hauptkategorie \"${r.hauptkategorie}\", Unterkategorie \"${r.unterkategorie}\", Konto \"${r.kontoNr}\"")
                if (r.wohneinheit.isNotEmpty() && r.wohneinheit != "Gesamtobjekt / Allgemein") {
                    sb.append(", Wohneinheit \"${r.wohneinheit}\"")
                }
                sb.append("\n")
            }
        }

        // Aggregate past receipt patterns from database as additional memory
        val existingReceipts = receipts.value
        if (existingReceipts.isNotEmpty()) {
            val vendorGroups = existingReceipts.filter { it.aussteller.isNotBlank() }
                .groupBy { it.aussteller.trim() }

            vendorGroups.forEach { (vendor, list) ->
                val alreadyExplicit = explicitRules.any { it.aussteller.equals(vendor, ignoreCase = true) }
                if (!alreadyExplicit && list.isNotEmpty()) {
                    val topReceipt = list.maxByOrNull { it.id }!!
                    sb.append("- Händler \"${vendor}\": Hauptkategorie \"${topReceipt.hauptkategorie}\", Unterkategorie \"${topReceipt.unterkategorie}\", Konto \"${topReceipt.kontoNr}\"\n")
                }
            }
        }

        return sb.toString().trim()
    }

    private fun scopedUnitPrefix(propertyId: String, unitId: String): String =
        "property_${propertyId}_unitid_${unitId}_"

    private fun scopedUnitNamePrefix(propertyId: String, unitName: String): String =
        "property_${propertyId}_unit_${unitName}_"

    private fun resolveUnitId(
        unitPrefs: android.content.SharedPreferences,
        propertyId: String,
        index: Int,
        name: String
    ): String {
        val legacyAllowed = propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID
        return unitPrefs.getString(scopedUnitNamePrefix(propertyId, name) + "id", null)
            ?: (if (legacyAllowed) unitPrefs.getString("unit_id_$name", null) else null)
            ?: com.example.data.StableDocumentIdentity.legacyUnitId(propertyId, name)
    }

    private fun loadUnit(
        unitPrefs: android.content.SharedPreferences,
        propertyId: String,
        index: Int,
        name: String
    ): WohneinheitStatus {
        return loadUnitById(unitPrefs, propertyId, resolveUnitId(unitPrefs, propertyId, index, name), name)
    }

    private fun loadUnitById(unitPrefs: android.content.SharedPreferences, propertyId: String, unitId: String, name: String): WohneinheitStatus {
        var migrationWriter: java.io.Closeable? = null
        fun publishMigration(action: () -> Unit) {
            if (migrationWriter == null) migrationWriter = com.example.data.OfflineBackupCoordinator.shared.beginWrite()
            action()
        }
        try {
            val idPrefix = scopedUnitPrefix(propertyId, unitId)
            val namePrefix = scopedUnitNamePrefix(propertyId, name)
            val aliasMatches = com.example.data.UnitIdentity.legacyAliasMatches(unitPrefs, propertyId, unitId, name)
            val legacyAllowed = propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID && aliasMatches

            fun string(field: String, legacyKey: String, default: String): String {
                if (unitPrefs.contains(idPrefix + field)) return unitPrefs.getString(idPrefix + field, default) ?: default
                if (aliasMatches && unitPrefs.contains(namePrefix + field)) {
                    val value = unitPrefs.getString(namePrefix + field, default) ?: default
                    publishMigration { unitPrefs.edit().putString(idPrefix + field, value).apply() }
                    return value
                }
                if (legacyAllowed && unitPrefs.contains(legacyKey)) {
                    val value = unitPrefs.getString(legacyKey, default) ?: default
                    publishMigration { unitPrefs.edit().putString(idPrefix + field, value).apply() }
                    return value
                }
                return default
            }

            fun number(field: String, legacyKey: String): Double {
                if (unitPrefs.contains(idPrefix + field)) return unitPrefs.getFloat(idPrefix + field, 0f).toDouble()
                if (aliasMatches && unitPrefs.contains(namePrefix + field)) {
                    val value = unitPrefs.getFloat(namePrefix + field, 0f)
                    if (value.isFinite() && value >= 0f) publishMigration { unitPrefs.edit().putFloat(idPrefix + field, value).apply() }
                    return value.toDouble()
                }
                if (legacyAllowed && unitPrefs.contains(legacyKey)) {
                    val value = unitPrefs.getFloat(legacyKey, 0f)
                    if (value.isFinite() && value >= 0f) publishMigration { unitPrefs.edit().putFloat(idPrefix + field, value).apply() }
                    return value.toDouble()
                }
                return 0.0
            }

            val stored = WohneinheitStatus(
                name = name,
                label = string("label", "unit_label_$name", name),
                status = string("status", "unit_status_$name", "Leerstand"),
                mieter = string("mieter", "unit_mieter_$name", ""),
                kaltmiete = number("rent", "unit_rent_$name"),
                wohnflaeche = number("area", "unit_area_$name"),
                mietvertragsstart = string("start", "unit_start_$name", ""),
                unitId = unitId
            )
            val periods = TenantHistoryStore.load(getApplication(), propertyId, unitId, name)
            if (periods.isEmpty()) return stored
            val period = TenantHistoryStore.currentAt(periods)
            return if (period != null) stored.copy(
                status = "Vermietet", mieter = period.tenantName,
                kaltmiete = period.amountsAt(java.time.LocalDate.now()).kaltmiete,
                mietvertragsstart = period.startDate
            ) else stored.copy(
                status = stored.status.takeUnless { it == "Vermietet" } ?: "Leerstand",
                mieter = "", kaltmiete = 0.0, mietvertragsstart = ""
            )
        } finally {
            migrationWriter?.close()
        }
    }

    private fun loadUnits(metaUnitsStr: String, propertyId: String): List<WohneinheitStatus> {
        val unitPrefs = com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")
        return com.example.data.UnitIdentity.read(metaUnitsStr, propertyId, unitPrefs).entries
            .map { loadUnitById(unitPrefs, propertyId, it.unitId, it.name) }
    }

    fun getWohneinheitenFromPrefs(
        metaUnitsStr: String? = null,
        propertyId: String = propertyMetadata.value?.propertyId
            ?: com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID
    ): List<WohneinheitStatus> =
        loadUnits(metaUnitsStr ?: propertyMetadata.value?.wohneinheiten.orEmpty(), propertyId)

    fun getWohneinheitenForProperty(metadata: PropertyMetadata): List<WohneinheitStatus> =
        loadUnits(metadata.wohneinheiten, metadata.propertyId)

    internal fun unitIdentityError(metadata: PropertyMetadata): String? =
        com.example.data.UnitIdentity.read(metadata.wohneinheiten, metadata.propertyId,
            com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")).error

    private fun resolveReceiptUnitId(propertyId: String, unitName: String, existingUnitId: String = ""): String {
        val property = properties.value.firstOrNull { it.propertyId == propertyId }
            ?: propertyMetadata.value?.takeIf { it.propertyId == propertyId }
            ?: return ""
        return ReceiptUnitResolver.resolve(unitName, existingUnitId, getWohneinheitenForProperty(property)).unitId
    }

    private fun receiptIdentityError(receipt: Receipt): String? {
        if (receipt.unitId.isBlank()) return null
        val property = properties.value.firstOrNull { it.propertyId == receipt.propertyId }
            ?: return "Die Immobilie der Einheit ist nicht verfügbar. Bitte die Belegzuordnung prüfen."
        return ReceiptUnitResolver.error(receipt, getWohneinheitenForProperty(property))
    }

    private fun withCurrentUnitName(receipt: Receipt): Receipt {
        val property = properties.value.firstOrNull { it.propertyId == receipt.propertyId } ?: return receipt
        if (receipt.unitId.isBlank()) return receipt
        val unit = getWohneinheitenForProperty(property).singleOrNull { it.unitId == receipt.unitId } ?: return receipt
        return receipt.copy(wohneinheit = unit.name)
    }

    internal suspend fun saveInitialRentBatch(propertyId: String, rows: List<InitialRentRow>): String? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (rows.isEmpty() || rows.map { it.unitId }.distinct().size != rows.size) return@withContext "Bitte eindeutige Einheiten für die Erstbefüllung auswählen."
        val property = database.propertyDao().getPropertyByPropertyId(propertyId)
            ?: return@withContext "Die Immobilie ist nicht mehr verfügbar."
        val units = getWohneinheitenForProperty(property).associateBy { PropertyUnitScopedData.stableUnitId(propertyId, it) }
        rows.forEach { row ->
            InitialRentInput.error(row)?.let { return@withContext it }
            val unit = units[row.unitId] ?: return@withContext "Eine ausgewählte Einheit ist nicht mehr vorhanden."
            val history = TenantHistoryStore.load(getApplication(), propertyId, row.unitId, unit.name)
            if (TenantHistoryStore.hasStoredPeriods(getApplication(), propertyId, row.unitId, unit.name) ||
                !InitialRentInput.eligible(unit, history)) return@withContext "${unit.name}: vorhandene Mietdaten werden nicht überschrieben. Bitte den Mietverlauf verwenden."
        }
        val periods = rows.filter { it.status == "Vermietet" }.map { row ->
            val unit = units.getValue(row.unitId)
            unit to TenantPeriod(java.util.UUID.randomUUID().mostSignificantBits, unit.name, row.tenant.trim(), row.start.trim(), "",
                RentPlanInput.amount(row.cold)!!, RentPlanInput.amount(row.utilities)!!, RentPlanInput.amount(row.other)!!)
        }
        if (!TenantHistoryStore.saveInitialPeriods(getApplication(), propertyId, periods)) return@withContext "Die Mietdaten konnten nicht vollständig gespeichert werden oder wurden inzwischen geändert. Bitte erneut prüfen."
        rows.forEach { row ->
            val unit = units.getValue(row.unitId)
            PropertyUnitScopedData.setRentValues(getApplication(), propertyId, unit, RentPlanInput.amount(row.utilities)!!, RentPlanInput.amount(row.other)!!)
            updateWohneinheitForProperty(unit.copy(status = row.status, mieter = row.tenant.trim(), mietvertragsstart = row.start.trim(),
                kaltmiete = RentPlanInput.amount(row.cold)!!), property)
        }
        refreshPropertyUnits(propertyId)
        null
    }

    fun refreshPropertyUnits(propertyId: String) {
        val property = properties.value.firstOrNull { it.propertyId == propertyId } ?: return
        if (propertyMetadata.value?.propertyId == propertyId) _wohneinheitenStatus.value = getWohneinheitenForProperty(property)
    }

    fun updateWohneinheit(updated: WohneinheitStatus, correctCurrentContract: Boolean = false) {
        com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
            if (runCatching { com.example.data.NumericWriteBoundary.float(updated.kaltmiete); com.example.data.NumericWriteBoundary.float(updated.wohnflaeche) }.isFailure) {
                _driveSyncStatus.value = "Bitte gültige Miet- und Flächenwerte eingeben. Der Wert ist möglicherweise zu groß."
                return
            }
            val targetProperty = updated.unitId.takeIf(String::isNotBlank)?.let { stableId ->
                propertyMetadata.value?.takeIf { property -> getWohneinheitenForProperty(property).any { it.unitId == stableId } }
                    ?: properties.value.singleOrNull { property -> getWohneinheitenForProperty(property).any { it.unitId == stableId } }
            } ?: propertyMetadata.value?.takeIf { updated.unitId.isBlank() } ?: run {
                _driveSyncStatus.value = com.example.data.UnitIdentity.ERROR
                return
            }
            val existing = getWohneinheitenForProperty(targetProperty).singleOrNull {
                if (updated.unitId.isNotBlank()) it.unitId == updated.unitId else it.name == updated.name
            } ?: run { _driveSyncStatus.value = com.example.data.UnitIdentity.ERROR; return }
            if (correctCurrentContract) {
                val unitId = existing.unitId
                if (!TenantHistoryStore.correctCurrentRentalDetails(getApplication(), targetProperty.propertyId, unitId, updated)) {
                    _driveSyncStatus.value = StoredListRead.ERROR
                    return
                }
            }
            updateWohneinheitForProperty(updated, targetProperty)
        }
    }

    private fun updateWohneinheitForProperty(updated: WohneinheitStatus, targetProperty: PropertyMetadata) {
        com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
            com.example.data.NumericWriteBoundary.float(updated.kaltmiete)
            com.example.data.NumericWriteBoundary.float(updated.wohnflaeche)
            val unitPrefs = com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")
            val identities = com.example.data.UnitIdentity.read(targetProperty.wohneinheiten, targetProperty.propertyId, unitPrefs)
            if (identities.error != null) { _driveSyncStatus.value = identities.error; return }
            val identity = if (updated.unitId.isNotBlank()) identities.entries.singleOrNull { it.unitId == updated.unitId }
                else identities.entries.singleOrNull { it.name == updated.name }
            if (identity == null) { _driveSyncStatus.value = com.example.data.UnitIdentity.ERROR; return }
            val stableId = identity.unitId
            val renamed = identities.entries.map { if (it.unitId == stableId) it.copy(name = updated.name) else it }
            val encoded = runCatching { com.example.data.UnitIdentity.encode(renamed) }.getOrElse {
                _driveSyncStatus.value = it.message; return
            }
            val idPrefix = scopedUnitPrefix(targetProperty.propertyId, stableId)
            val aliasMatches = com.example.data.UnitIdentity.legacyAliasMatches(unitPrefs, targetProperty.propertyId, stableId, updated.name)

            unitPrefs.edit().apply {
                putString(idPrefix + "status", updated.status)
                putString(idPrefix + "label", if (updated.label == identity.name) updated.name else updated.label)
                putString(idPrefix + "mieter", updated.mieter)
                putFloat(idPrefix + "rent", com.example.data.NumericWriteBoundary.float(updated.kaltmiete))
                putFloat(idPrefix + "area", com.example.data.NumericWriteBoundary.float(updated.wohnflaeche))
                putString(idPrefix + "start", updated.mietvertragsstart)

                if (targetProperty.propertyId == com.example.data.StableDocumentIdentity.LEGACY_PROPERTY_ID && aliasMatches) {
                    putString("unit_status_${updated.name}", updated.status)
                    putString("unit_label_${updated.name}", updated.label)
                    putString("unit_mieter_${updated.name}", updated.mieter)
                    putFloat("unit_rent_${updated.name}", com.example.data.NumericWriteBoundary.float(updated.kaltmiete))
                    putFloat("unit_area_${updated.name}", com.example.data.NumericWriteBoundary.float(updated.wohnflaeche))
                    putString("unit_start_${updated.name}", updated.mietvertragsstart)
                    putString("unit_id_${updated.name}", stableId)
                }
            }.apply()

            val structuredProperty = targetProperty.copy(wohneinheiten = encoded)
            if (targetProperty.wohneinheiten != encoded) com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
                repository.updatePropertyMetadata(structuredProperty)
            }
            if (propertyMetadata.value?.propertyId == targetProperty.propertyId) {
                _wohneinheitenStatus.value = getWohneinheitenForProperty(structuredProperty)
            }

            if (FirestoreService.isCloudActive()) {
                com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
                    FirestoreService.saveWohneinheit(updated.copy(unitId = stableId), targetProperty.propertyId)
                }
            }

            if (_isDriveConnected.value && _autoDriveBackup.value && propertyMetadata.value?.propertyId == targetProperty.propertyId) {
                val email = _googleAccountEmail.value
                if (email != null) {
                    com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
                        try {
                            val token = getValidToken(email)
                            val folderId = GoogleDriveClient.getOrCreateFolder(token) ?: return@launch
                            GoogleDriveClient.uploadWohneinheitenCsv(token, folderId, _wohneinheitenStatus.value)
                        } catch (e: Exception) {
                            DiagnosticLog.w("ReceiptViewModel", "Drive sync postponed for units")
                        }
                    }
                }
            }
        }
    }

    fun connectDrive(email: String, accessToken: String? = null) = connectDrive(email, accessToken, 3600L)

    @Synchronized
    fun connectDrive(email: String, accessToken: String?, expiresInSeconds: Long) {
        if (email.isBlank() && accessToken.isNullOrBlank()) return
        // WebView may deliver the same redirect through both callbacks.
        val sameCredential = _googleAccountEmail.value == email &&
            sharedPrefs.getString("access_token", null) == accessToken
        if (sameCredential && driveInitializationJob?.isActive == true) return
        driveSession.incrementAndGet()
        pendingDriveInitializationRetrySession = null
        _driveConsentRequest.value = null
        activeDriveConsent = null
        consentAutomaticRetrySession = null
        driveInitializationJob?.cancel()
        driveSyncJob?.cancel()
        _isDriveSyncing.value = false
        sharedPrefs.edit().apply {
            putBoolean("user_disconnected", false)
            remove("drive_reauthorization_required")
            putString("connected_email", email)
            if (accessToken != null) {
                putString("access_token", accessToken)
                if (!sameCredential || !sharedPrefs.contains("access_token_expires_at")) {
                    putLong("access_token_expires_at", System.currentTimeMillis() + expiresInSeconds.coerceIn(0L, 86400L) * 1000L)
                }
            } else {
                // Native login/account switching must never reuse a previous web token.
                remove("access_token")
                remove("access_token_expires_at")
            }
        }.apply()
        _googleAccountEmail.value = email
        nativeDriveSignInFailure = null
        _isDriveConnected.value = true
        _driveSyncStatus.value = "Google-Konto verknüpft. Drive-Zugriff wird geprüft."
        _driveSyncError.value = null
        _driveSystemFolderStatus.value = "Wird geprüft"
        // Initialize Persistent Storage
        initializeDrivePersistence()
    }

    @Synchronized
    fun disconnectDrive() {
        driveSession.incrementAndGet()
        pendingDriveInitializationRetrySession = null
        _driveConsentRequest.value = null
        activeDriveConsent = null
        consentAutomaticRetrySession = null
        driveInitializationJob?.cancel()
        driveSyncJob?.cancel()
        _isDriveSyncing.value = false
        sharedPrefs.edit().apply {
            putBoolean("user_disconnected", true)
            remove("connected_email")
            remove("access_token")
            remove("access_token_expires_at")
            remove("drive_reauthorization_required")
        }.apply()
        _googleAccountEmail.value = null
        _isDriveConnected.value = false
        _driveSyncStatus.value = "Verbindung getrennt"
        _driveSystemFolderStatus.value = "Nicht eingerichtet"
        _driveTestState.value = null
        nativeDriveSignInFailure = null
    }

    fun runRealDriveTest() {
        if (_driveTestState.value?.isRunning == true) return
        val session = driveSession.get()
        val email = _googleAccountEmail.value.takeIf { !it.isNullOrBlank() } ?: "Nicht angemeldet"
        _driveTestState.value = DriveTestState(
            isRunning = true,
            googleAccount = email
        )
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val dateFormat = SimpleDateFormat("dd.MM.yyyy, HH:mm 'Uhr'", Locale.GERMANY)
                if (email == "Nicht angemeldet") {
                    val nowStr = dateFormat.format(Date())
                    _driveTestState.value = DriveTestState(
                        isRunning = false,
                        googleAccount = email,
                        mainFolderId = "Nicht gefunden",
                        systemFolderId = "Nicht gefunden",
                        testFileId = "Nicht erstellt",
                        uploadSuccess = false,
                        downloadSuccess = false,
                        contentIdentical = false,
                        isSuccess = false,
                        affectedAction = "Authentifizierung",
                        errorMessage = nativeDriveSignInFailure?.message
                            ?: "Kein Google-Konto angemeldet. Bitte verbinden Sie sich zuerst über Google-Login.",
                        isReAuthRequired = true,
                        testRunTime = nowStr
                    )
                    return@launch
                }

                drivePersistenceRepository.retireLegacyDriveDiagnostic()
                val token = getValidToken(email)
                ensureDriveSession(session)
                val apiResult = GoogleDriveClient.runDriveTest(token)
                val nowStr = dateFormat.format(Date())

                ensureDriveSession(session)
                if (!(apiResult.uploadSuccess && apiResult.downloadSuccess && apiResult.contentIdentical)) {
                    _driveTestState.value = DriveTestState(isRunning = false, googleAccount = email,
                        mainFolderId = apiResult.mainFolderId, systemFolderId = apiResult.systemFolderId,
                        testFileId = apiResult.testFileId, uploadSuccess = apiResult.uploadSuccess,
                        downloadSuccess = apiResult.downloadSuccess, contentIdentical = apiResult.contentIdentical,
                        isSuccess = false, affectedAction = apiResult.affectedAction, errorMessage = apiResult.errorMessage,
                        httpStatusCode = apiResult.httpStatusCode, isReAuthRequired = apiResult.isReAuthRequired, testRunTime = nowStr)
                    return@launch
                }
                var receiptTestRes = com.example.data.DriveReceiptTestResult(success = false, errorMessage = "Drive nicht initialisiert")
                val initResult = drivePersistenceRepository.initializeDriveStorage(token)
                if (initResult is com.example.data.DriveInitializationResult.SuccessLoadedExisting) {
                    receiptTestRes = drivePersistenceRepository.testDriveReceiptStorage(token, initResult.config)
                } else if (initResult is com.example.data.DriveInitializationResult.SuccessCreatedNew) {
                    receiptTestRes = drivePersistenceRepository.testDriveReceiptStorage(token, initResult.config)
                }

                ensureDriveSession(session)
                val initializationFailure = initResult as? com.example.data.DriveInitializationResult.Failure
                val basicSuccess = apiResult.uploadSuccess && apiResult.downloadSuccess && apiResult.contentIdentical && apiResult.testFileId.isNotBlank()
                val isSuccess = basicSuccess && receiptTestRes.success

                _driveTestState.value = DriveTestState(
                    isRunning = false,
                    googleAccount = email,
                    mainFolderId = apiResult.mainFolderId.ifEmpty { "Nicht gefunden" },
                    systemFolderId = apiResult.systemFolderId.ifEmpty { "Nicht gefunden" },
                    testFileId = apiResult.testFileId.ifEmpty { "Nicht erstellt" },
                    uploadSuccess = apiResult.uploadSuccess,
                    downloadSuccess = apiResult.downloadSuccess,
                    contentIdentical = apiResult.contentIdentical,
                    receiptTestSuccess = receiptTestRes.success,
                    testReceiptInternalId = receiptTestRes.testInternalId,
                    testReceiptMainDriveFileId = receiptTestRes.mainDriveFileId,
                    testReceiptMetadataFileId = receiptTestRes.metadataFileId,
                    testReceiptMetadataPath = receiptTestRes.metadataPath,
                    isSuccess = isSuccess,
                    affectedAction = if (!basicSuccess) apiResult.affectedAction else if (initializationFailure != null) "Drive-Initialisierung"
                        else if (!receiptTestRes.success) "Drive-Schreib-/Lesetest" else null,
                    errorMessage = apiResult.errorMessage ?: initializationFailure?.error ?: receiptTestRes.errorMessage,
                    httpStatusCode = apiResult.httpStatusCode
                        ?: (initializationFailure?.cause as? com.example.api.DriveAccessFailure)?.httpStatus,
                    isReAuthRequired = apiResult.isReAuthRequired,
                    testRunTime = nowStr
                )
            } catch (e: CancellationException) {
                _driveTestState.value = _driveTestState.value?.copy(isRunning = false)
                throw e
            } catch (e: Exception) {
                handleDriveFailure(e)
                val nowStr = SimpleDateFormat("dd.MM.yyyy, HH:mm 'Uhr'", Locale.GERMANY).format(Date())
                val failure = DriveConnectionFailure.from(e)
                _driveTestState.value = DriveTestState(
                    isRunning = false,
                    googleAccount = email,
                    mainFolderId = "Nicht gefunden",
                    systemFolderId = "Nicht gefunden",
                    testFileId = "Nicht erstellt",
                    uploadSuccess = false,
                    downloadSuccess = false,
                    contentIdentical = false,
                    isSuccess = false,
                    affectedAction = if (failure.requiresAuthorization) "Authentifizierung" else "Drive-Prüfung",
                    errorMessage = failure.message,
                    httpStatusCode = (e as? com.example.api.DriveAccessFailure)?.httpStatus,
                    isReAuthRequired = failure.requiresAuthorization,
                    testRunTime = nowStr
                )
            }
        }
    }

    fun setSyncStatus(status: String) {
        _driveSyncStatus.value = status
    }

    @Synchronized
    fun initializeDrivePersistence() {
        val email = _googleAccountEmail.value
        if (email.isNullOrEmpty() || !_isDriveConnected.value) {
            _driveSystemFolderStatus.value = "Nicht eingerichtet"
            return
        }

        val active = driveInitializationJob?.takeIf { !it.isCompleted } ?: driveSyncJob?.takeIf { !it.isCompleted }
        if (active != null) {
            val session = driveSession.get()
            // The failure flow may reach the UI before its producer job has completed.
            // Retain one explicit retry after a published failure; ordinary duplicates
            // and successful completion never schedule an additional initialization.
            if (!_driveSyncError.value.isNullOrBlank() && pendingDriveInitializationRetrySession != session) {
                pendingDriveInitializationRetrySession = session
                active.invokeOnCompletion {
                    synchronized(this@ReceiptViewModel) {
                        if (pendingDriveInitializationRetrySession == session) {
                            pendingDriveInitializationRetrySession = null
                            if (session == driveSession.get() && _isDriveConnected.value &&
                                !_driveSyncError.value.isNullOrBlank()) initializeDrivePersistence()
                        }
                    }
                }
            }
            return
        }
        val session = driveSession.get()
        driveInitializationJob = com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                _driveSyncStatus.value = "Initialisiere dauerhafte Datenstruktur..."
                val (token, result) = initializeDriveWithToken(email, session)
                ensureDriveSession(session)
                when (result) {
                    is com.example.data.DriveInitializationResult.SuccessCreatedNew -> {
                        _driveSystemFolderStatus.value = "Gefunden"
                        _driveSyncStatus.value = "Google-Drive-Grundstruktur erfolgreich erstellt."
                        _driveSyncError.value = null
                        // Reading/configuring Drive is not a completed backup.
                        sharedPrefs.edit().remove("drive_sync_error").apply()
                    }
                    is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> {
                        _driveSystemFolderStatus.value = "Gefunden"
                        drivePersistenceRepository.retireLegacyDriveDiagnostic()
                        val isLocalEmpty = repository.allReceipts.first().isEmpty()
                        if (isLocalEmpty) {
                            val preview = drivePersistenceRepository.checkDriveInventoryForRestore(token, result.config)
                            ensureDriveSession(session)
                            if (publishIncompleteDriveInventory(preview)) return@launch
                            if (preview.inventory.canRestore) {
                                _isRestoreRequired.value = true
                                _driveSyncStatus.value = "Google Drive Bestand gefunden (${preview.inventory.receiptCountInIndex} Belege). Wiederherstellung angeboten."
                            } else {
                                _driveSyncStatus.value = "Dauerhafte Datenstruktur verbunden."
                            }
                        } else {
                            _driveSyncStatus.value = "Dauerhafte Datenstruktur verbunden."
                        }
                        _driveSyncError.value = null
                        // Reading/configuring Drive is not a completed backup.
                        sharedPrefs.edit().remove("drive_sync_error").apply()
                    }
                    is com.example.data.DriveInitializationResult.Failure -> {
                        handleDriveFailure(result.cause ?: IllegalStateException(), session)
                        _driveSystemFolderStatus.value = "Prüfung fehlgeschlagen"
                    }
                }
            } catch (e: CancellationException) {
                if (session == driveSession.get()) {
                    _driveSyncStatus.value = "Drive-Initialisierung abgebrochen. Bitte erneut versuchen."
                    _driveSystemFolderStatus.value = "Prüfung ausstehend"
                }
                throw e
            } catch (e: Exception) {
                DiagnosticLog.w("ReceiptViewModel", "Drive initialization postponed")
                handleDriveFailure(e, session)
                if (session == driveSession.get()) _driveSystemFolderStatus.value = "Prüfung fehlgeschlagen"
            }
        }
        driveInitializationJob?.start()
    }

    /** Publish a failed inventory without treating an unreadable backup as an empty one. */
    private fun publishIncompleteDriveInventory(preview: com.example.data.DriveRestorePreviewResult): Boolean {
        _restorePreview.value = preview
        if (preview.success) return false
        _isRestoreRequired.value = true
        _driveSyncStatus.value = "Drive-Bestand nicht vollständig prüfbar. Wiederherstellung und Synchronisierung gesperrt."
        _driveSyncError.value = "Gesicherte Dateien oder Dateiverweise konnten nicht vollständig gelesen werden. Bitte Bestand prüfen und erneut versuchen."
        sharedPrefs.edit().putString("drive_sync_error", _driveSyncError.value).apply()
        return true
    }

    fun checkForDriveRestore() {
        val email = _googleAccountEmail.value ?: return
        val session = driveSession.get()
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                _driveSyncStatus.value = "Prüfe Google-Drive-Bestand für Wiederherstellung..."
                val (token, initResult) = initializeDriveWithToken(email, session)
                if (initResult is com.example.data.DriveInitializationResult.Failure) {
                    handleDriveFailure(initResult.cause ?: IllegalStateException(), session)
                    return@launch
                }
                if (initResult is com.example.data.DriveInitializationResult.SuccessLoadedExisting) {
                    val preview = drivePersistenceRepository.checkDriveInventoryForRestore(token, initResult.config)
                    ensureDriveSession(session)
                    if (publishIncompleteDriveInventory(preview)) return@launch
                    _driveSyncError.value = null
                    sharedPrefs.edit().remove("drive_sync_error").apply()
                    _isRestoreRequired.value = preview.inventory.canRestore
                    if (preview.inventory.canRestore) {
                        _driveSyncStatus.value = "Google Drive Bestand gefunden (${preview.inventory.receiptCountInIndex} Belege). Wiederherstellung bereit."
                    } else {
                        _driveSyncStatus.value = "Kein wiederherstellbarer Bestand in Google Drive gefunden."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error checking Drive inventory for restore")
                handleDriveFailure(e, session)
            }
        }
    }

    internal suspend fun exportOriginalDocuments(target: android.net.Uri, receiptIds: Set<Int>?, includeDocuments: Boolean): Int =
        com.example.data.UserDocumentExport(getApplication(), database).write(target, receiptIds, includeDocuments)

    internal fun offlineBackupServiceForUi() = com.example.data.OfflineBackupService(getApplication(), database)

    private val offlineBackupController by lazy {
        OfflineBackupController(getApplication(), database, viewModelScope,
            refreshAfterRestore = { refreshPreferencesAfterRestore() }).also { it.reload() }
    }

    internal fun offlineBackupControllerForUi() = offlineBackupController

    /** Returns a Drive target for the offline backup archive, or null when Drive is not usable. */
    internal suspend fun offlineBackupDriveTarget(expectedAccount: String): com.example.data.OfflineBackupArchiveEngine.Target? {
        val session = driveSession.get()
        val email = _googleAccountEmail.value ?: return null
        if (com.example.data.CloudArchivePlan.account(email) != expectedAccount) return null
        val target = offlineBackupArchiveTransport() ?: return null
        return object : com.example.data.OfflineBackupArchiveEngine.Target by target {
            override suspend fun publish(source: com.example.data.OfflineBackupArchiveEngine.Prepared,
                generation: com.example.data.OfflineBackupKeyEnvelope.Generation,
                progress: (com.example.data.OfflineBackupArchiveEngine.Stage) -> Unit): com.example.data.OfflineBackupArchiveEngine.Published {
                ensureDriveSession(session)
                return target.publish(source, generation, progress)
            }
        }
    }

    internal suspend fun offlineBackupDriveArchives(): List<com.example.api.DriveBackupArchiveTransport.RemoteArchive> {
        val target = offlineBackupArchiveTransport() ?: return emptyList()
        return target.listCompleted()
    }

    internal suspend fun downloadOfflineBackupDriveArchive(
        archive: com.example.api.DriveBackupArchiveTransport.RemoteArchive, destination: java.io.File
    ): java.io.File {
        val target = offlineBackupArchiveTransport()
            ?: throw IllegalStateException("Google Drive ist nicht verbunden.")
        return target.downloadForRestore(archive, destination)
    }

    private suspend fun offlineBackupArchiveTransport(): com.example.api.DriveBackupArchiveTransport? {
        val session = driveSession.get()
        val email = _googleAccountEmail.value?.takeIf(String::isNotBlank) ?: return null
        if (!_isDriveConnected.value) return null
        ensureDriveSession(session)
        val token = getValidToken(email)
        val folder = GoogleDriveClient.findAppDataFolder(token) ?: return null
        ensureDriveSession(session)
        return com.example.api.DriveBackupArchiveTransport(getApplication(), token, folder.id)
    }

    internal suspend fun refreshPreferencesAfterRestore() {
        val application = getApplication<Application>()
        renovationStore.refresh()
        _selectedPropertyId.value = sharedPrefs.getString("selected_property_id", "").orEmpty()
        val restoredProperties = database.propertyDao().getAllProperties()
        val selected = restoredProperties.firstOrNull { it.propertyId == _selectedPropertyId.value }
            ?: restoredProperties.firstOrNull()
        _wohneinheitenStatus.value = if (selected != null) getWohneinheitenForProperty(selected) else getWohneinheitenFromPrefs()
        _learnedRules.value = drivePersistenceRepository.getLearnedRulesFromPrefs().sortedByDescending { it.count }
        _activeDatevProfile.value = com.example.util.DatevProfileService.getActiveProfile(application)
        _aiProviderState.value = AiProviderSettings.loadState(application)
        _autoDriveBackup.value = sharedPrefs.getBoolean("auto_backup", true)
        _logbookDrafts.value = logbookDraftPrefs.all.mapNotNull { (key, value) ->
            (value as? String)?.let { key to it }
        }.toMap()
    }

    fun performFullRestoreConfirmation(mode: com.example.data.RestoreMode = com.example.data.RestoreMode.MERGE) {
        val email = _googleAccountEmail.value ?: return
        val preview = _restorePreview.value
        if (preview != null && (!preview.success || !preview.inventory.canRestore)) {
            _driveSyncStatus.value = "Wiederherstellung gesperrt. Bitte Google-Drive-Bestand erneut prüfen."
            return
        }
        val session = driveSession.get()
        _isRestoring.value = true
        _driveSyncStatus.value = "Wiederherstellung aus Google Drive läuft..."
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val (token, initResult) = initializeDriveWithToken(email, session)
                if (initResult is com.example.data.DriveInitializationResult.Failure) {
                    handleDriveFailure(initResult.cause ?: IllegalStateException(), session)
                    return@launch
                }
                if (initResult is com.example.data.DriveInitializationResult.SuccessLoadedExisting) {
                    var supplementalPayload: org.json.JSONObject? = null
                    var supplementalUnavailableOriginals = emptySet<String>()
                    var documentsBeforeCore = emptyMap<String, com.example.data.ManagedDocument>()
                    val outcome = com.example.data.FullRestoreCoordinator.execute(
                        preflight = {
                            supplementalPayload = com.example.data.SupplementalDriveBackup.loadValidatedPayload(token, initResult.config.systemFolderId) {
                                supplementalUnavailableOriginals = it
                            }
                            documentsBeforeCore = repository.getAllManagedDocuments().associateBy { it.documentId }
                            if (mode == com.example.data.RestoreMode.REPLACE_FULL) {
                                com.example.data.SupplementalDriveBackup.validateFullRestoreCoverage(getApplication(), database, supplementalPayload)
                            }
                        },
                        coreRestore = { drivePersistenceRepository.executeFullDriveRestore(token, initResult.config, mode) },
                        supplementalRestore = {
                            supplementalPayload?.let { payload ->
                                com.example.data.SupplementalDriveBackup.restorePayload(
                                    getApplication(), database, payload,
                                    replaceManagedDocuments = mode == com.example.data.RestoreMode.REPLACE_FULL,
                                    restoreMode = mode, localDocumentsBeforeCore = documentsBeforeCore)
                            }
                            com.example.data.SupplementalDriveBackup.Result(true, "Zusatzdaten wiederhergestellt")
                        },
                        onPhase = { phase ->
                            drivePersistenceRepository.updateLatestRestorePhase(phase)
                            _driveSyncStatus.value = "Wiederherstellung: ${phase.name}"
                        }
                    )
                    val supplementalWarnings = if (supplementalUnavailableOriginals.isEmpty()) emptyList() else listOf(
                        "${supplementalUnavailableOriginals.size} Originaldatei(en) aus Zusatzdaten nicht erreichbar (HTTP 404). Alle Dateiverweise bleiben erhalten.")
                    val report = outcome.coreReport.copy(
                        errorCount = outcome.coreReport.errorCount + supplementalWarnings.size,
                        errors = outcome.coreReport.errors + supplementalWarnings)
                    _restoreReport.value = if (outcome.isSuccess || !report.isSuccess) report else report.copy(
                        isSuccess = false,
                        errorCount = report.errorCount + 1,
                        errors = report.errors + outcome.message
                    )
                    _isRestoring.value = false
                    _isRestoreRequired.value = !outcome.isSuccess
                    if (report.isSuccess) {
                        refreshPreferencesAfterRestore()
                    }
                    _driveSyncStatus.value = if (outcome.isSuccess) {
                        if (report.errorCount > 0) "Belegdaten wiederhergestellt. Bitte Hinweise im Wiederherstellungsbericht beachten."
                        else "Wiederherstellung erfolgreich! ${report.receiptsRestored} Belege sowie Miet- und Darlehensdaten geladen."
                    } else {
                        outcome.message
                    }
                } else {
                    _isRestoring.value = false
                    _driveSyncStatus.value = "Wiederherstellung abgebrochen: Keine Drive-Konfiguration."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _isRestoring.value = false
                DiagnosticLog.e("ReceiptViewModel", "Error during full restore confirmation")
                handleDriveFailure(e, session)
            } finally {
                if (session == driveSession.get()) _isRestoring.value = false
            }
        }
    }

    fun runRestoreDryRun() {
        val email = _googleAccountEmail.value ?: return
        val session = driveSession.get()
        _isRestoring.value = true
        _driveSyncStatus.value = "Führe Restore-Test (Dry Run) durch..."
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val (token, initResult) = initializeDriveWithToken(email, session)
                if (initResult is com.example.data.DriveInitializationResult.Failure) {
                    handleDriveFailure(initResult.cause ?: IllegalStateException(), session)
                    return@launch
                }
                if (initResult is com.example.data.DriveInitializationResult.SuccessLoadedExisting) {
                    val report = drivePersistenceRepository.runFullRestoreEndToEndTest(token, initResult.config)
                    _restoreReport.value = report
                    _isRestoring.value = false
                    _driveSyncStatus.value = "Restore-Test abgeschlossen: ${report.receiptsRestored} Belege geprüft."
                } else {
                    _isRestoring.value = false
                    _driveSyncStatus.value = "Restore-Test abgebrochen: Keine Drive-Konfiguration."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _isRestoring.value = false
                DiagnosticLog.e("ReceiptViewModel", "Error during restore dry run")
                handleDriveFailure(e, session)
            } finally {
                if (session == driveSession.get()) _isRestoring.value = false
            }
        }
    }

    fun dismissRestoreDialog() {
        _isRestoreRequired.value = false
    }

    fun clearRestoreReport() {
        _restoreReport.value = null
    }

    private val _documentDownloadStatus = MutableStateFlow<Map<Int, DocumentDownloadStatus>>(emptyMap())
    val documentDownloadStatus: StateFlow<Map<Int, DocumentDownloadStatus>> = _documentDownloadStatus.asStateFlow()

    fun checkDocumentStatus(receipt: Receipt) {
        val currentStatus = _documentDownloadStatus.value[receipt.id]
        if (currentStatus?.state == DocumentState.DOWNLOADING || currentStatus?.state == DocumentState.AVAILABLE) {
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.CHECKING))
            
            val paths = if (receipt.imageUrl.isNotEmpty()) com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl) else emptyList()
            val filesExist = paths.isNotEmpty() && paths.all { path -> 
                val f = java.io.File(path)
                val exists = f.exists()
                val canRead = f.canRead()
                val length = f.length()
                DiagnosticLog.d("ReceiptViewModel", "File check - path")
                exists && length > 0 
            }

            DiagnosticLog.d("ReceiptViewModel", "--- Beleg Prüfprotokoll")

            if (filesExist) {
                val mime = receipt.originalMimeType ?: ""
                if (mime.contains("text/plain", ignoreCase = true)) {
                    _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.UNSUPPORTED, receipt.imageUrl, "Testdokument – keine Bildvorschau verfügbar"))
                } else {
                    _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.AVAILABLE, receipt.imageUrl))
                }
            } else if (!receipt.driveFileId.isNullOrEmpty()) {
                _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.DOWNLOAD_REQUIRED))
                downloadReceiptDocument(receipt)
            } else {
                _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.ERROR, null, "Keine lokale Datei und keine Drive-ID vorhanden."))
            }
        }
    }

    internal suspend fun separateReceiptOriginals(shown: List<Receipt>, selected: Map<Int, android.net.Uri>) =
        withContext(Dispatchers.IO) {
            require(shown.size == 2 && shown.map { it.id }.distinct().size == 2)
            driveMutationGate.withLock {
                val token = getValidToken(requireNotNull(_googleAccountEmail.value) { "Drive-Anmeldung erforderlich." })
                val old = shown.first().internalId
                val coordinator = com.example.data.OfflineBackupCoordinator.shared
                coordinator.beginMaintenance().use { lease -> lease.suspending {
                    check(!coordinator.restorePending.value) { "Bitte zuerst die laufende Wiederherstellung abschließen." }
                    require(database.receiptDao().getRowsByInternalId(old).toSet() == shown.toSet()) { "Belege wurden verändert." }
                    require(!renovationStore.hasReceiptRelation(old)) { "Eine Maßnahmenzuordnung hat nur die gemeinsame ID. Einzelprüfung erforderlich." }
                    val config = drivePersistenceRepository.getExistingDriveAppConfigReadOnly(token)
                        ?: error("Die bestehende Drive-Konfiguration ist nicht lesbar.")
                    val index = drivePersistenceRepository.getReceiptIndexFromDrive(token, config)
                    val entry = index.singleOrNull { it.internalId == old } ?: error("Drive-Index nicht eindeutig.")
                    require(entry.syncStatus != "DELETED" && entry.metadataFileId.isNotBlank() && entry.mainDriveFileId.isNotBlank() &&
                        index.none { it.internalId != old && (it.metadataFileId == entry.metadataFileId || it.mainDriveFileId == entry.mainDriveFileId) })
                    val snapshot = GoogleDriveClient.downloadSyncJsonSnapshot(token, entry.metadataFileId)
                    val remote = drivePersistenceRepository.parsePersistedReceipt(snapshot.read.json)
                    require(snapshot.read.unavailableOriginalIds.isEmpty() && remote.internalId == old && remote.driveFileId == entry.mainDriveFileId &&
                        remote.documents.all { it.driveFileId == entry.mainDriveFileId } &&
                        remote.originalDocuments.all { it.driveFileId == entry.mainDriveFileId }) {
                        "Drive enthält weitere oder abweichende Originalzuordnungen. Einzelprüfung erforderlich."
                    }
                    val ids = (listOf(entry.mainDriveFileId) + shown.mapNotNull { it.driveFileId } + database.receiptDocumentDao().getDocumentsForReceipt(old).map { it.driveFileId } +
                        database.managedDocumentDao().getAllByReceiptId(old).mapNotNull { it.driveFileId }).filter(String::isNotBlank).distinct()
                    val fingerprints = ids.associateWith { GoogleDriveClient.getOriginalFingerprintChecked(token, it) }
                    val hashes = fingerprints.mapValues { (_, fp) ->
                        require(fp.size > 0 && fp.sha256.matches(Regex("[0-9a-f]{64}"))) { "Ein Drive-Original hat keinen prüfbaren Inhaltsnachweis." }
                        fp.sha256
                    }
                    val storage = com.example.data.ReceiptOriginalStorage(getApplication())
                    val copies = mutableListOf<java.io.File>()
                    var committed = false
                    try {
                        val files = shown.associate { row ->
                            val path = com.example.data.ReceiptOriginalChain.paths(row.imageUrl).singleOrNull()
                            val parsed = path?.let(android.net.Uri::parse)
                            val local = selected[row.id] ?: when {
                                parsed?.scheme == "content" -> parsed
                                parsed?.scheme == "file" && File(parsed.path.orEmpty()).isFile -> parsed
                                !path.isNullOrBlank() && File(path).isAbsolute && File(path).isFile -> android.net.Uri.fromFile(File(path))
                                else -> null
                            }
                            val file = if (local != null) com.example.data.LocalOriginalPath.resolve(
                                getApplication(), storage.importOriginal(local).localUri) else {
                                val sourceId = if (remote.receiptId == row.id) entry.mainDriveFileId else row.driveFileId
                                val fp = fingerprints[sourceId]
                                require(fp != null && fp.size in 1L..32L * 1024 * 1024) { "Bitte das Original für Datensatz ${row.id} auswählen." }
                                val bytes = GoogleDriveClient.downloadFileBytesChecked(token, fp.fileId)
                                require(bytes.size.toLong() == fp.size && com.example.data.StableDocumentIdentity.sha256(bytes) == fp.sha256) {
                                    "Drive-Original während der Prüfung verändert. Bitte erneut öffnen."
                                }
                                storage.storeDownloadedVersion(bytes, row.storedFilename ?: "original")
                            }
                            copies += file
                            require(com.example.util.DatevOriginalAttachmentPolicy.detect(file) != null) { "Originalformat nicht unterstützt." }
                            row.id to file
                        }
                        val localHashes = files.mapValues { com.example.data.ReceiptIdentityRepair.hash(it.value) }
                        val keeper = shown.singleOrNull { localHashes[it.id] == hashes.getValue(entry.mainDriveFileId) }
                        require(keeper != null && keeper.driveMetadataFileId == entry.metadataFileId &&
                            (remote.receiptId == null || remote.receiptId <= 0 || keeper.id == remote.receiptId)) {
                            "Das Original aus dem Drive-Index passt nicht eindeutig zum ausgewählten Datensatz."
                        }
                        val other = shown.single { it.id != keeper.id }
                        require(other.driveMetadataFileId.isNullOrBlank() || other.driveMetadataFileId == entry.metadataFileId) {
                            "Der zweite Beleg besitzt eigene Drive-Metadaten. Beide Cloud-Zuordnungen müssen einzeln geprüft werden."
                        }
                        val first = files.getValue(keeper.id)
                        val second = files.getValue(other.id)
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        withContext(kotlinx.coroutines.NonCancellable) {
                            com.example.data.ReceiptIdentityRepair.apply(database, keeper, other, first, second,
                                localHashes.getValue(keeper.id), localHashes.getValue(other.id), hashes, entry.mainDriveFileId)
                            committed = true
                        }
                    } finally { if (!committed) copies.forEach { it.delete() } }
                    _documentDownloadStatus.value = _documentDownloadStatus.value - shown.map { it.id }.toSet()
                } }
            }
        }

    fun forceDocumentDownload(receipt: Receipt) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                // Keep previous versions until all remote originals have passed validation.
                _documentDownloadStatus.value = _documentDownloadStatus.value.toMutableMap().apply { remove(receipt.id) }
                downloadReceiptDocument(receipt, forceRemote = true)
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error in forceDocumentDownload")
            }
        }
    }

    fun diagnoseAndFixAllReceipts() {
        val email = _googleAccountEmail.value
        if (email.isNullOrEmpty()) {
            DiagnosticLog.e("ReceiptViewModel", "Diagnose failed: No account email")
            return
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val token = getValidToken(email)
                val receipts = repository.getAllReceiptsList()
                var validCount = 0
                var invalidCount = 0
                for (receipt in receipts) {
                    DiagnosticLog.d("ReceiptViewModel", "=== DIAGNOSE START")
                    DiagnosticLog.d("ReceiptViewModel", "internalId")
                    
                    var mainFileJsonInfo: String? = null
                    if (!receipt.driveFileId.isNullOrEmpty()) {
                        val driveFileBytes = com.example.api.GoogleDriveClient.downloadFileBytes(token, receipt.driveFileId!!)
                        if (driveFileBytes != null) {
                            val header = driveFileBytes.take(16).toByteArray()
                            val hex = header.joinToString(" ") { b -> "%02X".format(b) }
                            DiagnosticLog.d("ReceiptViewModel", "MainDriveFile Header (16 bytes)")
                            DiagnosticLog.d("ReceiptViewModel", "MainDriveFile Size")
                            
                            var detectedFormat = "Unknown"
                            if (header.size >= 4 && header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
                                detectedFormat = "PDF"
                            } else if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
                                detectedFormat = "JPEG"
                            } else if (header.size >= 8 && header.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
                                detectedFormat = "PNG"
                            } else if (header.size >= 12 && header.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
                                detectedFormat = "WEBP"
                            } else if (header.size >= 1 && header[0] == 0x7B.toByte()) {
                                detectedFormat = "JSON"
                                mainFileJsonInfo = String(driveFileBytes.take(200).toByteArray())
                            }
                            DiagnosticLog.d("ReceiptViewModel", "MainDriveFile Detected Format")
                            
                            if (detectedFormat == "JSON") {
                                DiagnosticLog.d("ReceiptViewModel", "Content snippet")
                                invalidCount++
                                
                                // Fix it! Search for the real original file.
                                val query = "'${receipt.driveFolderId}' in parents and trashed = false"
                                val files = com.example.api.GoogleDriveClient.searchFiles(token, query)
                                DiagnosticLog.d("ReceiptViewModel", "Found")
                                
                                var realOriginalFileId: String? = null
                                var realOriginalSize: Long = 0
                                var realFormat = ""
                                
                                for (f in files) {
                                    if (f.id == receipt.driveFileId || f.id == receipt.driveMetadataFileId) continue
                                    
                                    val candidateBytes = com.example.api.GoogleDriveClient.downloadFileBytes(token, f.id)
                                    if (candidateBytes != null && candidateBytes.isNotEmpty()) {
                                        val candHeader = candidateBytes.take(16).toByteArray()
                                        if (candHeader.size >= 4 && candHeader.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
                                            realOriginalFileId = f.id
                                            realOriginalSize = candidateBytes.size.toLong()
                                            realFormat = "PDF"
                                            break
                                        } else if (candHeader.size >= 3 && candHeader[0] == 0xFF.toByte() && candHeader[1] == 0xD8.toByte() && candHeader[2] == 0xFF.toByte()) {
                                            realOriginalFileId = f.id
                                            realOriginalSize = candidateBytes.size.toLong()
                                            realFormat = "JPEG"
                                            break
                                        }
                                        // Add PNG/WEBP if needed
                                    }
                                }
                                
                                if (realOriginalFileId != null) {
                                    DiagnosticLog.d("ReceiptViewModel", "FOUND REAL ORIGINAL! ID")
                                    val newMime = if (realFormat == "PDF") "application/pdf" else "image/jpeg"
                                    
                                    /* 
                                    // Update locally temporarily disabled for read-only diagnosis
                                    val updated = receipt.copy(
                                        driveFileId = realOriginalFileId,
                                        originalMimeType = newMime,
                                        fileSizeBytes = realOriginalSize,
                                        storedFilename = receipt.storedFilename?.replace(".txt", ".${realFormat.lowercase()}")?.replace(".json", ".${realFormat.lowercase()}") ?: "Beleg.${realFormat.lowercase()}"
                                    )
                                    repository.insert(updated)
                                    
                                    // Also update index in drive if needed (skipping for now to avoid side effects, but should ideally update index)
                                    
                                    DiagnosticLog.d("ReceiptViewModel", "Re-triggering download with new ID.")
                                    forceDocumentDownload(updated)
                                    */
                                } else {
                                    DiagnosticLog.d("ReceiptViewModel", "NO REAL ORIGINAL FOUND IN FOLDER.")
                                }
                            } else {
                                validCount++
                            }
                        }
                    }
                    DiagnosticLog.d("ReceiptViewModel", "=== DIAGNOSE END ===")
                }
                DiagnosticLog.d("ReceiptViewModel", "TOTAL DIAGNOSE RESULTS")
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Diagnose error")
            }
        }
    }

    fun downloadReceiptDocument(receipt: Receipt, forceRemote: Boolean = false) {
        val email = _googleAccountEmail.value
        if (email.isNullOrEmpty()) {
            _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.ERROR, null, "Nicht an Google Drive angemeldet."))
            return
        }
        
        _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.DOWNLOADING))
        
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val startTime = System.currentTimeMillis()
            DiagnosticLog.d("ReceiptViewModel", "Start Drive-Download für Beleg")
            try {
                kotlinx.coroutines.withTimeout(30000L) {
                    val token = getValidToken(email)
                    _driveSyncStatus.value = "Lade Dokument für Beleg '${receipt.displayId}' herunter..."
                    
                    val localPath = drivePersistenceRepository.downloadDocumentOnDemand(token, receipt, forceRemote = forceRemote)
                    
                    val endTime = System.currentTimeMillis()
                    val targetFile = java.io.File(localPath)
                    DiagnosticLog.d("ReceiptViewModel", "--- Beleg Downloadprotokoll")

                    val mime = receipt.originalMimeType ?: ""
                    if (mime.contains("text/plain", ignoreCase = true)) {
                        _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.UNSUPPORTED, localPath, "Testdokument – keine Bildvorschau verfügbar"))
                    } else {
                        _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.AVAILABLE, localPath))
                    }
                    _driveSyncStatus.value = "Dokument geladen."
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                DiagnosticLog.e("ReceiptViewModel", "Timeout downloading document")
                _driveSyncStatus.value = "Zeitüberschreitung beim Laden."
                _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.ERROR, null, "Zeitüberschreitung (30s) beim Download."))
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error downloading document")
                _driveSyncStatus.value = "Fehler beim Laden: ${e.message}"
                _documentDownloadStatus.value = _documentDownloadStatus.value + (receipt.id to DocumentDownloadStatus(DocumentState.ERROR, null, "Download fehlgeschlagen: ${e.message}"))
            }
        }
    }

    private fun ensureDriveSession(session: Long) {
        if (session != driveSession.get()) throw CancellationException("Drive account changed")
    }

    @Synchronized
    private fun handleDriveFailure(error: Throwable, session: Long = driveSession.get()) {
        ensureDriveSession(session)
        val failure = DriveConnectionFailure.from(error)
        // Retain the saved account and all local data, including on reauthorization.
        if (failure.requiresAuthorization) {
            _isDriveConnected.value = false
            sharedPrefs.edit().putBoolean("drive_reauthorization_required", true).apply()
        }
        _driveSyncStatus.value = when {
            failure.requiresAuthorization -> "Google-Autorisierung erforderlich"
            failure.kind == com.example.data.DriveFailureKind.CONSENT -> "Google-Freigabe erforderlich"
            else -> "Drive-Synchronisierung fehlgeschlagen – erneut versuchen"
        }
        _driveSyncError.value = failure.message
        sharedPrefs.edit().putString("drive_sync_error", failure.message).apply()
    }

    private fun getValidToken(email: String): String {
        val session = driveSession.get()
        if (email != _googleAccountEmail.value) throw CancellationException("Drive account changed")
        val manualToken = sharedPrefs.getString("access_token", null)
        if (!manualToken.isNullOrEmpty()) {
            val expiresAt = sharedPrefs.getLong("access_token_expires_at", Long.MAX_VALUE)
            if (System.currentTimeMillis() >= expiresAt) {
                val failure = DriveAuthorizationRequired()
                handleDriveFailure(failure, session)
                throw failure
            }
            ensureDriveSession(session)
            return manualToken
        }
        try {
            val token = com.google.android.gms.auth.GoogleAuthUtil.getToken(
                getApplication(), email, "oauth2:https://www.googleapis.com/auth/drive.file")
            ensureDriveSession(session)
            consentAutomaticRetrySession = null
            return token
        } catch (e: com.google.android.gms.auth.UserRecoverableAuthException) {
            val resolution = e.intent ?: throw DriveAuthorizationRequired()
            requestDriveConsent(resolution, session)
            throw com.example.data.DriveConsentRequired()
        } catch (e: com.google.android.gms.auth.GoogleAuthException) {
            val failure = DriveAuthorizationRequired()
            handleDriveFailure(failure, session)
            throw failure
        }
        // IO/timeout and cancellation propagate unchanged; they are not login errors.
    }

    private suspend fun initializeDriveWithToken(email: String, session: Long, forSync: Boolean = false): Pair<String, com.example.data.DriveInitializationResult> {
        ensureDriveSession(session)
        var token = getValidToken(email)
        ensureDriveSession(session)
        var result = GoogleDriveClient.withCreateRecovery(getApplication()) {
            if (forSync) drivePersistenceRepository.initializeDriveStorageForSync(token) else drivePersistenceRepository.initializeDriveStorage(token)
        }
        ensureDriveSession(session)
        val failure = result as? com.example.data.DriveInitializationResult.Failure
        if (failure?.cause?.let { it is com.example.api.DriveAccessFailure && it.httpStatus == 401 } == true &&
            sharedPrefs.getString("access_token", null).isNullOrEmpty()) {
            // Play Services caches access tokens. Invalidate a rejected token and retry once.
            com.google.android.gms.auth.GoogleAuthUtil.clearToken(getApplication(), token)
            token = getValidToken(email)
            ensureDriveSession(session)
            result = GoogleDriveClient.withCreateRecovery(getApplication()) {
                if (forSync) drivePersistenceRepository.initializeDriveStorageForSync(token) else drivePersistenceRepository.initializeDriveStorage(token)
            }
            ensureDriveSession(session)
            val rejectedAgain = (result as? com.example.data.DriveInitializationResult.Failure)?.cause
            if (rejectedAgain is com.example.api.DriveAccessFailure && rejectedAgain.httpStatus == 401) {
                throw DriveAuthorizationRequired()
            }
        }
        return token to result
    }

    private suspend fun handleDriveOperationFailure(error: Throwable, email: String, session: Long) {
        ensureDriveSession(session)
        if (error is com.example.api.DriveAccessFailure && error.httpStatus == 401 &&
            sharedPrefs.getString("access_token", null).isNullOrEmpty()) {
            // A token can expire during a long sync. Renew and validate it before offering login.
            // Do not replay a partly completed transfer automatically.
            try {
                val result = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.AUTH_RENEWAL,
                    outcome = { result: com.example.data.DriveInitializationResult -> if (result is com.example.data.DriveInitializationResult.Failure)
                        com.example.api.DriveSyncOutcome.FAILED else com.example.api.DriveSyncOutcome.SUCCESS }) {
                    val token = getValidToken(email)
                    com.google.android.gms.auth.GoogleAuthUtil.clearToken(getApplication(), token)
                    val renewed = getValidToken(email)
                    drivePersistenceRepository.initializeDriveStorageForSync(renewed)
                }
                ensureDriveSession(session)
                if (result is com.example.data.DriveInitializationResult.Failure) {
                    handleDriveFailure(result.cause ?: IllegalStateException(), session)
                } else {
                    _driveSyncStatus.value = "Google-Zugangstoken erneuert. Bitte erneut synchronisieren."
                    _driveSyncError.value = "Die laufende Übertragung wurde unterbrochen. Bitte Synchronisierung erneut starten; lokale Daten bleiben erhalten."
                    sharedPrefs.edit().putString("drive_sync_error", _driveSyncError.value).apply()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleDriveFailure(e, session)
            }
        } else {
            handleDriveFailure(error, session)
        }
    }

    fun toggleAutoBackup(enabled: Boolean) {
        sharedPrefs.edit().putBoolean("auto_backup", enabled).apply()
        _autoDriveBackup.value = enabled
    }

    /** Recheck persisted state when queued automatic work actually starts. */
    fun syncAllToDriveAutomatically() {
        if (!sharedPrefs.getBoolean("auto_backup", true)) return
        syncAllToDrive()
    }

    @Synchronized
    fun syncAllToDrive() {
        val email = _googleAccountEmail.value ?: return
        if (!_isDriveConnected.value) {
            _driveSyncStatus.value = "Google-Anmeldung erforderlich"
            return
        }
        if (driveSyncJob?.isCompleted == false) return
        val session = driveSession.get()
        val initialization = driveInitializationJob
        _isDriveSyncing.value = true
        _driveSyncStatus.value = "Synchronisiere mit Google Drive..."
        driveSyncJob = com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO, start = CoroutineStart.LAZY) {
            var persistedReportKey: Triple<Int, com.example.api.DriveSyncOutcome, Int>? = null
            val recorder = com.example.api.DriveSyncRecorder(onUpdate = { report ->
                if (session == driveSession.get()) {
                    _driveSyncReport.value = report
                    // Persist phase boundaries, every eight receipts, and the final result.
                    // Duration ticks and nested per-receipt checks update only live state.
                    val key = Triple(report.steps.lastOrNull { it.internalReceiptId == null }?.phase?.ordinal ?: -1,
                        report.outcome, report.receiptsProcessed / 8 + report.documents.processed / 8)
                    if (key != persistedReportKey) {
                        sharedPrefs.edit().putString("drive_sync_report", report.toJson()).apply()
                        persistedReportKey = key
                    }
                }
            })
            var finalOutcome = com.example.api.DriveSyncOutcome.FAILED
            val clock = launch { while (true) { kotlinx.coroutines.delay(1000); recorder.tick() } }
            try {
                driveMutationGate.withLock {
                com.example.api.DriveSyncTrace.run(recorder) sync@{
                initialization?.join()
                ensureDriveSession(session)
                if (!_isDriveConnected.value) return@sync
                recorder.total(repository.allReceipts.first().size)
                recorder.documentsTotal(repository.getAllManagedDocuments().count { it.receiptInternalId.isNullOrBlank() })
                _driveSyncStatus.value = "Synchronisiere mit Google Drive..."
                val (token, initResult) = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.INITIALIZATION,
                    outcome = { pair: Pair<String, com.example.data.DriveInitializationResult> ->
                        if (pair.second is com.example.data.DriveInitializationResult.Failure) com.example.api.DriveSyncOutcome.FAILED
                        else com.example.api.DriveSyncOutcome.SUCCESS }) { initializeDriveWithToken(email, session, forSync = true) }
                val config = when (initResult) {
                    is com.example.data.DriveInitializationResult.SuccessCreatedNew -> {
                        _driveSystemFolderStatus.value = "Gefunden"
                        initResult.config
                    }
                    is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> {
                        _driveSystemFolderStatus.value = "Gefunden"
                        if (initResult.restoredStammdaten) {
                            _wohneinheitenStatus.value = getWohneinheitenFromPrefs()
                            loadLearnedRules()
                        }
                        initResult.config
                    }
                    is com.example.data.DriveInitializationResult.Failure -> {
                        handleDriveFailure(initResult.cause ?: IllegalStateException(), session)
                        _driveSystemFolderStatus.value = "Prüfung fehlgeschlagen"
                        _isDriveSyncing.value = false
                        return@sync
                    }
                }

                // A synthetic legacy test row must never make an empty profile look restored.
                drivePersistenceRepository.retireLegacyDriveDiagnostic()
                val list = repository.allReceipts.first()
                recorder.total(list.size)
                val isLocalEmpty = list.isEmpty()
                if ((isLocalEmpty || _restorePreview.value?.success == false) &&
                    initResult is com.example.data.DriveInitializationResult.SuccessLoadedExisting) {
                    val preview = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.INVENTORY,
                        outcome = { result: com.example.data.DriveRestorePreviewResult -> if (result.success) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.BLOCKED }) {
                        drivePersistenceRepository.checkDriveInventoryForRestore(token, initResult.config) }
                    ensureDriveSession(session)
                    if (publishIncompleteDriveInventory(preview)) return@sync
                    if (isLocalEmpty && preview.inventory.canRestore) {
                        _restorePreview.value = preview
                        _isRestoreRequired.value = true
                        _isDriveSyncing.value = false
                        _driveSyncStatus.value = "Abgebrochen: Lokaler Bestand ist leer, aber Google Drive enthält ${preview.inventory.receiptCountInIndex} Belege. Bitte zuerst Wiederherstellung ausführen."
                        return@sync
                    }
                }

                var csvSuccess = false
                var successCount = 0
                var documentSuccessCount = 0
                var standaloneDocumentCount = 0
                val complete = GoogleDriveClient.withCreateRecovery(getApplication()) { GoogleDriveClient.withSyncReadProof(token) {
                com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.INVENTORY) {
                    drivePersistenceRepository.validateSynchronizationInventory(token, config, list)
                }
                csvSuccess = measuredDriveSyncStep(com.example.api.DriveSyncPhase.LEDGER) { GoogleDriveClient.uploadLedgerCsv(token, config.rootFolderId, list) }
                check(csvSuccess) { "Hauptbuch-Sicherung nicht abgeschlossen" }
                val documentStructureSuccess = measuredDriveSyncStep(com.example.api.DriveSyncPhase.FOLDERS) { drivePersistenceRepository.ensurePropertyDocumentStructure(token, config) }
                check(documentStructureSuccess) { "Ordnerprüfung nicht abgeschlossen" }
                
                // 3. Upload Wohneinheiten CSV
                val unitsSuccess = measuredDriveSyncStep(com.example.api.DriveSyncPhase.UNITS) { GoogleDriveClient.uploadWohneinheitenCsv(token, config.rootFolderId, _wohneinheitenStatus.value) }
                check(unitsSuccess) { "Wohneinheiten-Sicherung nicht abgeschlossen" }

                // 4. Update JSON files in _BelegApp-Daten to ensure latest changes are saved
                val backupSuccess = measuredDriveSyncStep(com.example.api.DriveSyncPhase.MASTER_DATA) { drivePersistenceRepository.saveStammdatenToDrive(token, config) }
                check(backupSuccess) { "Stammdaten-Sicherung nicht abgeschlossen" }

                // 5. Upload each receipt
                for (receipt in list) {
                    val success = measuredDriveAsset(recorder, receipt.internalId, document = false) {
                        drivePersistenceRepository.syncReceiptToDrive(token, config, receipt)
                    }
                    if (success) successCount++
                    else error("Belegsicherung unterbrochen; verbleibende Belege wurden nicht versucht")
                }
                val standaloneDocuments = repository.getAllManagedDocuments().filter { it.receiptInternalId.isNullOrBlank() }
                standaloneDocumentCount = standaloneDocuments.size
                recorder.documentsTotal(standaloneDocumentCount)
                for (document in standaloneDocuments) {
                    if (measuredDriveAsset(recorder, document.documentId, document = true) { drivePersistenceRepository.syncManagedDocumentToDrive(token, config, document.documentId) }) documentSuccessCount++
                    else error("Dokumentsicherung unterbrochen")
                }
                val documentIndexSuccess = measuredDriveSyncStep(com.example.api.DriveSyncPhase.DOCUMENT_INDEX) { drivePersistenceRepository.updateManagedDocumentIndex(token, config) }
                val supplementalBackup = com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.SUPPLEMENTAL,
                    outcome = { result: com.example.data.SupplementalDriveBackup.Result -> if(result.success) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }) {
                    com.example.data.SupplementalDriveBackup.backup(getApplication(), database, token, config.systemFolderId)
                }

                val allBackupsComplete = csvSuccess && unitsSuccess && backupSuccess && supplementalBackup.success && documentStructureSuccess && documentIndexSuccess &&
                    successCount == list.size && documentSuccessCount == standaloneDocumentCount
                if (allBackupsComplete) drivePersistenceRepository.acknowledgeOriginalBackupChanges(token, config)
                allBackupsComplete
                } }
                ensureDriveSession(session)
                if (complete) {
                    com.example.api.DriveSyncTrace.step(com.example.api.DriveSyncPhase.COMPLETION) {
                        val current = repository.allReceipts.first().associate { it.id to it.driveAuthoredState() }
                        if (current != list.associate { it.id to it.driveAuthoredState() })
                            throw com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.HTTP, 412)
                    }
                    finalOutcome = com.example.api.DriveSyncOutcome.SUCCESS
                    _driveSyncStatus.value = "Erfolgreich! Hauptbuch, Wohneinheiten, Stammdaten, $successCount Belege und $documentSuccessCount Dokumente synchronisiert."
                    _driveSyncError.value = null
                    val nowStr = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
                    _lastStammdatenBackupTime.value = nowStr
                    sharedPrefs.edit().putString("last_stammdaten_backup_time", nowStr).remove("drive_sync_error").apply()
                } else if (csvSuccess) {
                    _driveSyncStatus.value = "Teilweise erfolgreich: $successCount/${list.size} Belege und $documentSuccessCount/${standaloneDocumentCount} Dokumente synchronisiert."
                    _driveSyncError.value = "Sicherung unvollständig. Nicht alle Daten oder Dateien wurden gesichert."
                    sharedPrefs.edit().putString("drive_sync_error", _driveSyncError.value).apply()
                } else {
                    _driveSyncStatus.value = "Teilweise erfolgreich: $successCount Belege hochgeladen."
                    _driveSyncError.value = "Synchronisationsfehler."
                    sharedPrefs.edit().putString("drive_sync_error", _driveSyncError.value).apply()
                }

                }
                }
            } catch (e: CancellationException) {
                finalOutcome = com.example.api.DriveSyncOutcome.CANCELLED
                if (session == driveSession.get()) _driveSyncStatus.value = "Drive-Synchronisierung abgebrochen. Bitte erneut versuchen."
                throw e
            } catch (e: Exception) {
                DiagnosticLog.w("ReceiptViewModel", "Drive sync postponed")
                com.example.api.DriveSyncTrace.run(recorder) { handleDriveOperationFailure(e, email, session) }
            } finally {
                clock.cancel()
                if (finalOutcome == com.example.api.DriveSyncOutcome.FAILED &&
                    recorder.snapshot().steps.any { it.outcome == com.example.api.DriveSyncOutcome.BLOCKED })
                    finalOutcome = com.example.api.DriveSyncOutcome.BLOCKED
                recorder.finish(finalOutcome)
                if (finalOutcome in setOf(com.example.api.DriveSyncOutcome.FAILED, com.example.api.DriveSyncOutcome.BLOCKED) && session == driveSession.get()) {
                    val step = recorder.snapshot().steps.lastOrNull { it.outcome in setOf(com.example.api.DriveSyncOutcome.FAILED, com.example.api.DriveSyncOutcome.BLOCKED) }
                    if (step != null) {
                        _driveSyncError.value = "${step.phase.label}: ${step.failure?.description ?: "Sicherungsschritt nicht abgeschlossen"}. Diagnosebericht verfügbar."
                        sharedPrefs.edit().putString("drive_sync_error", _driveSyncError.value).apply()
                    }
                }
                if (session == driveSession.get()) _isDriveSyncing.value = false
            }
        }
        driveSyncJob?.start()
    }

    private suspend fun measuredDriveAsset(recorder: com.example.api.DriveSyncRecorder, id: String,
        document: Boolean, block: suspend () -> Boolean): Boolean {
        var counted = false
        fun record(outcome: com.example.api.DriveReceiptSyncOutcome) {
            if (document) recorder.document(outcome) else recorder.receipt(outcome)
            counted = true
        }
        val phase = if (document) com.example.api.DriveSyncPhase.DOCUMENTS else com.example.api.DriveSyncPhase.RECEIPTS
        try {
            val success = measuredDriveSyncStep(phase, id, block)
            val step = recorder.snapshot().steps.last { it.phase == phase }
            record(when {
                !success && step.outcome == com.example.api.DriveSyncOutcome.BLOCKED -> com.example.api.DriveReceiptSyncOutcome.BLOCKED
                !success -> com.example.api.DriveReceiptSyncOutcome.FAILED
                recorder.wasOriginalWritten(id) -> com.example.api.DriveReceiptSyncOutcome.UPLOADED
                step.createCalls == 0 && step.updateCalls == 0 -> com.example.api.DriveReceiptSyncOutcome.UNCHANGED
                else -> com.example.api.DriveReceiptSyncOutcome.METADATA_ONLY
            })
            return success
        } catch (error: Exception) {
            if (!counted) record(when (com.example.api.DriveSyncFailure.from(error).kind) {
                "CANCELLED" -> com.example.api.DriveReceiptSyncOutcome.INTERRUPTED
                "SAFETY", "CONFLICT", "PRECONDITION" -> com.example.api.DriveReceiptSyncOutcome.BLOCKED
                else -> com.example.api.DriveReceiptSyncOutcome.FAILED
            })
            throw error
        }
    }

    private suspend fun measuredDriveSyncStep(phase: com.example.api.DriveSyncPhase, internalId: String? = null, block: suspend () -> Boolean): Boolean =
        com.example.api.DriveSyncTrace.step(phase, internalId,
            outcome = { success: Boolean -> if(success) com.example.api.DriveSyncOutcome.SUCCESS else com.example.api.DriveSyncOutcome.FAILED }, block = block)

    fun cancelDriveSynchronization() {
        _driveSyncStatus.value = "Abbruch angefordert. Laufende Übertragung wird sicher beendet."
        driveSyncJob?.cancel()
    }

    private fun uploadReceiptToDriveInternal(receipt: Receipt) {
        val email = _googleAccountEmail.value ?: return
        if (!_isDriveConnected.value) return
        val session = driveSession.get()
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            driveMutationGate.withLock {
            if (!_autoDriveBackup.value || session != driveSession.get()) return@withLock
            val currentReceipt = repository.getReceiptById(receipt.id) ?: return@withLock
            try {
                val (token, initResult) = initializeDriveWithToken(email, session, forSync = true)
                val config = when (initResult) {
                    is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                    is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                    is com.example.data.DriveInitializationResult.Failure -> {
                        handleDriveFailure(initResult.cause ?: IllegalStateException(), session)
                        repository.updateDriveSyncFields(currentReceipt.copy(syncStatus = "ERROR", syncError = "Drive-Initialisierungsfehler: ${initResult.error}"))
                        return@launch
                    }
                }
                GoogleDriveClient.withCreateRecovery(getApplication()) { drivePersistenceRepository.syncReceiptToDrive(token, config, currentReceipt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticLog.w("ReceiptViewModel", "Auto backup postponed for receipt")
                handleDriveOperationFailure(e, email, session)
                repository.updateDriveSyncFields(currentReceipt.copy(syncStatus = "ERROR", syncError = DriveConnectionFailure.from(e).message))
            }
            }
        }
    }

    fun syncReceiptManually(receipt: Receipt) {
        val email = _googleAccountEmail.value ?: return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            driveMutationGate.withLock {
            if (!_isDriveConnected.value) return@withLock
            val currentReceipt = repository.getReceiptById(receipt.id) ?: return@withLock
            try {
                val token = getValidToken(email)
                val initResult = drivePersistenceRepository.initializeDriveStorageForSync(token)
                val config = when (initResult) {
                    is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                    is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                    is com.example.data.DriveInitializationResult.Failure -> {
                        repository.updateDriveSyncFields(currentReceipt.copy(syncStatus = "ERROR", syncError = "Drive-Initialisierungsfehler: ${initResult.error}"))
                        return@launch
                    }
                }
                
                // Set to PENDING first to show progress spinner
                repository.getReceiptById(receipt.id)?.let { repository.updateDriveSyncFields(it.copy(syncStatus = "PENDING", syncError = null)) }
                
                val success = GoogleDriveClient.withCreateRecovery(getApplication()) { drivePersistenceRepository.syncReceiptToDrive(token, config, currentReceipt) }
                if (!success) {
                    DiagnosticLog.w("ReceiptViewModel", "Manual sync failed for receipt")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagnosticLog.w("ReceiptViewModel", "Manual sync failed for receipt")
                repository.getReceiptById(receipt.id)?.let { repository.updateDriveSyncFields(it.copy(syncStatus = "ERROR", syncError = DriveConnectionFailure.from(e).message)) }
            }
            }
        }
    }

    fun importBankFile(uri: android.net.Uri) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _pendingBankAccountImports.value = emptyList()
            _bankImportStatus.value = "Kontoauszug wird eingelesen …"
            try {
                val resolver = getApplication<Application>().contentResolver
                val displayName = runCatching {
                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
                }.getOrNull().orEmpty().ifBlank { "Kontoauszug" }
                val bytes = resolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    val maxBytes = com.example.data.BankZipImportLimits.MAX_ZIP_BYTES
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IllegalArgumentException("Importdatei überschreitet die zulässige Maximalgröße.")
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: throw IllegalArgumentException("Datei konnte nicht gelesen werden.")
                val now = java.time.Instant.now().toString()
                suspend fun needsAccountSelection(batches: List<com.example.data.BankImportBatch>): Boolean {
                    val accounts = database.bankDao().getAllAccounts()
                    return batches.any { batch ->
                        batch.account.accountId.isBlank() || accounts.count {
                            com.example.data.BankTransactionIdentity.normalizeAccountIdentifier(it.iban) ==
                                com.example.data.BankTransactionIdentity.normalizeAccountIdentifier(batch.account.iban)
                        } > 1
                    }
                }

                if (com.example.data.BankZipImportParser.looksLikeZip(bytes)) {
                    _bankImportStatus.value = "ZIP erkannt • Inhalt wird lokal und sicher geprüft …"
                    val parsed = com.example.data.BankZipImportParser.parse(
                        zipBytes = bytes,
                        zipFileName = displayName,
                        importedAt = now
                    )
                    if (needsAccountSelection(parsed.batches)) {
                        _pendingBankAccountImports.value = parsed.batches
                        _bankImportStatus.value = "Bitte das Zielkonto für den Import auswählen."
                        return@launch
                    }
                    val (inserted, duplicates) = persistBankImportBatches(parsed.batches)
                    val read = parsed.batches.sumOf { it.transactions.size }
                    val rowErrors = parsed.batches.sumOf { it.errorRows }
                    _bankImportStatus.value = buildString {
                        append("ZIP: ${parsed.totalEntries} Einträge • ${parsed.xmlEntries} XML • ${parsed.supportedCamtFiles} CAMT unterstützt")
                        append(" • $read Buchungen gelesen • $inserted neu • $duplicates Dubletten")
                        append(" • ${parsed.unsupportedFiles} nicht unterstützt • ${parsed.faultyFiles} fehlerhafte Dateien")
                        if (rowErrors > 0) append(" • $rowErrors fehlerhafte Buchungen")
                        parsed.entryReports.forEach { report ->
                            append("\n• ${report.entryName.take(120)}: ${report.status}")
                            if (report.format.isNotBlank()) append(" (${report.format})")
                            append(" – ${report.message}")
                        }
                    }
                } else {
                    val textContent = bytes.toString(Charsets.UTF_8)
                    val trimmed = textContent.trimStart()
                    val batch = if (trimmed.startsWith("<")) {
                        val detected = com.example.data.BankCamtV8FormatDetector.detect(textContent)
                        if (detected == com.example.data.BankCamtFormat.UNSUPPORTED) {
                            throw IllegalArgumentException("XML-Format wird nicht unterstützt. Erwartet wird CAMT.052.001.08 oder CAMT.053.001.08.")
                        }
                        _bankImportStatus.value = "${detected.label} erkannt • Buchungen werden geprüft …"
                        com.example.data.BankImportParser.parseCamtV8(
                            xml = textContent,
                            fallbackAccountName = displayName.substringBeforeLast('.'),
                            importedAt = now,
                            importFileName = displayName,
                            importRunId = com.example.data.BankTransactionIdentity.importRunId(detected.source, displayName, now)
                        )
                    } else {
                        _bankImportStatus.value = "CSV erkannt • Buchungen werden geprüft …"
                        com.example.data.BankImportParser.parseCsv(
                            text = textContent,
                            fallbackAccountName = displayName.substringBeforeLast('.'),
                            importedAt = now,
                            importFileName = displayName,
                            importRunId = com.example.data.BankTransactionIdentity.importRunId("CSV", displayName, now)
                        )
                    }
                    if (needsAccountSelection(listOf(batch))) {
                        _pendingBankAccountImports.value = listOf(batch)
                        _bankImportStatus.value = "Bitte das Zielkonto für den Import auswählen."
                        return@launch
                    }
                    val (inserted, duplicates) = persistBankImportBatches(listOf(batch))
                    val skippedOrInvalid = batch.skippedRows + batch.errorRows
                    _bankImportStatus.value = buildString {
                        append("${batch.format}: ${batch.transactions.size} gültige Buchungen erkannt • $inserted neu • $duplicates Dubletten")
                        if (skippedOrInvalid > 0) append(" • $skippedOrInvalid übersprungen/fehlerhaft")
                        append(".")
                        batch.errors.forEach { append("\n${it.message}") }
                    }
                }
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Bank import failed")
                _bankImportStatus.value = "Import fehlgeschlagen: ${e.message ?: "unbekannter Fehler"}"
            }
        }
    }

    fun markBankTransactionReviewDone(transactionId: String) {
        updateBankTransactionReviewState(transactionId, com.example.data.BankReviewState.DONE)
    }

    fun applyBankBatchAction(
        transactionIds: Set<String>,
        action: String,
        propertyId: String = "",
        category: String = "",
        subcategory: String = "",
        noReceiptReason: String = "Batch: kein Beleg erforderlich",
        overwriteProtected: Boolean = false
    ) {
        if (transactionIds.isEmpty()) return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val result = com.example.data.BankBatchActionService(database).apply(
                transactionIds = transactionIds,
                action = action,
                propertyId = propertyId,
                category = category,
                subcategory = subcategory,
                noReceiptReason = noReceiptReason,
                overwriteProtected = overwriteProtected
            )
            bankUndoSnapshot = result.before
            val label = when (action) {
                com.example.data.BankBatchAction.PRIVATE -> "Als privat markiert"
                com.example.data.BankBatchAction.TRANSFER -> "Als Umbuchung markiert"
                com.example.data.BankBatchAction.NO_RECEIPT_REQUIRED -> "Kein Beleg erforderlich"
                com.example.data.BankBatchAction.REVIEW_DONE -> "Als erledigt markiert"
                com.example.data.BankBatchAction.REVIEW_OPEN -> "Wieder geöffnet"
                com.example.data.BankBatchAction.PROPERTY -> "Immobilie zugewiesen"
                com.example.data.BankBatchAction.CATEGORY -> "Kategorie zugewiesen"
                else -> "Buchungen geändert"
            }
            _bankImportStatus.value = "$label: ${result.changed}. Übersprungen: ${result.skipped}."
            if (result.changed > 0) _bankUndoNotice.value = BankUndoNotice(System.nanoTime(), "$label (${result.changed})")
        }
    }

    fun undoLastBankBatchAction() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val snapshot = bankUndoSnapshot
            if (snapshot.isEmpty()) return@launch
            com.example.data.BankBatchActionService(database).restore(snapshot)
            bankUndoSnapshot = emptyList()
            _bankUndoNotice.value = BankUndoNotice()
            _bankImportStatus.value = "Letzte schnelle Bankänderung wurde rückgängig gemacht."
        }
    }

    fun reopenBankTransactionReview(transactionId: String) {
        updateBankTransactionReviewState(transactionId, com.example.data.BankReviewState.OPEN)
    }

    private fun updateBankTransactionReviewState(transactionId: String, reviewState: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val now = java.time.Instant.now().toString()
            database.bankDao().updateTransactionReviewState(transactionId, reviewState, now)
            _bankImportStatus.value = if (reviewState == com.example.data.BankReviewState.DONE) {
                "Buchung aus persönlicher Prüfliste als erledigt markiert. DATEV-Fachstatus bleibt unverändert."
            } else {
                "Buchung wieder in die persönliche Prüfliste aufgenommen."
            }
        }
    }

    fun confirmBankTransferPair(transactionId: String, counterpartTransactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val dao = database.bankDao()
            val first = dao.getTransaction(transactionId) ?: return@launch
            val second = dao.getTransaction(counterpartTransactionId) ?: return@launch
            if (!com.example.data.BankTransferPairPolicy.canConfirm(first, second)) {
                _bankImportStatus.value = "Gegenbuchung nicht verknüpft: Betrag, Richtung, Konto oder Datum passen nicht sicher genug."
                return@launch
            }
            val now = java.time.Instant.now().toString()
            val update = com.example.data.BankTransferPairPolicy.confirm(first, second, now)
            listOf(update.first, update.second).forEach { record ->
                dao.updateTransactionClassification(
                    transactionId = record.transactionId,
                    classification = record.classification,
                    transferCounterAccountId = record.transferCounterAccountId,
                    linkedTransferTransactionId = record.linkedTransferTransactionId,
                    reviewState = record.reviewState,
                    updatedAt = now
                )
            }
            _bankImportStatus.value = "Umbuchungspaar bestätigt und beidseitig verknüpft. Beide Buchungen bleiben vom normalen DATEV-Einnahmen-/Ausgabenexport ausgeschlossen."
        }
    }

    fun unlinkBankTransferPair(transactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val dao = database.bankDao()
            val selected = dao.getTransaction(transactionId) ?: return@launch
            val counterpart = selected.linkedTransferTransactionId.takeIf { it.isNotBlank() }?.let { dao.getTransaction(it) }
            val now = java.time.Instant.now().toString()
            val update = com.example.data.BankTransferPairPolicy.unlink(selected, counterpart, now)
            dao.updateTransactionClassification(
                transactionId = update.selected.transactionId,
                classification = update.selected.classification,
                transferCounterAccountId = update.selected.transferCounterAccountId,
                linkedTransferTransactionId = update.selected.linkedTransferTransactionId,
                reviewState = update.selected.reviewState,
                updatedAt = now
            )
            update.counterpart?.let { record ->
                dao.updateTransactionClassification(
                    transactionId = record.transactionId,
                    classification = record.classification,
                    transferCounterAccountId = record.transferCounterAccountId,
                    linkedTransferTransactionId = record.linkedTransferTransactionId,
                    reviewState = record.reviewState,
                    updatedAt = now
                )
            }
            _bankImportStatus.value = "Gegenbuchungs-Verknüpfung gelöst. Die Umbuchungs-Klassifikation bleibt bestehen und kann separat entfernt werden."
        }
    }

    fun markBankTransactionPrivateIgnored(transactionId: String) {
        classifyBankTransaction(transactionId, com.example.data.BankTransactionClassification.PRIVATE_IGNORED)
    }

    fun markBankTransactionTransfer(
        transactionId: String,
        transferCounterAccountId: String = "",
        linkedTransferTransactionId: String = ""
    ) {
        classifyBankTransaction(
            transactionId,
            com.example.data.BankTransactionClassification.TRANSFER,
            transferCounterAccountId,
            linkedTransferTransactionId
        )
    }

    fun resetBankTransactionClassification(transactionId: String) {
        classifyBankTransaction(transactionId, com.example.data.BankTransactionClassification.NORMAL)
    }

    private fun classifyBankTransaction(
        transactionId: String,
        classification: String,
        transferCounterAccountId: String = "",
        linkedTransferTransactionId: String = ""
    ) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val dao = database.bankDao()
            val transaction = dao.getTransaction(transactionId) ?: return@launch
            val now = java.time.Instant.now().toString()
            if (classification != com.example.data.BankTransactionClassification.TRANSFER && transaction.linkedTransferTransactionId.isNotBlank()) {
                val counterpart = dao.getTransaction(transaction.linkedTransferTransactionId)
                if (counterpart?.linkedTransferTransactionId == transaction.transactionId) {
                    val counterpartUpdate = com.example.data.BankClassificationPolicy.classify(
                        transactionId = counterpart.transactionId,
                        classification = com.example.data.BankTransactionClassification.TRANSFER,
                        now = now
                    )
                    dao.updateTransactionClassification(
                        transactionId = counterpartUpdate.transactionId,
                        classification = counterpartUpdate.classification,
                        transferCounterAccountId = counterpartUpdate.transferCounterAccountId,
                        linkedTransferTransactionId = counterpartUpdate.linkedTransferTransactionId,
                        reviewState = counterpartUpdate.reviewState,
                        updatedAt = now
                    )
                }
            }
            val updated = com.example.data.BankClassificationPolicy.classify(
                transactionId = transaction.transactionId,
                classification = classification,
                transferCounterAccountId = transferCounterAccountId,
                linkedTransferTransactionId = linkedTransferTransactionId,
                now = now
            )
            dao.updateTransactionClassification(
                transactionId = transactionId,
                classification = updated.classification,
                transferCounterAccountId = updated.transferCounterAccountId,
                linkedTransferTransactionId = updated.linkedTransferTransactionId,
                reviewState = updated.reviewState,
                updatedAt = now
            )
            _bankImportStatus.value = when (updated.classification) {
                com.example.data.BankTransactionClassification.PRIVATE_IGNORED -> "Buchung als Privat/ignoriert markiert. Kein Belegabgleich und kein normaler DATEV-Export."
                com.example.data.BankTransactionClassification.TRANSFER -> "Buchung als Umbuchung markiert. Kein Belegabgleich und kein normaler Einnahmen-/Ausgabenexport."
                else -> "Sonderklassifikation entfernt. Buchung wird wieder normal geprüft."
            }
        }
    }

    fun startReceiptFromBankTransaction(transaction: com.example.data.BankTransaction) {
        _bankTransactionDetailsReturnId.value = null
        _pendingBankTransactionId.value = transaction.transactionId
        _receiptCreationPropertyId.value = transaction.propertyId.takeIf(String::isNotBlank) ?: _selectedPropertyId.value
        _scanState.value = ScanUiState.Success(
            com.example.api.ExtractedReceipt(
                aussteller = transaction.counterparty,
                datum = transaction.bookingDate,
                uhrzeit = "",
                bruttobetrag = transaction.absoluteAmount,
                hauptkategorie = "",
                unterkategorie = "",
                kontoNr = "",
                beschreibung = transaction.purpose,
                isEigenleistungSanierung = false,
                wohneinheit = "",
                mieter = "",
                zahlungsart = "Überweisung",
                positionen = emptyList()
            )
        )
        _currentScreen.value = AppScreen.ADD_RECEIPT
    }

    fun startReceiptLikeLastMonth(
        transaction: com.example.data.BankTransaction,
        suggestion: com.example.data.BankLastMonthAssignmentSuggestion
    ) {
        if (suggestion.transactionId != transaction.transactionId ||
            com.example.data.BankTransactionClassification.normalize(transaction.classification) != com.example.data.BankTransactionClassification.NORMAL
        ) {
            _bankImportStatus.value = "Der Wiederholungs-Vorschlag ist nicht mehr aktuell."
            return
        }
        if (com.example.data.BankLastMonthAssignmentPolicy.hasAssignmentConflict(transaction, suggestion)) {
            _bankImportStatus.value = "Bestehende Objekt-/Einheitszuordnung weicht vom Vormonat ab. Nichts wurde überschrieben."
            return
        }
        suggestion.suggestedPropertyId.takeIf(String::isNotBlank)?.let(::selectProperty)
        _pendingBankTransactionId.value = transaction.transactionId
        _receiptCreationPropertyId.value = transaction.propertyId.takeIf(String::isNotBlank) ?: _selectedPropertyId.value
        _scanState.value = ScanUiState.Success(
            com.example.api.ExtractedReceipt(
                aussteller = suggestion.suggestedVendor.ifBlank { transaction.counterparty },
                datum = transaction.bookingDate,
                uhrzeit = "",
                bruttobetrag = transaction.absoluteAmount,
                hauptkategorie = suggestion.suggestedCategory,
                unterkategorie = suggestion.suggestedSubcategory,
                kontoNr = "",
                beschreibung = transaction.purpose,
                isEigenleistungSanierung = false,
                wohneinheit = suggestion.suggestedUnit,
                mieter = "",
                zahlungsart = suggestion.suggestedPaymentMethod.ifBlank { "Überweisung" },
                positionen = emptyList()
            )
        )
        _bankImportStatus.value = "Wie letzten Monat vorbefüllt. Es wurde ein neuer Belegentwurf erstellt; der alte Monatsbeleg wurde nicht verknüpft."
        _currentScreen.value = AppScreen.ADD_RECEIPT
    }

    fun startRentReceiptFromBankTransaction(
        transaction: com.example.data.BankTransaction,
        unit: WohneinheitStatus,
        tenantName: String
    ) {
        _pendingBankTransactionId.value = transaction.transactionId
        _receiptCreationPropertyId.value = transaction.propertyId.takeIf(String::isNotBlank) ?: _selectedPropertyId.value
        _scanState.value = ScanUiState.Success(
            com.example.api.ExtractedReceipt(
                aussteller = transaction.counterparty.ifBlank { tenantName },
                datum = transaction.bookingDate,
                uhrzeit = "",
                bruttobetrag = transaction.absoluteAmount,
                hauptkategorie = "Miete, Nebenkosten & Kaution",
                unterkategorie = "Warmmiete",
                kontoNr = "",
                beschreibung = transaction.purpose.ifBlank { "Mietzahlung ${unit.name}" },
                isEigenleistungSanierung = false,
                wohneinheit = unit.name,
                mieter = tenantName,
                zahlungsart = "Überweisung",
                positionen = emptyList()
            )
        )
        _currentScreen.value = AppScreen.ADD_RECEIPT
    }

    fun confirmBankReceiptLink(transactionId: String, receiptId: Int) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val transaction = database.bankDao().getTransaction(transactionId) ?: return@launch
            val receipt = repository.getReceiptById(receiptId) ?: return@launch
            _bankImportStatus.value = confirmBankReceiptLinkInternal(transaction, receipt)
        }
    }

    fun confirmManyBankTransactionsForReceipt(transactionIds: Set<String>, receiptId: Int) {
        if (transactionIds.isEmpty()) return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val receipt = repository.getReceiptById(receiptId) ?: return@launch
            var linked = 0
            val messages = mutableListOf<String>()
            transactionIds.forEach { transactionId ->
                val transaction = database.bankDao().getTransaction(transactionId) ?: return@forEach
                val message = confirmBankReceiptLinkInternal(transaction, receipt)
                messages += message
                if ("bestätigt" in message.lowercase(Locale.GERMANY)) linked++
            }
            _bankImportStatus.value = "$linked von ${transactionIds.size} Bankbuchungen mit dem vorhandenen Beleg verknüpft. Der Beleg wurde nicht kopiert."
        }
    }

    private suspend fun confirmBankReceiptLinkInternal(
        transaction: com.example.data.BankTransaction,
        receipt: Receipt
    ): String {
        val dao = database.bankDao()
        val allLinks = dao.getAllLinks()
        val allocation = com.example.data.BankLinkPolicy.propose(transaction, receipt, allLinks)
        if (!allocation.allowed) return allocation.reason
        dao.upsertLink(
            com.example.data.BankReceiptLink(
                linkId = com.example.data.BankLinkPolicy.linkId(transaction.transactionId, receipt.id, receipt.internalId),
                transactionId = transaction.transactionId,
                receiptId = receipt.id,
                receiptInternalId = receipt.internalId,
                allocatedAmount = allocation.amount,
                status = com.example.data.BankLinkStatus.CONFIRMED,
                source = com.example.data.BankLinkSource.NUTZER_BESTAETIGT,
                createdAt = java.time.Instant.now().toString()
            )
        )
        val propertyId = receipt.propertyId.takeIf { it.isNotBlank() }.orEmpty()
        val unitId = resolveReceiptUnitId(propertyId, receipt.wohneinheit, receipt.unitId)
        if ((transaction.propertyId.isBlank() && propertyId.isNotBlank()) || (transaction.unitId.isBlank() && unitId.isNotBlank())) {
            dao.upsertTransaction(
                transaction.copy(
                    propertyId = transaction.propertyId.ifBlank { propertyId },
                    unitId = transaction.unitId.ifBlank { unitId }
                )
            )
        }
        updateReceiptPaymentFromConfirmedBankMatch(receipt, transaction)
        refreshBankTransactionStatus(transaction.transactionId)
        val learning = com.example.data.BankLearningService(database.bankLearningRuleDao())
        learning.recordConfirmed(transaction, receipt.copy(unitId = unitId))
        database.bankLearningRuleDao().getActiveRules().filter { com.example.data.BankRuleEngine.score(transaction, it) != null }.forEach { learning.recordRuleSuccess(it.ruleId) }
        return "Buchung und Beleg wurden bestätigt verbunden."
    }


    fun confirmPhase2DCombination(suggestionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val suggestion = bankPhase2DCombinations.value.firstOrNull { it.suggestionId == suggestionId }
            if (suggestion == null) {
                _bankImportStatus.value = "Kombinationsvorschlag ist nicht mehr aktuell."
                return@launch
            }
            _bankImportStatus.value = com.example.data.BankPhase2DService(database)
                .confirmCombination(suggestion, explicitlyConfirmed = true).message
        }
    }

    fun executePhase2DSafeBatch(stableKeys: List<String>) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val selected = bankPhase2DReviewQueue.value.filter { it.stableKey in stableKeys }
            _bankImportStatus.value = com.example.data.BankPhase2DService(database)
                .executeSafeBatch(selected, explicitlyConfirmed = true).message
        }
    }

    fun changePhase2DAllocation(linkId: String, amount: Double) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _bankImportStatus.value = com.example.data.BankPhase2DService(database)
                .changeAllocation(linkId, amount, explicitlyConfirmed = true).message
        }
    }

    fun unlinkPhase2DLink(linkId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _bankImportStatus.value = com.example.data.BankPhase2DService(database).unlink(linkId).message
        }
    }

    fun confirmBankRentSuggestion(
        suggestion: BankRentSuggestion,
        asPartial: Boolean = false,
        allocatedAmount: Double? = null
    ) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val transaction = database.bankDao().getTransaction(suggestion.transactionId) ?: return@launch
            val alreadyConfirmed = database.bankRentAssignmentDao().confirmedRentAmount(
                suggestion.propertyId, suggestion.unitId, suggestion.rentMonth
            )
            val openBefore = (suggestion.expectedAmount - alreadyConfirmed).coerceAtLeast(0.0)
            val amount = allocatedAmount ?: if (asPartial) minOf(transaction.absoluteAmount, openBefore) else transaction.absoluteAmount
            if (amount <= 0.0 || amount > transaction.absoluteAmount + 0.01) {
                _bankImportStatus.value = "Mietzuordnung nicht gespeichert: Betrag ist unplausibel."
                return@launch
            }
            persistBankRentAssignment(transaction, suggestion, amount, com.example.data.BankRentAssignmentSource.USER_CONFIRMED)
        }
    }

    fun confirmManualBankRentAssignment(
        transactionId: String,
        propertyId: String,
        unitId: String,
        rentMonth: String,
        tenantReference: String,
        allocatedAmount: Double
    ) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val transaction = database.bankDao().getTransaction(transactionId) ?: return@launch
            val property = properties.value.firstOrNull { it.propertyId == propertyId }
            val month = runCatching { java.time.YearMonth.parse(rentMonth) }.getOrNull()
            if (property == null || month == null || allocatedAmount <= 0.0 || allocatedAmount > transaction.absoluteAmount + 0.01) {
                _bankImportStatus.value = "Manuelle Mietzuordnung ungültig."
                return@launch
            }
            val unit = getWohneinheitenForProperty(property).firstOrNull {
                PropertyUnitScopedData.stableUnitId(propertyId, it) == unitId
            }
            if (unit == null) {
                _bankImportStatus.value = "Die gewählte Wohneinheit existiert nicht."
                return@launch
            }
            val periods = TenantHistoryStore.load(getApplication(), propertyId, unitId, unit.name)
            val validTenant = periods.any { "tenant-${it.id}" == tenantReference } ||
                (periods.isEmpty() && tenantReference == "tenant-${-unitId.hashCode().toLong()}")
            if (!validTenant) {
                _bankImportStatus.value = "Das gewählte Mietverhältnis existiert nicht."
                return@launch
            }
            val expected = RentTrackingLogic.month(getApplication(), propertyId, unit, receipts.value, month).expected
            if (expected <= 0.01) {
                _bankImportStatus.value = "Für diesen Mietmonat besteht kein Miet-Soll."
                return@launch
            }
            val tenantName = periods.firstOrNull { "tenant-${it.id}" == tenantReference }?.tenantName ?: unit.mieter
            val suggestion = BankRentSuggestion(
                transactionId = transactionId, propertyId = propertyId, unitId = unitId,
                tenantReference = tenantReference, tenantName = tenantName, rentMonth = rentMonth,
                expectedAmount = expected, actualAmount = transaction.absoluteAmount,
                difference = transaction.absoluteAmount - expected, score = 0,
                confidence = RentMatchConfidence.NIEDRIG,
                reasons = listOf("Manuell aus bestehenden Mietdaten gewählt"),
                paymentType = RentPaymentClassifier.classify(transaction),
                conflictState = RentConflictState.NONE,
                remainingAmount = (expected - allocatedAmount).coerceAtLeast(0.0),
                propertyLabel = property.name, unitName = unit.name
            )
            persistBankRentAssignment(transaction, suggestion, allocatedAmount, com.example.data.BankRentAssignmentSource.MANUAL)
        }
    }

    private suspend fun persistBankRentAssignment(
        transaction: com.example.data.BankTransaction,
        suggestion: BankRentSuggestion,
        amount: Double,
        source: String
    ) {
        val now = java.time.Instant.now().toString()
        val assignment = com.example.data.BankRentAssignment(
            assignmentId = com.example.data.BankRentAssignmentIdentity.id(
                transaction.transactionId, suggestion.propertyId, suggestion.unitId, suggestion.rentMonth, suggestion.paymentType
            ),
            transactionId = transaction.transactionId,
            propertyId = suggestion.propertyId,
            unitId = suggestion.unitId,
            rentMonth = suggestion.rentMonth,
            tenantReference = suggestion.tenantReference,
            allocatedAmount = amount,
            paymentType = suggestion.paymentType,
            status = com.example.data.BankRentAssignmentStatus.CONFIRMED,
            source = source,
            createdAt = now,
            updatedAt = now
        )
        database.bankRentAssignmentDao().upsert(assignment)
        if (transaction.propertyId.isBlank() || transaction.unitId.isBlank()) {
            database.bankDao().upsertTransaction(transaction.copy(
                propertyId = transaction.propertyId.ifBlank { suggestion.propertyId },
                unitId = transaction.unitId.ifBlank { suggestion.unitId },
                updatedAt = now
            ))
        }
        // A confirmed rental assignment may become Phase-2A evidence, but never activates a rule.
        val syntheticEvidenceReceipt = Receipt(
            id = 0,
            aussteller = suggestion.tenantName,
            datum = transaction.bookingDate,
            uhrzeit = "",
            bruttobetrag = amount,
            hauptkategorie = "Miete, Nebenkosten & Kaution",
            unterkategorie = when (suggestion.paymentType) {
                RentPaymentType.KAUTION -> "Kaution"
                RentPaymentType.NEBENKOSTEN -> "Betriebskosten/Nachzahlung"
                else -> "Warmmiete"
            },
            kontoNr = "",
            beschreibung = transaction.purpose,
            wohneinheit = suggestion.unitName,
            mieter = suggestion.tenantName,
            zahlungsart = "Überweisung",
            propertyId = suggestion.propertyId,
            unitId = suggestion.unitId
        )
        com.example.data.BankLearningService(database.bankLearningRuleDao()).recordConfirmed(transaction, syntheticEvidenceReceipt)
        _dismissedBankRentTransactions.value = _dismissedBankRentTransactions.value - transaction.transactionId
        _bankImportStatus.value = "Mietzahlung wurde vom Nutzer bestätigt. Keine automatische Beleg-, DATEV- oder Steuerbuchung."
    }

    fun unlinkBankRentAssignment(assignmentId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val assignment = database.bankRentAssignmentDao().getById(assignmentId) ?: return@launch
            database.bankRentAssignmentDao().deleteById(assignmentId)
            refreshBankTransactionStatus(assignment.transactionId)
            _bankImportStatus.value = "Mietzuordnung wurde gelöst; Restbetrag und Mietstatus werden neu abgeleitet."
        }
    }

    fun dismissBankRentSuggestion(transactionId: String) {
        _dismissedBankRentTransactions.value = _dismissedBankRentTransactions.value + transactionId
        _bankImportStatus.value = "Buchung wird in dieser Prüfung nicht als Miete vorgeschlagen."
    }

    fun saveBankRule(rule: com.example.data.BankLearningRule): Boolean {
        runCatching { com.example.data.NumericWriteBoundary.bankRule(rule) }.exceptionOrNull()?.let {
            _driveSyncStatus.value = it.message ?: "Bitte die Betragsgrenzen prüfen."; return false
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { database.bankLearningRuleDao().upsertRule(rule) }
        return true
    }
    fun acceptBankRule(ruleId: String) { com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { com.example.data.BankLearningService(database.bankLearningRuleDao()).accept(ruleId) } }
    fun rejectBankRule(ruleId: String) { com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { com.example.data.BankLearningService(database.bankLearningRuleDao()).reject(ruleId) } }
    fun setBankRuleEnabled(ruleId: String, enabled: Boolean) { com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { val dao=database.bankLearningRuleDao(); val r=dao.getRule(ruleId)?:return@launch; dao.upsertRule(r.copy(enabled=enabled, state=com.example.data.BankRuleState.ACTIVE, updatedAt=java.time.Instant.now().toString())) } }
    fun deleteBankRule(ruleId: String) { com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { database.bankLearningRuleDao().deleteRule(ruleId) } }
    fun rejectBankRuleMatch(ruleId: String) { com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { com.example.data.BankLearningService(database.bankLearningRuleDao()).recordRuleRejection(ruleId) } }

    private suspend fun refreshBankTransactionStatus(transactionId: String) {
        val dao = database.bankDao()
        val transaction = dao.getTransaction(transactionId) ?: return
        val status = com.example.data.BankTransactionSplitPolicy.statusFor(transaction, dao.getLinksForTransaction(transactionId), database.bankRentAssignmentDao().getForTransaction(transactionId))
        dao.updateTransactionStatus(transactionId, status, "", java.time.Instant.now().toString())
    }

    private suspend fun updateReceiptPaymentFromConfirmedBankMatch(
        receipt: Receipt,
        transaction: com.example.data.BankTransaction
    ) {
        val decision = com.example.data.BankPaymentMethodPolicy.fromConfirmedBankMatch(transaction, receipt) ?: return
        repository.insert(
            receipt.copy(
                zahlungsart = decision.method,
                zahlungsartQuelle = decision.source,
                zahlungsartConfidence = decision.confidence
            )
        )
    }

    fun markBankTransactionNoReceiptRequired(transactionId: String, reason: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val dao = database.bankDao()
            if (dao.getLinksForTransaction(transactionId).isNotEmpty()) {
                _bankImportStatus.value =
                    "Die Buchung ist bereits mit einem Beleg verbunden. Verknüpfung zuerst lösen."
                return@launch
            }
            dao.updateTransactionStatus(
                transactionId,
                com.example.data.BankReconciliationStatus.NO_RECEIPT_REQUIRED,
                reason.trim(),
                java.time.Instant.now().toString()
            )
            _bankImportStatus.value = "Als „kein Beleg erforderlich“ markiert: ${reason.trim()}."
        }
    }

    fun markBankTransactionForReview(transactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val status = com.example.data.BankReviewStatusService(database.bankDao())
                .markForReview(transactionId)
            _bankImportStatus.value = when (status) {
                com.example.data.BankReconciliationStatus.REVIEW -> "Buchung wurde zur manuellen Prüfung markiert."
                com.example.data.BankReconciliationStatus.PARTIAL,
                com.example.data.BankReconciliationStatus.MATCHED -> "Buchung bleibt gemäß bestehender Zuordnung verknüpft."
                com.example.data.BankReconciliationStatus.NO_RECEIPT_REQUIRED -> "Buchung zuerst wieder öffnen, bevor sie manuell geprüft wird."
                else -> "Bankstatus blieb unverändert."
            }
        }
    }

    fun reopenBankTransaction(transactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val status = com.example.data.BankReviewStatusService(database.bankDao())
                .reopen(transactionId)
            _bankImportStatus.value = when (status) {
                com.example.data.BankReconciliationStatus.OPEN -> "Buchung wurde wieder zur Prüfung geöffnet."
                com.example.data.BankReconciliationStatus.PARTIAL,
                com.example.data.BankReconciliationStatus.MATCHED -> "Buchung bleibt gemäß bestehender Zuordnung verknüpft."
                else -> "Bankstatus blieb unverändert."
            }
        }
    }

    fun proposeBankRuleFromConfirmedReceipt(transactionId: String, receiptId: Int) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val bankDao = database.bankDao()
            val transaction = bankDao.getTransaction(transactionId) ?: return@launch
            val receipt = repository.getReceiptById(receiptId) ?: return@launch
            val confirmed = bankDao.getLinksForTransaction(transactionId).any {
                it.receiptId == receiptId && it.status == com.example.data.BankLinkStatus.CONFIRMED
            }
            if (!confirmed) {
                _bankImportStatus.value = "Regel nicht erstellt: Die Belegzuordnung ist nicht bestätigt."
                return@launch
            }
            val now = java.time.Instant.now().toString()
            val rule = com.example.data.BankExplicitRuleProposal.create(transaction, receipt, now)
            val dao = database.bankLearningRuleDao()
            when (dao.getRule(rule.ruleId)?.state) {
                com.example.data.BankRuleState.ACTIVE -> {
                    _bankImportStatus.value = "Eine passende aktive Bankregel existiert bereits."
                    return@launch
                }
                com.example.data.BankRuleState.REJECTED -> {
                    _bankImportStatus.value = "Eine passende Regel wurde früher abgelehnt. Sie kann in Bankregeln geprüft werden."
                    return@launch
                }
            }
            dao.upsertRule(rule)
            _bankImportStatus.value = "Regelvorschlag gespeichert. Er ist deaktiviert und muss in Bankregeln ausdrücklich aktiviert werden."
        }
    }

    fun removeBankReceiptLink(linkId: String, transactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val dao = database.bankDao()
            val link = dao.getLink(linkId)
            dao.deleteLink(linkId)
            refreshBankTransactionStatus(transactionId)
            if (link != null) {
                val receipt = repository.getReceiptById(link.receiptId)
                val remainingReceiptLinks = dao.getLinksForReceipt(link.receiptId, link.receiptInternalId)
                if (receipt != null && remainingReceiptLinks.isEmpty() && receipt.zahlungsartQuelle.equals("BANKABGLEICH", true)) {
                    repository.insert(
                        receipt.copy(
                            zahlungsart = "Unbekannt",
                            zahlungsartQuelle = "UNBEKANNT",
                            zahlungsartConfidence = 0.0
                        )
                    )
                }
            }
            _bankImportStatus.value = "Zuordnung wurde gelöst."
        }
    }

    fun confirmBankLoanAssignment(transactionId: String, loanId: Int, paymentType: String? = null) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val transaction = database.bankDao().getTransaction(transactionId) ?: return@launch
            val loan = database.loanDao().getAllLoans().firstOrNull { it.id == loanId } ?: return@launch
            val account = database.bankDao().getAccount(transaction.accountId)
            val rules = database.bankLearningRuleDao().getAllRules()
            val history = database.bankDao().getAllTransactions()
            val suggestion = com.example.data.BankLoanMatcher.score(transaction, loan, account, history, rules)
            val effectiveType = paymentType ?: suggestion.paymentType
            val split = if (effectiveType == com.example.data.BankLoanPaymentType.REGULAERE_RATE)
                com.example.data.BankLoanSplitProposer.propose(loan, transaction.absoluteAmount, suggestion.period)
            else null
            com.example.data.BankLoanAssignmentService(database.bankLoanAssignmentDao(), database.bankDao())
                .confirm(transaction, loan, suggestion, effectiveType, split)
            _dismissedBankLoanTransactions.value = _dismissedBankLoanTransactions.value - transactionId
            _bankImportStatus.value = if (suggestion.conflictState == com.example.data.BankLoanConflictState.NONE)
                "Darlehenszuordnung bestätigt. Zins/Tilgung bleibt ein prüfbarer Vorschlag."
            else "Darlehenszuordnung gespeichert und wegen Konflikt zur Prüfung markiert."
        }
    }

    fun markBankLoanAsSpecialRepayment(transactionId: String, loanId: Int) =
        confirmBankLoanAssignment(transactionId, loanId, com.example.data.BankLoanPaymentType.SONDERTILGUNG)

    fun dismissBankLoanSuggestion(transactionId: String) {
        _dismissedBankLoanTransactions.value = _dismissedBankLoanTransactions.value + transactionId
        _bankImportStatus.value = "Buchung wird nicht als Darlehen vorgeschlagen; Bank-/Beleglinks bleiben unverändert."
    }

    fun unlinkBankLoanAssignment(transactionId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            com.example.data.BankLoanAssignmentService(database.bankLoanAssignmentDao(), database.bankDao()).unlink(transactionId)
            _bankImportStatus.value = "Darlehenszuordnung gelöst; bestehende Beleglinks wurden nicht verändert."
        }
    }

    fun updateBankLoanSplit(transactionId: String, interest: Double?, principal: Double?, accept: Boolean, edited: Boolean = false) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            com.example.data.BankLoanAssignmentService(database.bankLoanAssignmentDao(), database.bankDao())
                .updateSplit(transactionId, interest, principal, accept, edited)
            _bankImportStatus.value = if (accept) "Zins-/Tilgungsvorschlag aktualisiert." else "Zins-/Tilgungsvorschlag abgelehnt."
        }
    }

    fun proposeBankRuleFromRecurringPattern(patternId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val pattern = bankRecurringAnalysis.value.patterns.firstOrNull { it.patternId == patternId } ?: return@launch
            if (pattern.occurrenceCount < com.example.data.BankRecurringThresholds.MIN_OCCURRENCES_FOR_PATTERN) {
                _bankImportStatus.value = "Für einen Regelvorschlag fehlen noch bestätigende Vorkommen."
                return@launch
            }
            val dao = database.bankLearningRuleDao()
            val ruleId = "rule-rec-" + com.example.data.BankTransactionIdentity.sha256(pattern.patternId).take(24)
            val existing = dao.getRule(ruleId)
            if (existing?.state == com.example.data.BankRuleState.ACTIVE) {
                _bankImportStatus.value = "Die passende Bankregel ist bereits aktiv."
                return@launch
            }
            val now = java.time.Instant.now().toString()
            val iban = pattern.normalizedCounterparty.removePrefix("iban:").takeIf { pattern.normalizedCounterparty.startsWith("iban:") }.orEmpty()
            val counterparty = pattern.normalizedCounterparty.takeUnless { it.startsWith("iban:") }.orEmpty()
            val terms = pattern.purposeFingerprint.split(' ').filter { it.length >= 3 }.take(6).joinToString("|")
            val direction = if (pattern.direction == com.example.data.RecurringDirection.INCOME)
                com.example.data.BankRuleDirection.INCOME else com.example.data.BankRuleDirection.EXPENSE
            dao.upsertRule(
                com.example.data.BankLearningRule(
                    ruleId = ruleId,
                    displayName = "Wiederkehrend: ${pattern.normalizedCounterparty.ifBlank { pattern.purposeFingerprint.ifBlank { "Bankzahlung" } }}",
                    enabled = false,
                    state = com.example.data.BankRuleState.PROPOSED,
                    ruleType = com.example.data.BankRuleType.COMBINED,
                    transactionDirection = direction,
                    counterpartyPattern = counterparty,
                    counterpartyIbanPattern = iban,
                    purposeTerms = terms,
                    amountMin = (pattern.typicalAmount - pattern.amountTolerance).coerceAtLeast(0.0),
                    amountMax = pattern.typicalAmount + pattern.amountTolerance,
                    currency = "EUR",
                    accountId = pattern.accountId,
                    propertyId = pattern.propertyId,
                    evidenceCount = pattern.occurrenceCount,
                    confidence = pattern.confidence,
                    source = com.example.data.BankRuleSource.USER_CREATED,
                    createdAt = existing?.createdAt?.ifBlank { now } ?: now,
                    updatedAt = now
                )
            )
            _bankImportStatus.value = "Regelvorschlag erstellt. Er ist deaktiviert und muss in Bankregeln ausdrücklich aktiviert werden."
        }
    }

    fun saveRecurringPattern(patternId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val detected = bankRecurringAnalysis.value.patterns.firstOrNull { it.patternId == patternId } ?: return@launch
            val existing = database.bankRecurringPatternDao().get(patternId)
            val now = java.time.Instant.now().toString()
            database.bankRecurringPatternDao().upsert(detected.toEntity(now).copy(createdAt = existing?.createdAt ?: now, enabled = existing?.enabled ?: true))
            _bankImportStatus.value = "Wiederkehrendes Muster gespeichert. Es erzeugt keine Buchung und keine Zahlung."
        }
    }

    fun setRecurringPatternEnabled(patternId: String, enabled: Boolean) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            database.bankRecurringPatternDao().setEnabled(patternId, enabled, java.time.Instant.now().toString())
        }
    }

    fun resetScanState() {
        _pendingBankTransactionId.value = null
        _scanState.value = ScanUiState.Idle
    }
    
    // UI screen state
    private val _currentScreen = MutableStateFlow(AppScreen.DASHBOARD)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    // Unlike currentScreen, this changes on every explicit primary-navigation click,
    // including reselecting the active tab. Only the UI subtree observes this reset.
    private val _primaryNavigationReset = MutableStateFlow(PrimaryNavigationReset())
    val primaryNavigationReset: StateFlow<PrimaryNavigationReset> = _primaryNavigationReset.asStateFlow()

    private val _selectedReceiptDetailId = MutableStateFlow<Int?>(null)
    val selectedReceiptDetailId: StateFlow<Int?> = _selectedReceiptDetailId.asStateFlow()
    private var receiptDetailReturnScreen: AppScreen = AppScreen.RECEIPTS_LIST

    // Scanner UI state
    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

data class AiSearchUiState(
    val isLoading: Boolean = false,
    val query: String = "",
    val result: com.example.api.AiSearchResult? = null,
    val error: String? = null
)

    // Search and filter state
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategoryFilter = MutableStateFlow<String?>(null)
    val selectedCategoryFilter: StateFlow<String?> = _selectedCategoryFilter.asStateFlow()

    private val _startDateFilter = MutableStateFlow<String?>(null)
    val startDateFilter: StateFlow<String?> = _startDateFilter.asStateFlow()

    private val _endDateFilter = MutableStateFlow<String?>(null)
    val endDateFilter: StateFlow<String?> = _endDateFilter.asStateFlow()

    private val _aiSearchState = MutableStateFlow(AiSearchUiState())
    val aiSearchState: StateFlow<AiSearchUiState> = _aiSearchState.asStateFlow()

    // Base filtered receipts
    private val baseFilteredReceipts: Flow<List<Receipt>> = combine(
        receipts,
        _searchQuery,
        _selectedCategoryFilter,
        _startDateFilter,
        _endDateFilter
    ) { list, query, filter, start, end ->
        list.filter { receipt ->
            val matchesQuery = query.isEmpty() || receipt.aussteller.contains(query, ignoreCase = true) ||
                    receipt.beschreibung.contains(query, ignoreCase = true) ||
                    receipt.kontoNr.contains(query) ||
                    receipt.hauptkategorie.contains(query, ignoreCase = true) ||
                    receipt.unterkategorie.contains(query, ignoreCase = true) ||
                    receipt.wohneinheit.contains(query, ignoreCase = true) ||
                    receipt.mieter.contains(query, ignoreCase = true)
            val matchesFilter = filter == null || receipt.hauptkategorie == filter
            val matchesStart = start == null || receipt.datum >= start
            val matchesEnd = end == null || receipt.datum <= end
            matchesQuery && matchesFilter && matchesStart && matchesEnd
        }
    }

    val filteredReceipts: StateFlow<List<Receipt>> = combine(
        baseFilteredReceipts,
        _aiSearchState
    ) { list: List<Receipt>, aiState: AiSearchUiState ->
        val matchingIds = aiState.result?.matchingReceiptIds
        if (matchingIds == null || matchingIds.isEmpty()) {
            list
        } else {
            list.filter { receipt -> matchingIds.contains(receipt.id.toLong()) }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val rentStatus = combine(
        wohneinheitenStatus,
        receipts
    ) { units, allReceipts ->
        // Assuming current month is 2026-07
        val currentYearMonth = "2026-07"
        units.map { unit ->
            val hasPaid = allReceipts.any {
                ReceiptUnitResolver.belongs(it, propertyMetadata.value?.propertyId.orEmpty(), unit, units) &&
                it.hauptkategorie == "Miete, Nebenkosten & Kaution" &&
                it.datum.startsWith(currentYearMonth)
            }
            unit to hasPaid
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    data class TaxReport(val income: Double, val expenses: Double, val profit: Double, val estimatedTax: Double)

    val taxReport = receipts.map { allReceipts ->
        val income = allReceipts.filter { it.hauptkategorie == "Miete, Nebenkosten & Kaution" }.sumOf { it.bruttobetrag }
        val expenses = allReceipts.filter { it.hauptkategorie != "Miete, Nebenkosten & Kaution" }.sumOf { it.bruttobetrag }
        val profit = (income - expenses).coerceAtLeast(0.0)
        // 30% flat estimate as placeholder
        val estimatedTax = profit * 0.30
        TaxReport(income, expenses, profit, estimatedTax)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TaxReport(0.0, 0.0, 0.0, 0.0)
    )

    fun generatePaymentReminder(unit: WohneinheitStatus): String {
        return """
            Zahlungserinnerung für Ihre Wohneinheit ${unit.label}
            
            Sehr geehrte/r Mieter/in ${unit.mieter},
            
            für die Wohneinheit ${unit.label} konnte bisher kein Zahlungseingang für die Kaltmiete in Höhe von ${unit.kaltmiete} EUR für den aktuellen Monat festgestellt werden.
            
            Wir bitten Sie, den ausstehenden Betrag zeitnah auf das unten genannte Konto zu überweisen.
            
            Sollte die Zahlung bereits erfolgt sein, betrachten Sie dieses Schreiben bitte als gegenstandslos.
            
            Mit freundlichen Grüßen,
            Ihre Hausverwaltung
        """.trimIndent()
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun performAiSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _aiSearchState.value = AiSearchUiState()
            return
        }
        viewModelScope.launch {
            _aiSearchState.value = AiSearchUiState(isLoading = true, query = trimmed)
            val currentList = receipts.value
            var result = withGeminiKey { key ->
                com.example.api.GeminiClient.answerNaturalLanguageQuery(trimmed, currentList, apiKeyOverride = key)
            }

            // Local fallback calculation if Gemini API returns null or key is missing
            if (result == null && currentList.isNotEmpty()) {
                val keywords = trimmed.lowercase().split(" ", ",", ";").filter { it.length > 2 }
                val matches = currentList.filter { r ->
                    keywords.any { kw ->
                        r.beschreibung.lowercase().contains(kw) ||
                        r.hauptkategorie.lowercase().contains(kw) ||
                        r.unterkategorie.lowercase().contains(kw) ||
                        r.aussteller.lowercase().contains(kw) ||
                        r.wohneinheit.lowercase().contains(kw) ||
                        r.mieter.lowercase().contains(kw)
                    }
                }
                val totalSum = matches.sumOf { it.bruttobetrag }
                val ids = matches.map { it.id.toLong() }
                val formattedSum = String.format(java.util.Locale.GERMANY, "%.2f €", totalSum)
                val fallbackAnswer = if (matches.isNotEmpty()) {
                    "Auswertung für '$trimmed': Insgesamt $formattedSum verteilt auf ${matches.size} Belege."
                } else {
                    "Keine passenden Belege für '$trimmed' gefunden."
                }
                result = com.example.api.AiSearchResult(
                    answer = fallbackAnswer,
                    totalAmount = if (matches.isNotEmpty()) totalSum else null,
                    matchingReceiptIds = ids
                )
            }

            if (result != null) {
                _aiSearchState.value = AiSearchUiState(isLoading = false, query = trimmed, result = result)
            } else {
                _aiSearchState.value = AiSearchUiState(
                    isLoading = false,
                    query = trimmed,
                    error = "Noch keine Belege vorhanden."
                )
            }
        }
    }

    fun clearAiSearch() {
        _aiSearchState.value = AiSearchUiState()
    }

    fun setCategoryFilter(filter: String?) {
        _selectedCategoryFilter.value = filter
    }
    
    fun setDateRangeFilter(start: String?, end: String?) {
        _startDateFilter.value = start
        _endDateFilter.value = end
    }
    
    // DATEV Audit Runs
    val allAuditRuns: StateFlow<List<com.example.data.ExportAuditRun>> = repository.allAuditRuns.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Active Kanzleiprofil State
    private val _activeDatevProfile = MutableStateFlow<com.example.data.DatevProfile>(
        com.example.util.DatevProfileService.getActiveProfile(getApplication())
    )
    val activeDatevProfile: StateFlow<com.example.data.DatevProfile> = _activeDatevProfile.asStateFlow()

    fun updateActiveDatevProfile(profile: com.example.data.DatevProfile) {
        _activeDatevProfile.value = profile
        com.example.util.DatevProfileService.saveActiveProfile(getApplication(), profile)
        recalculateWizardStepData()
    }

    // Wizard Step State (1 to 6)
    private val _wizardStep = MutableStateFlow(1)
    val wizardStep: StateFlow<Int> = _wizardStep.asStateFlow()

    fun setWizardStep(step: Int) {
        _wizardStep.value = step.coerceIn(1, 6)
        recalculateWizardStepData()
    }

    // Wizard Filters
    private val _wizardUnitFilter = MutableStateFlow("ALLE")
    val wizardUnitFilter: StateFlow<String> = _wizardUnitFilter.asStateFlow()

    private val _wizardYearFilter = MutableStateFlow(java.time.LocalDate.now().year.toString())
    val wizardYearFilter: StateFlow<String> = _wizardYearFilter.asStateFlow()

    private val _wizardCategoryTypeFilter = MutableStateFlow("ALLE")
    val wizardCategoryTypeFilter: StateFlow<String> = _wizardCategoryTypeFilter.asStateFlow()

    private val _wizardExcludeAlreadyExported = MutableStateFlow(true)
    val wizardExcludeAlreadyExported: StateFlow<Boolean> = _wizardExcludeAlreadyExported.asStateFlow()

    private val _wizardAllowUnverifiedOverride = MutableStateFlow(false)
    val wizardAllowUnverifiedOverride: StateFlow<Boolean> = _wizardAllowUnverifiedOverride.asStateFlow()

    private val _wizardTargetFormat = MutableStateFlow("FULL_ZIP") // FULL_ZIP, EXTF_CSV, CONTROL_CSV
    val wizardTargetFormat: StateFlow<String> = _wizardTargetFormat.asStateFlow()

    fun setWizardFilters(
        unit: String = _wizardUnitFilter.value,
        year: String = _wizardYearFilter.value,
        categoryType: String = _wizardCategoryTypeFilter.value,
        excludeExported: Boolean = _wizardExcludeAlreadyExported.value,
        allowUnverified: Boolean = _wizardAllowUnverifiedOverride.value,
        targetFormat: String = _wizardTargetFormat.value
    ) {
        _wizardUnitFilter.value = unit
        _wizardYearFilter.value = year
        _wizardCategoryTypeFilter.value = categoryType
        _wizardExcludeAlreadyExported.value = excludeExported
        _wizardAllowUnverifiedOverride.value = allowUnverified
        _wizardTargetFormat.value = targetFormat
        recalculateWizardStepData()
    }

    // Computed Wizard Data
    private val _wizardMappedRecords = MutableStateFlow<List<com.example.data.BookingRecord>>(emptyList())
    val wizardMappedRecords: StateFlow<List<com.example.data.BookingRecord>> = _wizardMappedRecords.asStateFlow()

    private val _wizardExcludedReceipts = MutableStateFlow<List<Receipt>>(emptyList())
    val wizardExcludedReceipts: StateFlow<List<Receipt>> = _wizardExcludedReceipts.asStateFlow()

    private val _wizardExclusionReasons = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val wizardExclusionReasons: StateFlow<Map<String, List<String>>> =
        _wizardExclusionReasons.asStateFlow()

    private val _wizardIncludedReceipts = MutableStateFlow<List<Receipt>>(emptyList())
    val wizardIncludedReceipts: StateFlow<List<Receipt>> = _wizardIncludedReceipts.asStateFlow()

    private val _wizardValidationReport = MutableStateFlow<com.example.util.ValidationReport?>(null)
    val wizardValidationReport: StateFlow<com.example.util.ValidationReport?> = _wizardValidationReport.asStateFlow()

    private val _lastExportResult = MutableStateFlow<com.example.util.AdvisorPackageResult?>(null)
    val lastExportResult: StateFlow<com.example.util.AdvisorPackageResult?> = _lastExportResult.asStateFlow()

    fun recalculateWizardStepData(
        allRecs: List<Receipt> = receipts.value
    ) {
        val profile = _activeDatevProfile.value
        val unitFilter = _wizardUnitFilter.value
        val yearFilter = _wizardYearFilter.value
        val typeFilter = _wizardCategoryTypeFilter.value
        val duplicateInternalIds =
            com.example.util.DatevReceiptEligibility.duplicateInternalIds(allRecs)

        val included = mutableListOf<Receipt>()
        val excluded = mutableListOf<Receipt>()
        val exclusionReasons = linkedMapOf<String, List<String>>()
        val currentBankLinks = bankReceiptLinks.value
        val currentBankTransactions = bankTransactions.value

        allRecs.forEach { receipt ->
            val reasons = mutableListOf<String>()
            receiptIdentityError(receipt)?.let { reasons += it }

            if (unitFilter != "ALLE") {
                val property = properties.value.firstOrNull { it.propertyId == receipt.propertyId }
                val resolvedUnitId = receipt.unitId.ifBlank {
                    property?.let { metadata ->
                        getWohneinheitenForProperty(metadata)
                            .singleOrNull { it.name == receipt.wohneinheit }
                            ?.let { PropertyUnitScopedData.stableUnitId(metadata.propertyId, it) }
                    }.orEmpty()
                }
                if (resolvedUnitId != unitFilter) {
                    reasons += "Wohneinheit entspricht nicht dem gewählten Filter."
                }
            }
            if (yearFilter != "ALLE" && !receipt.datum.startsWith(yearFilter)) {
                reasons += "Belegdatum liegt außerhalb des gewählten Jahres."
            }
            if (typeFilter == "EINNAHMEN" &&
                !receipt.hauptkategorie.contains("Einnahmen", true) &&
                !receipt.hauptkategorie.contains("Miete", true)
            ) {
                reasons += "Beleg ist keine Einnahme."
            }
            if (typeFilter == "AUSGABEN" &&
                (receipt.hauptkategorie.contains("Einnahmen", true) ||
                    receipt.hauptkategorie.contains("Miete", true))
            ) {
                reasons += "Beleg ist keine Ausgabe."
            }
            reasons += com.example.util.DatevReceiptEligibility.issues(receipt)
                .map { it.message }
            reasons += com.example.data.BankLinkedReceiptDatevPolicy.exclusions(
                receipt = receipt,
                links = currentBankLinks,
                transactions = currentBankTransactions
            ).map { "${it.code}: ${it.message}" }
            if (receipt.internalId.trim() in duplicateInternalIds) {
                reasons += "Stabile Beleg-ID kommt mehrfach vor; Export ist bis zur Dublettenbereinigung blockiert."
            }
            if (_wizardTargetFormat.value == "FULL_ZIP" &&
                com.example.util.DatevOriginalAttachmentPolicy.resolve(receipt) == null
            ) {
                reasons += "Originalbeleg ist lokal nicht verfügbar oder hat ein nicht unterstütztes Format."
            }

            if (reasons.isEmpty()) {
                included += withCurrentUnitName(receipt)
            } else {
                excluded += receipt
                exclusionReasons[com.example.util.DatevReceiptEligibility.key(receipt)] =
                    reasons.distinct()
            }
        }

        val bookingRecords = included.flatMap { receipt ->
            com.example.util.DatevMappingService.mapReceiptToBookingRecords(receipt, profile)
        }

        val report = com.example.util.BookingValidationService.validateRecords(
            records = bookingRecords,
            profile = profile,
            // DATEV packages must never contain unverified accounting proposals.
            allowUnverifiedExport = false
        )

        _wizardIncludedReceipts.value = included
        _wizardMappedRecords.value = bookingRecords
        _wizardExcludedReceipts.value = excluded
        _wizardExclusionReasons.value = exclusionReasons
        _wizardValidationReport.value = report
    }

    internal fun wizardYearOptions(allRecs: List<Receipt> = receipts.value): List<String> =
        allRecs.mapNotNull { receipt ->
            receipt.datum.take(4).toIntOrNull()
                ?.takeIf { receipt.datum.length >= 10 && runCatching { java.time.LocalDate.parse(receipt.datum) }.isSuccess }
        }.distinct().sortedDescending().map(Int::toString).ifEmpty {
            listOf(java.time.LocalDate.now().year.toString())
        }

    internal fun wizardUnitOptions(): List<Pair<String, String>> =
        properties.value.flatMap { property ->
            getWohneinheitenForProperty(property).map { unit ->
                PropertyUnitScopedData.stableUnitId(property.propertyId, unit) to
                    listOf(property.name.ifBlank { property.propertyId }, unit.label.ifBlank { unit.name }).joinToString(" · ")
            }
        }.distinctBy { it.first }

    internal fun buildAdvisorAnnualSummaryForExport(
        context: Context,
        year: Int,
        currentReceipts: List<Receipt> = propertyReceipts.value,
        currentMetadata: PropertyMetadata = propertyMetadata.value ?: PropertyMetadata(),
        currentLoans: List<com.example.data.Loan> = loans.value,
        currentUnits: List<WohneinheitStatus> = _wohneinheitenStatus.value
    ): com.example.util.AdvisorAnnualSummary = buildAdvisorAnnualSummary(
        context = context.applicationContext,
        year = year,
        receipts = currentReceipts,
        metadata = currentMetadata,
        loans = currentLoans,
        units = currentUnits
    )

    suspend fun executeWizardExport(
        context: Context
    ): com.example.util.AdvisorPackageResult? {
      com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
        val currentReceipts = database.receiptDao().getAllReceiptsList()
        recalculateWizardStepData(currentReceipts)
        val records = _wizardMappedRecords.value
        val excluded = _wizardExcludedReceipts.value
        val profile = _activeDatevProfile.value
        val report = _wizardValidationReport.value ?: return null
        val outputFormat = _wizardTargetFormat.value
        val outputPeriod = _wizardYearFilter.value
        if (!report.isValidForExport || records.isEmpty()) {
            DiagnosticLog.w("ReceiptViewModel", "DATEV export blocked by validation policy")
            return null
        }
        val selectedYear = outputPeriod.toIntOrNull()
        if (outputFormat == "FULL_ZIP" && selectedYear == null) {
            DiagnosticLog.w("ReceiptViewModel", "Steuerberaterpaket benötigt ein eindeutig ausgewähltes Steuerjahr")
            return null
        }

        val allProperties = database.propertyDao().getAllProperties()
        val allLoans = database.loanDao().getAllLoans()
        val unitsByProperty = allProperties.associate { property ->
            property.propertyId to getWohneinheitenForProperty(property)
        }
        val exportReceipts = _wizardIncludedReceipts.value
        val packageResult = if (outputFormat == "EXTF_CSV") {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                com.example.util.DatevCsvOutput.create(context, records, profile, report, outputPeriod)
            }
        } else com.example.util.AdvisorPackageBuilder.buildPackage(
            context = context,
            records = records,
            includedReceipts = exportReceipts,
            excludedReceipts = excluded,
            includeOriginals = outputFormat == "FULL_ZIP",
            profile = profile,
            validationReport = report,
            periodSummary = outputPeriod,
            originalDocuments = repository.getAllManagedDocuments(),
            annualSummary = selectedYear?.let { year ->
                buildAdvisorPortfolioAnnualSummary(
                    context = context.applicationContext,
                    year = year,
                    receipts = exportReceipts,
                    properties = allProperties,
                    loans = allLoans,
                    unitsByProperty = unitsByProperty
                )
            }
        )

        _lastExportResult.value = packageResult

        // Audit Run Record
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            val auditRun = com.example.data.ExportAuditRun(
                exportlaufId = packageResult.exportId,
                timestamp = System.currentTimeMillis(),
                user = profile.mandantenName,
                propertyName = if (records.map { it.objektId }.filter(String::isNotBlank).distinct().size > 1) "Portfolio" else records.firstOrNull()?.objektId.orEmpty(),
                periodStart = "$outputPeriod-01-01",
                periodEnd = "$outputPeriod-12-31",
                filterSummary = "Objekte: ${records.map { it.objektId }.filter(String::isNotBlank).distinct().joinToString()}, Wohneinheit-ID: ${_wizardUnitFilter.value}, Typ: ${_wizardCategoryTypeFilter.value}",
                exportierteReceiptIdsJson = org.json.JSONArray(
                    records.map { it.receiptId }
                        .distinct()
                        .mapNotNull { receiptId ->
                            receipts.value.firstOrNull { it.id == receiptId }
                                ?.internalId
                                ?.takeIf(String::isNotBlank)
                        }
                ).toString(),
                kanzleiprofilNameVersion = "${profile.profileName} v${profile.version}",
                zipFileName = packageResult.outputFile.name,
                zipFileSizeBytes = packageResult.outputFile.length(),
                zipSha256 = packageResult.sha256Checksum,
                status = if (outputFormat != "FULL_ZIP" || packageResult.advisorStatus == "BEREIT FÜR STEUERBERATER") "SUCCESS" else "CREATED_NOT_READY",
                totalAmount = packageResult.totalAmountEur,
                bookingCount = packageResult.totalRecords,
                warningsCount = packageResult.warningsCount,
                logMessage = if (outputFormat != "FULL_ZIP" || packageResult.advisorStatus == "BEREIT FÜR STEUERBERATER")
                    "Erfolgreich exportiert mit ${packageResult.totalRecords} Buchungssätzen."
                else "Paket technisch erstellt, fachlich aber noch nicht bereit: ${packageResult.advisorStatus}."
            )

            repository.insertAuditRun(auditRun)

            // A technically generated advisor ZIP is not automatically a fachlich freigegebener export.
            val exportIsFinal = outputFormat != "FULL_ZIP" ||
                packageResult.advisorStatus == "BEREIT FÜR STEUERBERATER"
            if (exportIsFinal) {
                val distinctReceiptIds = records.map { it.receiptId }.distinct()
                val updatedList = receipts.value.map { r ->
                    if (distinctReceiptIds.contains(r.id)) {
                        r.copy(exportStatus = "EXPORTIERT", exportlaufId = packageResult.exportId)
                    } else {
                        r
                    }
                }
                repository.insertAll(updatedList)
            }
        }

        _wizardStep.value = 6
        return packageResult
      }
    }

    // DATEV Export State
    private val _exportWithAttachments = MutableStateFlow(false)
    val exportWithAttachments: StateFlow<Boolean> = _exportWithAttachments.asStateFlow()
    private val _exportChartType = MutableStateFlow("SKR03")
    val exportChartType: StateFlow<String> = _exportChartType.asStateFlow()

    fun setExportOptions(withAttachments: Boolean, chartType: String) {
        _exportWithAttachments.value = withAttachments
        _exportChartType.value = chartType
    }

    fun exportToDatev(
        receipts: List<Receipt>, 
        context: Context, 
        withAttachments: Boolean, 
        chartType: String = "SKR03",
        format: String = "ZIP", // "ZIP", "CSV", "XML", or "PDF"
        beraterNummer: String = "",
        mandantenNummer: String = "",
        mandantenName: String = "",
        wirtschaftsjahr: Int = java.time.LocalDate.now().year
    ): File? {
      com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
        val metaName = propertyMetadata.value?.name.orEmpty()
        val propName = metaName
        val propShort = metaName.take(15)
        val activeProfile = activeDatevProfile.value

        if (receipts.any { receiptIdentityError(it) != null }) {
            DiagnosticLog.w("ReceiptViewModel", "DATEV export blocked by inconsistent unit identity")
            return null
        }
        val exportReceipts = receipts.map(::withCurrentUnitName)

        val bankDatevExclusions = receipts.flatMap { receipt ->
            com.example.data.BankLinkedReceiptDatevPolicy.exclusions(
                receipt = receipt,
                links = bankReceiptLinks.value,
                transactions = bankTransactions.value
            ).map { exclusion -> "${exclusion.code}: ${exclusion.message}" }
        }
        if (bankDatevExclusions.isNotEmpty()) {
            DiagnosticLog.w("ReceiptViewModel", "DATEV export blocked by bank classification")
            return null
        }

        val config = com.example.util.DatevConfig(
            beraterNummer = beraterNummer.ifBlank { activeProfile.beraterNummer },
            mandantenNummer = mandantenNummer.ifBlank { activeProfile.mandantenNummer },
            mandantenName = mandantenName.ifBlank { activeProfile.mandantenName },
            wirtschaftsjahr = wirtschaftsjahr,
            chartType = chartType,
            propertyName = propName,
            propertyShort = propShort
        )

        return try {
            when (format) {
                "ZIP" -> {
                    com.example.util.DatevExporter.createDatevZipPackage(context, exportReceipts, config)
                }
                "CSV" -> {
                    if (withAttachments) {
                        com.example.util.DatevExporter.createDatevZipPackage(context, exportReceipts, config)
                    } else {
                        val csvContent = com.example.util.DatevExporter.generateBuchungsstapelCsv(exportReceipts, config)
                        val csvFile = File(context.cacheDir, "EXTF_Buchungsstapel_${wirtschaftsjahr}.csv")
                        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
                        java.io.FileOutputStream(csvFile).use { fos ->
                            fos.write(bom)
                            fos.write(csvContent.toByteArray(Charsets.UTF_8))
                        }
                        csvFile
                    }
                }
                "XML" -> {
                    val xmlContent = com.example.util.DatevExporter.generateDocumentXml(receipts, config)
                    val xmlFile = File(context.cacheDir, "document.xml")
                    xmlFile.writeText(xmlContent, Charsets.UTF_8)
                    xmlFile
                }
                else -> { // "PDF"
                    if (withAttachments) {
                        com.example.util.DatevExporter.createDatevZipPackage(context, receipts, config)
                    } else {
                        val pdfFile = File(context.cacheDir, "datev_export.pdf")
                        val document = android.graphics.pdf.PdfDocument()
                        val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create()
                        val page = document.startPage(pageInfo)
                        val canvas = page.canvas

                        val titlePaint = android.graphics.Paint().apply {
                            color = 0xFF0F172A.toInt()
                            textSize = 14f
                            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
                            isAntiAlias = true
                        }
                        val textPaint = android.graphics.Paint().apply {
                            color = 0xFF334155.toInt()
                            textSize = 9f
                            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.NORMAL)
                            isAntiAlias = true
                        }

                        canvas.drawText("DATEV Export ($chartType - $wirtschaftsjahr)", 40f, 50f, titlePaint)
                        var yPos = 80f
                        receipts.forEach { r ->
                            if (yPos <= 800f) {
                                canvas.drawText("${DateFormatUtils.safeFormat(r.datum)} | ${r.aussteller} | ${r.kontoNr} | ${r.bruttobetrag} EUR | ${r.beschreibung}", 40f, yPos, textPaint)
                                yPos += 16f
                            }
                        }
                        document.finishPage(page)
                        java.io.FileOutputStream(pdfFile).use { fos -> document.writeTo(fos) }
                        document.close()
                        pdfFile
                    }
                }
            }
        } catch (e: Exception) {
            DiagnosticLog.e("ReceiptViewModel", "Error exporting to DATEV")
            null
        }
      }
    }

    fun exportToPdf(context: Context, taxYear: Int, includeTaxAdvisorSummary: Boolean = false): File? {
      com.example.data.OfflineBackupCoordinator.shared.beginWrite().use {
        val currentReceipts = receipts.value
        val currentMeta = propertyMetadata.value
        return PdfExporter.exportReceiptsToPdf(context, taxYear, currentReceipts, currentMeta, includeTaxAdvisorSummary)
      }
    }

    // Preloaded templates for mock scanning
    val mockTemplates = listOf(
        MockReceiptTemplate(
            title = "OBI Baumarkt (Farbe & Malerzubehör)",
            filename = "obi_farbe.png",
            text = """
                OBI BAUMARKT MUSTERSTADT
                Datum: 2025-10-15  Uhrzeit: 14:22
                Kassennummer: 04  Bon-Nr: 99812
                --------------------------------------
                1x ALPINA WEISS 10L          49.99 EUR
                2x MALERSET PROFI            18.50 EUR  (37.00 EUR)
                3x ABDECKFOLIE 20QM           3.50 EUR  (10.50 EUR)
                1x SCHLEIFPAPIER SET          8.90 EUR
                --------------------------------------
                SUMME                        106.39 EUR
                Gegeben Bar                 110.00 EUR
                Rückgeld                      3.61 EUR
                Vielen Dank für Ihren Einkauf!
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "Hornbach (Laminat & Trittschall)",
            filename = "hornbach_boden.png",
            text = """
                HORNBACH Baumarkt AG
                Musterstrasse 42, 12345 Musterstadt
                Datum: 2025-11-08  Uhrzeit: 10:15
                --------------------------------------
                40x LAMINAT EICHE NATUR   14.95 EUR/QM  (598.00 EUR)
                5x TRITTSCHALLDAEMMUNG    19.99 EUR     (99.95 EUR)
                8x SOCKELLEISTE 2M         6.50 EUR     (52.00 EUR)
                1x MONTAGEKLEBER PROFI     8.50 EUR
                --------------------------------------
                NETTO-BETRAG                637.35 EUR
                MwSt. 19%                   121.10 EUR
                GESAMT-BETRAG               758.45 EUR
                GEZAHLT MIT EC-KARTE
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "Bauhaus (Duschkabine Sanitär)",
            filename = "bauhaus_dusche.png",
            text = """
                BAUHAUS GMBH & CO. KG
                Musterstadt West
                Datum: 2025-12-05  Uhrzeit: 16:45
                --------------------------------------
                1x DUSCHKABINE GLAS         649.00 EUR
                1x THERMOSTATBATTERIE DUSCHE 189.00 EUR
                2x SILIKON KLAR 310ML        12.50 EUR  (25.00 EUR)
                2x FLIESENKLEBER 25KG        13.50 EUR  (27.00 EUR)
                --------------------------------------
                SUMME                       890.00 EUR
                KREDIKARTENZAHLUNG MAESTRO
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "Notar Dr. Müller (Kaufvertrag)",
            filename = "notar_kaufvertrag.png",
            text = """
                Notariat Dr. Joachim Müller
                Kaiserstraße 10, 12345 Musterstadt
                Rechnung Nr: RE-2025-1008
                Datum: 2025-10-05  Uhrzeit: 11:30
                --------------------------------------
                Kostenrechnung gem. GNotKG
                Beurkundung Kaufvertrag vom 01.10.2025
                Geschäftswert: 250.000,00 EUR
                
                1. Gebühr KV Nr. 21100 (2.0)     2.150,00 EUR
                2. Schreibauslagen                   35,00 EUR
                3. Post- und Tel.-Gebühren           20,00 EUR
                --------------------------------------
                Netto-Kosten                 2.205,00 EUR
                MwSt. 19%                      418.95 EUR
                RECHNUNGSBETRAG              2.623.95 EUR
                Zahlbar innerhalb von 14 Tagen.
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "Notar Dr. Müller (Grundschuld)",
            filename = "notar_grundschuld.png",
            text = """
                Notariat Dr. Joachim Müller
                Kaiserstraße 10, 12345 Musterstadt
                Rechnung Nr: RE-2025-1014
                Datum: 2025-10-12  Uhrzeit: 14:15
                --------------------------------------
                Kostenrechnung gem. GNotKG
                Beurkundung Grundschuldbestellung
                Geschäftswert: 200.000,00 EUR
                
                1. Gebühr KV Nr. 21200 (1.0)       580,00 EUR
                2. Nebenauslagen                     15,00 EUR
                --------------------------------------
                Netto                        595,00 EUR
                MwSt. 19%                    113.05 EUR
                RECHNUNGSBETRAG              708.05 EUR
                Grundschuldbestellung für Darlehen Sparkasse.
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "Aral Tankstelle (Fahrtenbuch)",
            filename = "aral_tankbeleg.png",
            text = """
                Aral Tankstelle GmbH
                Hauptstrasse 100, 12345 Musterstadt
                Datum: 2025-10-15  Uhrzeit: 13:50
                --------------------------------------
                Super E10  45.20 Liter * 1.769 EUR
                GESAMT-BETRAG                79.96 EUR
                Enthaltene MwSt. 19%         12.77 EUR
                Vielen Dank für Ihren Besuch!
            """.trimIndent()
        ),
        MockReceiptTemplate(
            title = "IKEA Musterstadt (Küche Sanierung)",
            filename = "ikea_kueche.png",
            text = """
                IKEA DEUTSCHLAND GMBH
                Datum: 2026-01-10 Uhrzeit: 12:45
                --------------------------------------
                METOD KORPUS SCHRANK         85.00 EUR
                RINGHULT FRONT WEISS        45.00 EUR
                MAXIMERA SCHUBLADE HOCH     60.00 EUR
                EKBACKEN ARBEITSPLATTE      79.00 EUR
                --------------------------------------
                SUMME                       269.00 EUR
                KARTENZAHLUNG (PIN)
            """.trimIndent()
        )
    )

    // Anlage V Checklist Check
    val anlageVCompleteness: StateFlow<Map<String, Boolean>> = receipts.combine(propertyMetadata) { list, meta ->
        val requiredCategories = mapOf(
            "Grundsteuer" to "Sonstige Ausgaben",
            "Gebäudeversicherung" to "Finanzierung, Kredite & Versicherungen",
            "Instandhaltung/Sanierung" to "Renovierungs- / Reparaturkosten & Investitionen",
            "Schuldzinsen" to "Finanzierung, Kredite & Versicherungen",
            "Verwaltungskosten" to "Sonstige Ausgaben"
        )
        requiredCategories.mapValues { (_, category) ->
            list.any { it.hauptkategorie == category }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyMap()
    )

    fun navigateToPrimaryDestination(destination: AppScreen) {
        require(destination in PRIMARY_NAVIGATION_SCREENS) { "Kein Hauptziel: $destination" }
        // Clear navigation context, never persisted data or the selected property.
        _pendingBankTransactionId.value = null
        _bankTransactionDetailsReturnId.value = null
        _selectedReceiptDetailId.value = null
        receiptDetailReturnScreen = AppScreen.RECEIPTS_LIST
        bankDetailEntryReturnScreen = null
        datevReturnScreen = AppScreen.MORE
        setScreen(destination)
        if (destination == AppScreen.ADD_RECEIPT) _receiptCreationPropertyId.value = null
        _primaryNavigationReset.value = PrimaryNavigationReset(
            generation = _primaryNavigationReset.value.generation + 1,
            destination = destination
        )
    }

    fun setScreen(screen: AppScreen) {
        if (screen == AppScreen.ADD_RECEIPT) {
            _receiptCreationPropertyId.value = if (_currentScreen.value == AppScreen.PROPERTIES)
                propertyMetadata.value?.propertyId else null
        }
        if (screen !in setOf(AppScreen.BANK, AppScreen.RECEIPT_DETAIL, AppScreen.ADD_RECEIPT)) {
            bankDetailEntryReturnScreen = null
        }
        if (screen != AppScreen.ADD_RECEIPT) {
            _pendingBankTransactionId.value = null
        }
        if (screen != AppScreen.BANK) {
            _bankTransactionDetailsReturnId.value = null
        }
        if (screen != AppScreen.RECEIPT_DETAIL) {
            _selectedReceiptDetailId.value = null
        }
        _currentScreen.value = screen
        _scanState.value = ScanUiState.Idle
    }

    private var datevReturnScreen = AppScreen.MORE

    fun openDatevExport() {
        datevReturnScreen = _currentScreen.value
        _wizardYearFilter.value = wizardYearOptions().firstOrNull()
            ?: java.time.LocalDate.now().year.toString()
        _wizardUnitFilter.value = "ALLE"
        setWizardStep(1)
        setScreen(AppScreen.DATEV_EXPORT)
    }

    fun closeDatevExport() {
        setScreen(datevReturnScreen)
    }

    fun openReceiptDetail(
        receiptId: Int,
        returnTo: AppScreen = _currentScreen.value,
        bankTransactionId: String? = null
    ) {
        receiptDetailReturnScreen = if (returnTo == AppScreen.RECEIPT_DETAIL) AppScreen.RECEIPTS_LIST else returnTo
        if (returnTo == AppScreen.BANK && !bankTransactionId.isNullOrBlank()) {
            _bankTransactionDetailsReturnId.value = bankTransactionId
        }
        _selectedReceiptDetailId.value = receiptId
        _currentScreen.value = AppScreen.RECEIPT_DETAIL
    }

    fun closeReceiptDetail() {
        _selectedReceiptDetailId.value = null
        _currentScreen.value = receiptDetailReturnScreen
    }

    fun returnFromBankReceiptCreation() {
        val transactionId = _pendingBankTransactionId.value
        _pendingBankTransactionId.value = null
        _scanState.value = ScanUiState.Idle
        if (transactionId.isNullOrBlank()) {
            _bankTransactionDetailsReturnId.value = null
            _currentScreen.value = AppScreen.DASHBOARD
        } else {
            _bankTransactionDetailsReturnId.value = transactionId
            _currentScreen.value = AppScreen.BANK
        }
    }

    private var bankDetailEntryReturnScreen: AppScreen? = null

    fun openBankTransactionDetails(transactionId: String) {
        val origin = _currentScreen.value
        setScreen(AppScreen.BANK)
        bankDetailEntryReturnScreen = origin.takeIf { it != AppScreen.BANK }
        _bankTransactionDetailsReturnId.value = transactionId
    }

    fun closeBankTransactionDetailsEntry(): Boolean {
        val origin = bankDetailEntryReturnScreen ?: return false
        bankDetailEntryReturnScreen = null
        setScreen(origin)
        return true
    }

    fun consumeBankTransactionDetailsReturn() {
        _bankTransactionDetailsReturnId.value = null
    }

    fun selectProperty(propertyId: String) {
        _selectedPropertyId.value = propertyId
        sharedPrefs.edit().putString("selected_property_id", propertyId).apply()
    }

    private fun validateLoanWrite(loan: com.example.data.Loan) = LoanInputValidation.validateWrite(loan)

    fun createProperty(metadata: PropertyMetadata, units: List<WohneinheitStatus>, loan: com.example.data.Loan? = null) {
        val validation = runCatching {
            com.example.data.validateBackupProperty(metadata)
            units.forEach { com.example.data.NumericWriteBoundary.float(it.kaltmiete); com.example.data.NumericWriteBoundary.float(it.wohnflaeche) }
            loan?.let(::validateLoanWrite)
            com.example.data.UnitIdentity.encode(units.map { com.example.data.UnitIdentity.Entry(
                it.unitId.ifBlank { com.example.data.StableDocumentIdentity.legacyUnitId(metadata.propertyId, it.name) }, it.name) })
        }
        if (validation.isFailure) { _driveSyncStatus.value = validation.exceptionOrNull()?.message ?: "Bitte Eingaben prüfen."; return }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val propertyId = metadata.propertyId.ifBlank { java.util.UUID.randomUUID().toString() }
            val stored = metadata.copy(id = repository.nextPropertyId(), propertyId = propertyId,
                wohneinheiten = com.example.data.UnitIdentity.encode(units.map {
                    com.example.data.UnitIdentity.Entry(it.unitId.ifBlank { com.example.data.StableDocumentIdentity.legacyUnitId(propertyId, it.name) }, it.name)
                }))
            val unitPrefs = com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")
            units.forEachIndexed { index, unit ->
                val stableId = unit.unitId.ifBlank { com.example.data.StableDocumentIdentity.legacyUnitId(propertyId, unit.name) }
                val prefix = scopedUnitPrefix(propertyId, stableId)
                unitPrefs.edit()
                    .putString(prefix + "id", stableId)
                    .putString(prefix + "label", unit.label)
                    .putString(prefix + "status", unit.status)
                    .putString(prefix + "mieter", unit.mieter)
                    .putFloat(prefix + "rent", com.example.data.NumericWriteBoundary.float(unit.kaltmiete))
                    .putFloat(prefix + "area", com.example.data.NumericWriteBoundary.float(unit.wohnflaeche))
                    .putString(prefix + "start", unit.mietvertragsstart)
                    .putString("property_${propertyId}_unit_id_index_$index", stableId)
                    .apply()
            }
            repository.updatePropertyMetadata(stored)
            loan?.let { database.loanDao().upsertLoan(it.copy(propertyId = propertyId)) }
            selectProperty(propertyId)
        }
    }

    internal suspend fun prepareManagedDocumentBooking(documentId: String): Int? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            com.example.data.ManagedDocumentBookingPreparation(getApplication(), database, repository).prepare(documentId).id
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            _documentOperationStatus.value = e.message ?: "Der Buchungsbeleg konnte nicht vorbereitet werden."
            null
        }
    }

    fun importManagedDocument(uri: android.net.Uri, unitId: String? = null, propertyId: String? = null) {
        // Freeze the chosen scope before asynchronous IO; a later global selection must not move the import.
        val targetPropertyId = propertyId ?: propertyMetadata.value?.propertyId.orEmpty()
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _documentOperationStatus.value = "Dokument wird geprüft …"
            val property = database.propertyDao().getPropertyByPropertyId(targetPropertyId)
            if (property == null || (unitId != null && getWohneinheitenForProperty(property).none { it.unitId == unitId })) {
                _documentOperationStatus.value = "Bitte eine vorhandene Immobilie und eine zugehörige Wohneinheit auswählen."
                return@launch
            }
            when (val result = managedDocumentService.prepareImport(uri, property, unitId)) {
                is com.example.data.ManagedDocumentImportResult.Imported -> {
                    _documentOperationStatus.value = "Dokument importiert. OCR und KI-Zuordnung laufen …"
                    val analyzed = analyzeDocumentForReview(result.document.documentId)
                    val driveSynced = tryAutoSyncManagedDocument(result.document.documentId)
                    if (analyzed) {
                        _documentOperationStatus.value = if (driveSynced) {
                            "Dokument in Drive gesichert. Erkannte Daten müssen vor der Übernahme geprüft werden."
                        } else {
                            "Erkannte Daten müssen vor der Übernahme geprüft werden."
                        }
                    } else {
                        _documentOperationStatus.value = if (driveSynced) {
                            "Dokument und OCR-Text gespeichert und in Drive gesichert. KI-Analyse derzeit nicht verfügbar."
                        } else {
                            "Dokument und OCR-Text gespeichert. KI-Analyse derzeit nicht verfügbar."
                        }
                    }
                }
                is com.example.data.ManagedDocumentImportResult.ExactDuplicate ->
                    _documentOperationStatus.value = "Identisches Original bereits vorhanden: ${result.existing.title}"
                is com.example.data.ManagedDocumentImportResult.PossibleDuplicate -> {
                    pendingDocumentDuplicateUri = uri
                    _pendingDocumentDuplicate.value = result.candidate to result.existing
                    _documentOperationStatus.value = "Mögliche Dublette gefunden. Bitte entscheiden."
                }
                is com.example.data.ManagedDocumentImportResult.Error -> _documentOperationStatus.value = result.message
            }
        }
    }

    fun setDocumentOperationStatus(message: String) {
        _documentOperationStatus.value = message
    }

    fun resolvePossibleDocumentDuplicate(useExisting: Boolean, keepSeparate: Boolean = false) {
        val pending = _pendingDocumentDuplicate.value ?: return
        val uri = pendingDocumentDuplicateUri
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            when {
                useExisting -> _documentOperationStatus.value = "Vorhandenes Dokument wird weiterverwendet."
                keepSeparate && uri != null -> {
                    val result = managedDocumentService.persistPossibleDuplicate(pending.first, uri)
                    if (result is com.example.data.ManagedDocumentImportResult.Imported) {
                        analyzeDocumentForReview(result.document.documentId)
                        val driveSynced = tryAutoSyncManagedDocument(result.document.documentId)
                        _documentOperationStatus.value = if (driveSynced) {
                            "Dokument separat importiert, in Drive gesichert und zur Prüfung vorbereitet."
                        } else {
                            "Dokument separat importiert und zur Prüfung vorbereitet."
                        }
                    } else _documentOperationStatus.value = "Separater Import fehlgeschlagen."
                }
                else -> _documentOperationStatus.value = "Import abgebrochen."
            }
            pendingDocumentDuplicateUri = null
            _pendingDocumentDuplicate.value = null
        }
    }

    fun searchDocuments(query: String, propertyId: String = "", unitId: String = "", year: String = "", type: String = "", category: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            _documentSearchResults.value = repository.searchManagedDocuments(query, propertyId, unitId, year, type, category)
        }
    }

    fun runDocumentOcr(documentId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _documentOperationStatus.value = "Texterkennung läuft …"
            val updated = managedDocumentService.runOcr(documentId)
            _documentOperationStatus.value = if (updated?.ocrStatus == com.example.data.DocumentProcessingStatus.ERFOLGREICH.name) "Texterkennung abgeschlossen." else "Texterkennung fehlgeschlagen."
        }
    }

    fun downloadManagedDocument(documentId: String) {
        val email = _googleAccountEmail.value
        if (email.isNullOrBlank() || !_isDriveConnected.value) {
            _documentOperationStatus.value = "Bitte zuerst Google Drive verbinden."
            return
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val document = repository.getManagedDocument(documentId)
            if (document == null) {
                _documentOperationStatus.value = "Das Dokument ist nicht mehr verfügbar."
                return@launch
            }
            val fileId = document.driveFileId?.takeIf(String::isNotBlank) ?: return@launch
            _documentOperationStatus.value = "Original wird aus Google Drive geladen …"
            try {
                val bytes = GoogleDriveClient.downloadFileBytes(getValidToken(email), fileId)
                    ?: throw IllegalStateException("Original nicht gefunden")
                val downloaded = com.example.data.ReceiptOriginalStorage(getApplication<Application>())
                    .storeDownloadedOriginal(document, bytes)
                repository.upsertManagedDocument(downloaded)
                document.receiptInternalId?.let { receiptId ->
                    repository.getReceiptByInternalId(receiptId)?.let { receipt ->
                        val paths = com.example.data.ReceiptOriginalChain.localPaths(receipt,
                            repository.getAllManagedDocuments().filter { it.receiptInternalId == receiptId })
                        if (paths != receipt.imageUrl) repository.insert(receipt.copy(imageUrl = paths))
                    }
                }
                _documentOperationStatus.value = "Original lokal verfügbar."
            } catch (e: Exception) {
                _documentOperationStatus.value = "Original konnte nicht geladen werden: ${e.message}"
            }
        }
    }

    /** Explicitly recover old cloud-only originals into the existing persistent local store. */
    fun recoverDriveOriginalsLocally() {
        val email = _googleAccountEmail.value
        val session = driveSession.get()
        if (email.isNullOrBlank() || !_isDriveConnected.value) {
            _localOriginalRecoveryStatus.value = "Bitte zuerst Google Drive verbinden. Lokale Daten bleiben verfügbar."
            return
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            if (!localOriginalRecoveryGate.tryLock()) return@launch
            try {
                _localOriginalRecoveryStatus.value = "Fehlende Drive-Originale werden lokal übernommen …"
                val token = getValidToken(email)
                var recovered = 0
                val failures = mutableListOf<String>()
                val storage = com.example.data.ReceiptOriginalStorage(getApplication<Application>())
                repository.getAllManagedDocuments().filter { !it.driveFileId.isNullOrBlank() }.forEach { document ->
                    ensureActive()
                    ensureDriveSession(session)
                    if (runCatching { com.example.data.ReceiptOriginalStorage.validate(listOf(document)) }.isSuccess) return@forEach
                    try {
                        val bytes = GoogleDriveClient.downloadFileBytes(token, requireNotNull(document.driveFileId))
                            ?: error("Original in Drive nicht gefunden")
                        ensureDriveSession(session)
                        repository.upsertManagedDocument(storage.storeDownloadedOriginal(document, bytes))
                        recovered++
                    } catch (error: CancellationException) { throw error
                    } catch (error: Exception) {
                        failures += "Dokument ${document.documentId}: ${error.message ?: "Original nicht verfügbar"}"
                    }
                }
                val localDocuments = repository.getAllManagedDocuments()
                repository.getAllReceiptsList().forEach { receipt ->
                    ensureActive()
                    ensureDriveSession(session)
                    val references = repository.getDocumentsForReceipt(receipt.internalId)
                    val linked = localDocuments.filter { it.receiptInternalId == receipt.internalId }
                    val remote = !receipt.driveFileId.isNullOrBlank() || references.any { it.driveFileId.isNotBlank() } ||
                        linked.any { !it.driveFileId.isNullOrBlank() }
                    if (!remote) return@forEach
                    val paths = runCatching { com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl) }
                        .getOrDefault(emptyList())
                    val missingPath = paths.isEmpty() || paths.any { !File(it).isFile }
                    val missingAttachment = references.any { reference -> linked.none { document ->
                        document.driveFileId == reference.driveFileId &&
                            runCatching { com.example.data.ReceiptOriginalStorage.validate(listOf(document)) }.isSuccess
                    } }
                    if (!missingPath && !missingAttachment) return@forEach
                    try {
                        ensureDriveSession(session)
                        if (linked.isEmpty() && references.isEmpty()) {
                            drivePersistenceRepository.downloadDocumentOnDemand(token, receipt, forceRemote = true)
                        } else {
                            drivePersistenceRepository.downloadReceiptOriginals(token, receipt, linked, references,
                                forceRemote = linked.any { document -> runCatching {
                                    com.example.data.LocalOriginalPath.resolve(getApplication(), document.localUri).isFile
                                }.getOrDefault(false) &&
                                    runCatching { com.example.data.ReceiptOriginalStorage.validate(listOf(document)) }.isFailure })
                        }
                        ensureDriveSession(session)
                        recovered++
                    } catch (error: CancellationException) { throw error
                    } catch (error: Exception) {
                        failures += "Beleg ${receipt.getEffectiveDisplayId()}: ${error.message ?: "Original nicht verfügbar"}"
                    }
                }
                val migration = com.example.data.LocalOriginalMigration(getApplication(), database).run()
                _localOriginalMigration.value = migration
                _localOriginalRecoveryStatus.value = buildString {
                    append("$recovered Drive-Originale lokal wiederhergestellt; ${migration.migrated} Altverweise übernommen.")
                    val unresolved = failures + migration.unresolved
                    if (unresolved.isNotEmpty()) append(" ${unresolved.size} Fälle bleiben offen: ")
                        .append(unresolved.take(3).joinToString(" "))
                }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                _localOriginalRecoveryStatus.value = "Drive-Wiederherstellung fehlgeschlagen: " +
                    (error.message ?: "Bitte Verbindung und Berechtigung prüfen.")
            } finally { localOriginalRecoveryGate.unlock() }
        }
    }

    fun analyzeManagedDocument(documentId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            analyzeDocumentForReview(documentId)
        }
    }

    private fun documentReviewMessage(documentId: String, message: String) {
        documentAiReviewStore.message(documentId, message)
        _documentOperationStatus.value = message
    }

    private suspend fun analyzeDocumentForReview(documentId: String): Boolean {
        if (!documentAiReviewStore.beginAnalysis(documentId)) return false
        try {
            val document = repository.getManagedDocument(documentId)
            if (document == null) {
                documentAiReviewStore.remove(documentId)
                documentReviewMessage(documentId, "Das Dokument ist nicht mehr verfügbar. Die Analyse wurde beendet.")
                return false
            }
            val property = repository.getPropertyByPropertyId(document.propertyId)
            val units = property?.let(::getWohneinheitenForProperty).orEmpty()
            val validation = DocumentReviewContextPolicy.validate(document, property, units, document.unitId)
            if (!validation.allowed) {
                documentReviewMessage(documentId, requireNotNull(validation.error))
                return false
            }
            val result = managedDocumentService.analyze(documentId, requireNotNull(property), units)
            val current = repository.getManagedDocument(documentId)
            if (current == null) {
                documentAiReviewStore.remove(documentId)
                documentReviewMessage(documentId, "Das Dokument wurde während der Analyse entfernt.")
                return false
            }
            if (current.propertyId != document.propertyId || current.unitId != document.unitId) {
                documentAiReviewStore.remove(documentId)
                documentReviewMessage(documentId, "Die Dokumentzuordnung wurde geändert. Bitte die Analyse erneut starten.")
                return false
            }
            if (result != null) {
                documentAiReviewStore.offer(current, result)
                documentReviewMessage(documentId, "Erkannte Daten müssen geprüft werden.")
                return true
            }
            documentReviewMessage(documentId, "KI-Dokumentanalyse nicht verfügbar oder fehlgeschlagen. Bitte später erneut versuchen.")
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            documentReviewMessage(documentId, "Die Dokumentanalyse ist fehlgeschlagen. Bitte später erneut versuchen.")
            return false
        } finally {
            documentAiReviewStore.endAnalysis(documentId)
        }
    }

    fun syncManagedDocumentNow(documentId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _documentOperationStatus.value = "Dokument wird in Google Drive gesichert …"
            val synced = tryAutoSyncManagedDocument(documentId, ignoreAutoBackupSetting = true)
            _documentOperationStatus.value = if (synced) {
                "Dokument ist in Google Drive gesichert."
            } else {
                "Drive-Sicherung nicht möglich. Bitte Drive-Verbindung prüfen."
            }
        }
    }

    private suspend fun tryAutoSyncManagedDocument(
        documentId: String,
        ignoreAutoBackupSetting: Boolean = false
    ): Boolean {
        if (!ignoreAutoBackupSetting && !_autoDriveBackup.value) return false
        if (sharedPrefs.getBoolean("user_disconnected", false)) return false
        val email = _googleAccountEmail.value?.takeIf(String::isNotBlank) ?: return false
        return try {
            val token = getValidToken(email)
            val initResult = drivePersistenceRepository.initializeDriveStorage(token)
            val config = when (initResult) {
                is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                is com.example.data.DriveInitializationResult.Failure -> return false
            }
            val synced = drivePersistenceRepository.syncManagedDocumentToDrive(token, config, documentId)
            if (synced) {
                _isDriveConnected.value = true
            }
            synced
        } catch (e: Exception) {
            DiagnosticLog.w("ReceiptViewModel", "Managed document Drive sync deferred")
            false
        }
    }

    fun ensureManagedDocumentReady(documentId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            var document = repository.getManagedDocument(documentId) ?: return@launch
            documentAiReviewStore.restore(document)

            if (document.ocrText.isBlank() && runCatching {
                com.example.data.LocalOriginalPath.resolve(getApplication(), document.localUri).isFile
            }.getOrDefault(false)) {
                managedDocumentService.runOcr(documentId)
                document = repository.getManagedDocument(documentId) ?: document
            }

            if (document.driveFileId.isNullOrBlank() || document.migrationStatus != "SYNCED") {
                tryAutoSyncManagedDocument(documentId)
            }
        }
    }

    fun updateManagedDocumentPresentation(documentId: String, title: String, description: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val document = repository.getManagedDocument(documentId) ?: return@launch
            val metadata = try {
                org.json.JSONObject(document.extractedFieldsJson.ifBlank { "{}" })
            } catch (_: Exception) {
                org.json.JSONObject()
            }
            metadata.put("_displayDescription", description)
            repository.upsertManagedDocument(
                document.copy(
                    title = title.ifBlank { document.title },
                    extractedFieldsJson = metadata.toString(),
                    updatedAt = java.time.Instant.now().toString()
                )
            )
            _documentOperationStatus.value = "Titel und Kurzbeschreibung gespeichert."
            tryAutoSyncManagedDocument(documentId)
        }
    }

    fun dismissDocumentAiReview(documentId: String) {
        documentAiReviewStore.dismiss(documentId)
    }

    fun showDocumentAiReview(documentId: String) {
        documentAiReviewStore.reopen(documentId)
    }

    fun previewDocumentStorageMigration() {
        val email = _googleAccountEmail.value
        if (email.isNullOrBlank() || !_isDriveConnected.value) {
            _documentOperationStatus.value = "Bitte zuerst Google Drive verbinden."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _documentOperationStatus.value = "Bestehende Drive-Ablage wird nur lesend geprüft …"
            try {
                val token = getValidToken(email)
                val config = drivePersistenceRepository.getExistingDriveAppConfigReadOnly(token)
                    ?: throw IllegalStateException("Keine bestehende Drive-Ablage gefunden.")
                _documentMigrationPreview.value = drivePersistenceRepository.previewReceiptDocumentMigration(token, config)
                _documentOperationStatus.value = "Migrationsvorschau erstellt. Noch wurde keine Datei verändert."
            } catch (e: Exception) {
                _documentOperationStatus.value = "Migrationsvorschau fehlgeschlagen: ${e.message}"
            }
        }
    }

    fun dismissDocumentMigrationPreview() { _documentMigrationPreview.value = null }

    fun confirmDocumentStorageMigration() {
        val preview = _documentMigrationPreview.value ?: return
        val email = _googleAccountEmail.value ?: return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _documentOperationStatus.value = "Bestätigte Dokumentmigration läuft …"
            try {
                val token = getValidToken(email)
                val config = drivePersistenceRepository.getExistingDriveAppConfigReadOnly(token)
                    ?: throw IllegalStateException("Die geprüfte Drive-Ablage ist nicht mehr erreichbar.")
                val result = drivePersistenceRepository.executeReceiptDocumentMigration(token, config, preview)
                _documentOperationStatus.value = "Migration abgeschlossen: ${result.found} inventarisiert, ${result.manualReview} manuell zu klären."
                _documentMigrationPreview.value = null
            } catch (e: Exception) {
                _documentOperationStatus.value = "Migration unterbrochen. Der Journalstand bleibt erhalten: ${e.message}"
            }
        }
    }

    fun confirmManagedDocumentReview(
        documentId: String,
        type: com.example.data.ManagedDocumentType,
        date: String,
        unitId: String?,
        proposals: List<com.example.data.DocumentFieldProposal>,
        reviewRevision: Long
    ) {
        val review = documentAiReviewState.value.pending[documentId]?.takeIf { it.revision == reviewRevision }
        if (review == null || !documentAiReviewStore.beginConfirmation(review)) {
            documentReviewMessage(documentId, "Das Prüfergebnis ist nicht mehr aktuell oder wird gerade bearbeitet. Bitte erneut prüfen.")
            return
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val document = repository.getManagedDocument(documentId)
                if (document == null) {
                    documentAiReviewStore.remove(documentId, review.revision)
                    documentReviewMessage(documentId, "Das Dokument ist nicht mehr verfügbar. Die Prüfung wurde beendet.")
                    return@launch
                }
                if (!review.matches(document)) {
                    documentReviewMessage(documentId, "Die Dokumentzuordnung wurde geändert. Bitte die Analyse erneut starten.")
                    return@launch
                }
                if (date.isNotBlank() && CalendarInput.parseIsoDate(date) == null) {
                    documentReviewMessage(documentId, "Bitte ein gültiges Dokumentdatum im Format TT.MM.JJJJ eingeben.")
                    return@launch
                }
                val documentProperty = repository.getPropertyByPropertyId(document.propertyId)
                val documentUnits = documentProperty?.let(::getWohneinheitenForProperty).orEmpty()
                val contextValidation = DocumentReviewContextPolicy.validate(
                    document = document,
                    property = documentProperty,
                    units = documentUnits,
                    requestedUnitId = unitId
                )
                if (!contextValidation.allowed) {
                    documentReviewMessage(documentId, requireNotNull(contextValidation.error))
                    return@launch
                }
                val confirmedUnitId = contextValidation.confirmedUnitId
                val accepted = com.example.data.DocumentReviewPolicy.confirmedValues(proposals)
                applyConfirmedDocumentValues(document.copy(documentType = type.name, unitId = confirmedUnitId), accepted, validateOnly = true)
                val json = org.json.JSONObject().apply { accepted.forEach { (key, value) -> put(key, value) } }.toString()
                val updated = managedDocumentService.confirmReview(document, type, date, confirmedUnitId, json)
                applyConfirmedDocumentValues(updated, accepted)
                documentAiReviewStore.remove(documentId, review.revision)
                val email = _googleAccountEmail.value
                if (!email.isNullOrBlank() && _isDriveConnected.value) {
                    val synced = try {
                        val token = getValidToken(email)
                        val config = drivePersistenceRepository.getExistingDriveAppConfigReadOnly(token)
                        config != null && drivePersistenceRepository.syncManagedDocumentToDrive(token, config, documentId)
                    } catch (e: Exception) {
                        DiagnosticLog.w("ReceiptViewModel", "Confirmed document remains pending for Drive sync")
                        false
                    }
                    documentReviewMessage(documentId, if (synced) {
                        "Geprüfte Dokumentdaten übernommen und Drive-Ablage aktualisiert."
                    } else {
                        "Geprüfte Dokumentdaten lokal übernommen. Drive-Synchronisierung muss erneut geprüft werden."
                    })
                } else {
                    documentReviewMessage(documentId, "Geprüfte Dokumentdaten lokal übernommen. Drive-Synchronisierung folgt bei der nächsten Verbindung.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                documentReviewMessage(documentId, e.message ?: "Bitte die bestätigten Zahlenwerte prüfen.")
            } catch (_: Exception) {
                documentReviewMessage(documentId, "Die Dokumentprüfung konnte nicht gespeichert werden. Bitte erneut versuchen.")
            } finally {
                documentAiReviewStore.endConfirmation(documentId)
            }
        }
    }

    private suspend fun applyConfirmedDocumentValues(document: com.example.data.ManagedDocument, values: Map<String, String>, validateOnly: Boolean = false) {
        val parsed = DocumentNumberInput.validate(values)
        fun number(key: String): Double? = parsed[key]
        val currentProperty = repository.getPropertyByPropertyId(document.propertyId)
            ?: throw IllegalStateException("Die zugehörige Immobilie ist nicht mehr verfügbar.")
        var property = currentProperty
        values["objektadresse"]?.let { property = property.copy(adresse = it) }
        number("kaufpreis")?.let { property = property.copy(gesamtKaufpreis = it) }
        values["kaufvertragsdatum"]?.let { property = property.copy(notariellesKaufdatum = it) }
        values["nutzen_lasten"]?.let { property = property.copy(uebergangNutzenLasten = it) }
        number("grundstuecksflaeche")?.let { property = property.copy(grundstuecksgroesse = it) }
        number("baujahr")?.toInt()?.let { property = property.copy(baujahr = it) }
        if (property != currentProperty) com.example.data.validateBackupProperty(property)
        val selectedUnit = getWohneinheitenForProperty(property).firstOrNull {
            PropertyUnitScopedData.stableUnitId(document.propertyId, it) == document.unitId
        }
        val updatedUnit = selectedUnit?.takeIf { document.documentType == com.example.data.ManagedDocumentType.MIETVERTRAG.name }?.let { unit ->
            unit.copy(mieter = values["mieter"] ?: unit.mieter,
                kaltmiete = number("kaltmiete") ?: unit.kaltmiete,
                wohnflaeche = number("wohnflaeche") ?: unit.wohnflaeche,
                mietvertragsstart = values["vertragsbeginn"] ?: unit.mietvertragsstart)
        }
        updatedUnit?.let {
            com.example.data.NumericWriteBoundary.float(it.kaltmiete)
            com.example.data.NumericWriteBoundary.float(it.wohnflaeche)
            require(it.mietvertragsstart.isBlank() || CalendarInput.isValidIsoDate(it.mietvertragsstart)) { "Bitte ein gültiges Vertragsdatum eingeben." }
        }
        val updatedExtras = selectedUnit?.takeIf { number("nebenkosten") != null || number("sonstige") != null }?.let { unit ->
            val nk = number("nebenkosten") ?: PropertyUnitScopedData.rentValue(getApplication(), property.propertyId, unit, "nk")
            val other = number("sonstige") ?: PropertyUnitScopedData.rentValue(getApplication(), property.propertyId, unit, "other")
            com.example.data.NumericWriteBoundary.float(nk)
            com.example.data.NumericWriteBoundary.float(other)
            nk to other
        }
        if (document.documentType == com.example.data.ManagedDocumentType.DARLEHENSVERTRAG.name) {
            val existing = document.loanId?.let { id -> database.loanDao().getAllLoans().firstOrNull { it.id == id } }
            val loan = (existing ?: com.example.data.Loan(propertyId = document.propertyId)).copy(
                bank = values["bank"] ?: existing?.bank.orEmpty(),
                darlehensbetrag = number("darlehensbetrag") ?: existing?.darlehensbetrag ?: 0.0,
                restschuld = number("restschuld") ?: existing?.restschuld ?: 0.0,
                sollzinsProzent = number("sollzins") ?: existing?.sollzinsProzent ?: 0.0,
                tilgungProzent = number("tilgung") ?: existing?.tilgungProzent ?: 0.0,
                monatlicheRate = number("monatsrate") ?: existing?.monatlicheRate ?: 0.0,
                vermietungsanteilProzent = number("vermietungsanteil") ?: existing?.vermietungsanteilProzent ?: 100.0,
                startDatum = values["startdatum"] ?: existing?.startDatum.orEmpty(),
                zinsbindungBis = values["zinsbindung"] ?: existing?.zinsbindungBis.orEmpty(),
                laufzeitBis = values["laufzeit"] ?: existing?.laufzeitBis.orEmpty()
            )
            validateLoanWrite(loan)
            if (validateOnly) return
            if (property != currentProperty) repository.updatePropertyMetadata(property)
            val loanId = database.loanDao().upsertLoan(loan).toInt()
            repository.updateManagedDocumentLoan(document, if (loan.id != 0) loan.id else loanId)
                ?: throw IllegalStateException("Das Dokument ist nicht mehr verfügbar oder wurde neu zugeordnet.")
        } else if (property != currentProperty) {
            if (validateOnly) return
            repository.updatePropertyMetadata(property)
        }
        if (validateOnly) return

        updatedUnit?.let { updateWohneinheitForProperty(it, property) }
        selectedUnit?.takeIf { document.documentType == com.example.data.ManagedDocumentType.MIETVERTRAG.name }?.let { unit ->
            if (number("nebenkosten") != null || number("sonstige") != null) {
                PropertyUnitScopedData.setRentValues(getApplication(), property.propertyId, unit,
                    requireNotNull(updatedExtras).first, updatedExtras.second)
            }
        }
    }

    // Trigger Gemini Receipt Analysis
    fun analyzeReceipt(text: String, bitmap: Bitmap? = null, bitmaps: List<Bitmap>? = null) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            _scanState.value = ScanUiState.Loading
            try {
                // Determine all bitmaps to persist
                val allBitmaps = mutableListOf<Bitmap>()
                bitmap?.let { allBitmaps.add(it) }
                bitmaps?.let { allBitmaps.addAll(it) }

                // Save to local files in filesDir
                val savedPaths = if (allBitmaps.isNotEmpty()) {
                    val paths = mutableListOf<String>()
                    val context = getApplication<Application>()
                    allBitmaps.forEachIndexed { index, b ->
                        try {
                            val file = java.io.File(context.filesDir, "receipt_page_${System.currentTimeMillis()}_$index.jpg")
                            file.outputStream().use { out ->
                                // Scale down if bitmap resolution is excessively large (e.g. > 1600px)
                                val maxDim = 1600
                                val scaledBitmap = if (b.width > maxDim || b.height > maxDim) {
                                    val scale = maxDim.toFloat() / Math.max(b.width, b.height)
                                    Bitmap.createScaledBitmap(b, (b.width * scale).toInt(), (b.height * scale).toInt(), true)
                                } else {
                                    b
                                }
                                // Compress as JPEG at 82% quality for high readability under 300KB
                                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                                if (scaledBitmap != b) {
                                    scaledBitmap.recycle()
                                }
                            }
                            paths.add(file.absolutePath)
                        } catch (e: Exception) {
                            DiagnosticLog.e("ReceiptViewModel", "Error saving bitmap")
                        }
                    }
                    com.example.data.ReceiptOriginalChain.encodePaths(paths)
                } else {
                    ""
                }

                val learnedContext = getUserLearnedRulesPromptContext()
                val providerState = _aiProviderState.value
                val result = when (providerState.provider) {
                    ReceiptAnalysisProvider.GEMINI -> {
                        val key = AiProviderSettings.getGeminiKey(getApplication())
                        try {
                            GeminiClient.analyzeReceipt(
                                receiptText = text,
                                bitmap = bitmap,
                                bitmaps = bitmaps,
                                userLearnedRulesContext = learnedContext,
                                apiKeyOverride = key
                            )
                        } finally {
                            key?.fill('\u0000')
                        }
                    }
                    ReceiptAnalysisProvider.OPENAI -> {
                        val key = AiProviderSettings.getOpenAiKey(getApplication())
                            ?: throw OpenAiAnalysisException(
                                "Bitte in den KI-Anbieter-Einstellungen einen OpenAI-API-Schlüssel speichern.",
                                "KEY_MISSING"
                            )
                        try {
                            OpenAiClient.analyzeReceipt(
                                apiKey = key,
                                model = providerState.openAiModel,
                                receiptText = text,
                                bitmap = bitmap,
                                bitmaps = bitmaps,
                                userLearnedRulesContext = learnedContext
                            )
                        } finally {
                            key.fill('\u0000')
                        }
                    }
                }
                if (result != null) {
                    _scanState.value = ScanUiState.Success(result, savedPaths)
                } else {
                    _scanState.value = ScanUiState.Error("Fehler bei der Belegs-Extraktion. Bitte versuche es erneut.")
                }
            } catch (e: com.example.api.GeminiAnalysisException) {
                DiagnosticLog.e("ReceiptViewModel", "Gemini analysis custom exception caught: category=")
                _scanState.value = ScanUiState.Error(e.userMessage)
            } catch (e: OpenAiAnalysisException) {
                DiagnosticLog.e("ReceiptViewModel", "OpenAI receipt analysis failed: code=")
                _scanState.value = ScanUiState.Error(e.userMessage)
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Unexpected exception during Gemini analysis")
                _scanState.value = ScanUiState.Error("Netzwerkfehler oder unerwartetes Problem: ${e.localizedMessage}")
            }
        }
    }

    data class DescriptionBackfillCandidate(
        val receiptId: Int,
        val displayId: String,
        val aussteller: String,
        val oldDescription: String,
        val newDescription: String,
        val isSafe: Boolean,
        val reason: String
    )

    private val _isBackfillingDescriptions = MutableStateFlow(false)
    val isBackfillingDescriptions = _isBackfillingDescriptions.asStateFlow()
    private val _descriptionBackfillStatus = MutableStateFlow<String?>(null)
    val descriptionBackfillStatus = _descriptionBackfillStatus.asStateFlow()
    private val _descriptionBackfillCandidates = MutableStateFlow<List<DescriptionBackfillCandidate>>(emptyList())
    val descriptionBackfillCandidates = _descriptionBackfillCandidates.asStateFlow()

    private fun normalizeDescriptionCompare(value: String): String = value
        .lowercase(Locale.GERMANY)
        .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()

    private fun legacyDescriptionIssue(receipt: Receipt): Pair<Boolean, String>? {
        val description = receipt.beschreibung.trim()
        val vendor = receipt.aussteller.trim()
        if (description.isBlank()) return true to "Beschreibung fehlt"

        val descNorm = normalizeDescriptionCompare(description)
        val vendorNorm = normalizeDescriptionCompare(vendor)
        if (vendorNorm.isNotBlank() && descNorm == vendorNorm) {
            return true to "Beschreibung entspricht nur dem Aussteller"
        }

        val addressLike = Regex("\\b\\d{5}\\b").containsMatchIn(description) ||
            Regex("(?i)\\b(straße|strasse|str\\.|weg|allee|platz|gasse|ring|chaussee)\\b").containsMatchIn(description)
        val startsWithVendor = vendorNorm.length >= 4 && descNorm.startsWith(vendorNorm)
        if (startsWithVendor && addressLike) {
            return true to "Aussteller/Adresse statt Leistungszweck"
        }
        return null
    }

    private suspend fun loadDescriptionBackfillBitmaps(receipt: Receipt): List<Bitmap> {
        var paths = com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).map { it.trim() }.filter { it.isNotBlank() }
        val hasLocalOriginal = paths.any { path -> runCatching { File(path).exists() && File(path).isFile }.getOrDefault(false) }

        if (!hasLocalOriginal && !receipt.driveFileId.isNullOrBlank()) {
            val email = _googleAccountEmail.value
            if (!email.isNullOrBlank() && _isDriveConnected.value) {
                runCatching {
                    val token = getValidToken(email)
                    val downloadedPath = drivePersistenceRepository.downloadDocumentOnDemand(token, receipt)
                    paths = listOf(downloadedPath)
                }.onFailure {
                    DiagnosticLog.w("ReceiptViewModel", "Original für Beschreibungs-Nacherkennung konnte nicht aus Drive geladen werden")
                }
            }
        }

        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            paths.flatMap { path ->
                runCatching {
                    val file = File(path)
                    if (!file.exists() || !file.isFile) return@runCatching emptyList<Bitmap>()
                    if (file.extension.equals("pdf", ignoreCase = true)) {
                        val rendered = mutableListOf<Bitmap>()
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                            PdfRenderer(descriptor).use { renderer ->
                                val pagesToRead = minOf(renderer.pageCount, 3)
                                for (index in 0 until pagesToRead) {
                                    renderer.openPage(index).use { page ->
                                        val scale = minOf(2.0f, 1600.0f / page.width.coerceAtLeast(1))
                                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        rendered.add(bitmap)
                                    }
                                }
                            }
                        }
                        rendered
                    } else {
                        listOfNotNull(BitmapFactory.decodeFile(file.absolutePath))
                    }
                }.getOrElse {
                    DiagnosticLog.w("ReceiptViewModel", "Original für Beschreibungs-Nacherkennung konnte nicht gerendert werden")
                    emptyList()
                }
            }
        }
    }

    private suspend fun detectLegacyDescription(receipt: Receipt): String? {
        val bitmaps = loadDescriptionBackfillBitmaps(receipt)
        if (bitmaps.isEmpty()) return null
        return try {
            val learned = getUserLearnedRulesPromptContext()
            val prompt = """
                Analysiere ausschließlich den Zweck dieses Originalbelegs neu.
                Das Feld beschreibung soll eine kurze, sachliche deutsche Beschreibung enthalten, was gekauft, geliefert oder geleistet wurde.
                Keine Firmenanschrift, keine reine Wiederholung des Ausstellers, keine Bankdaten und nichts erfinden.
                Beispiele: "Kauf von Wandfarbe inklusive Versandkosten", "Maklerprovision für Immobilienkauf", "Elektroarbeiten Wohnung OG links".
                Wenn der Zweck nicht zuverlässig erkennbar ist, lasse beschreibung leer.
            """.trimIndent()
            val extracted = when (_aiProviderState.value.provider) {
                ReceiptAnalysisProvider.GEMINI -> {
                    val key = AiProviderSettings.getGeminiKey(getApplication())
                    try { GeminiClient.analyzeReceipt(receiptText = prompt, bitmaps = bitmaps, userLearnedRulesContext = learned, apiKeyOverride = key) }
                    finally { key?.fill('\u0000') }
                }
                ReceiptAnalysisProvider.OPENAI -> {
                    val key = AiProviderSettings.getOpenAiKey(getApplication()) ?: return null
                    try { OpenAiClient.analyzeReceipt(apiKey = key, model = _aiProviderState.value.openAiModel, receiptText = prompt, bitmaps = bitmaps, userLearnedRulesContext = learned) }
                    finally { key.fill('\u0000') }
                }
            }
            val candidate = extracted?.beschreibung.orEmpty().trim()
            val candidateNorm = normalizeDescriptionCompare(candidate)
            val oldNorm = normalizeDescriptionCompare(receipt.beschreibung)
            val vendorNorm = normalizeDescriptionCompare(receipt.aussteller)
            when {
                candidate.length < 6 -> null
                candidateNorm == oldNorm -> null
                vendorNorm.isNotBlank() && candidateNorm == vendorNorm -> null
                Regex("\\b\\d{5}\\b").containsMatchIn(candidate) && candidateNorm.startsWith(vendorNorm) -> null
                else -> candidate.take(240)
            }
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    fun analyzeLegacyDescriptions() {
        if (_isBackfillingDescriptions.value) return
        viewModelScope.launch {
            _isBackfillingDescriptions.value = true
            _descriptionBackfillCandidates.value = emptyList()
            try {
                val candidates = receipts.value.mapNotNull { receipt ->
                    legacyDescriptionIssue(receipt)?.let { issue -> Triple(receipt, issue.first, issue.second) }
                }
                if (candidates.isEmpty()) {
                    _descriptionBackfillStatus.value = "Keine offensichtlich fehlerhaften Altbeschreibungen gefunden."
                    return@launch
                }

                val suggestions = mutableListOf<DescriptionBackfillCandidate>()
                candidates.forEachIndexed { index, (receipt, isSafe, reason) ->
                    _descriptionBackfillStatus.value = "Prüfe Altbeleg ${index + 1} von ${candidates.size} …"
                    val detected = runCatching { detectLegacyDescription(receipt) }.getOrNull()
                    if (!detected.isNullOrBlank()) {
                        suggestions += DescriptionBackfillCandidate(
                            receiptId = receipt.id,
                            displayId = receipt.getEffectiveDisplayId(),
                            aussteller = receipt.aussteller,
                            oldDescription = receipt.beschreibung,
                            newDescription = detected,
                            isSafe = isSafe,
                            reason = reason
                        )
                    }
                }
                _descriptionBackfillCandidates.value = suggestions
                val safeCount = suggestions.count { it.isSafe }
                _descriptionBackfillStatus.value = "${candidates.size} verdächtige Altbelege geprüft: ${suggestions.size} Vorschläge, davon $safeCount sicher vorausgewählt."
            } finally {
                _isBackfillingDescriptions.value = false
            }
        }
    }

    fun applyDescriptionBackfill(receiptIds: Set<Int>) {
        if (receiptIds.isEmpty()) return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            val selected = _descriptionBackfillCandidates.value.filter { it.receiptId in receiptIds }
            var updatedCount = 0
            var skippedCount = 0
            selected.forEachIndexed { index, candidate ->
                _descriptionBackfillStatus.value = "Übernehme Beschreibung ${index + 1} von ${selected.size} …"
                val persisted = repository.getReceiptById(candidate.receiptId)
                if (persisted == null || persisted.beschreibung != candidate.oldDescription) {
                    skippedCount++
                    return@forEachIndexed
                }

                val proposed = persisted.copy(beschreibung = candidate.newDescription)
                val receiptToSave = com.example.data.DatevApprovalInvalidationPolicy.apply(persisted, proposed)
                repository.insert(receiptToSave)
                if (FirestoreService.isCloudActive()) {
                    FirestoreService.saveReceipt(receiptToSave)
                }
                if (_isDriveConnected.value && _autoDriveBackup.value) {
                    runCatching { uploadReceiptToDriveInternal(receiptToSave) }
                        .onFailure { DiagnosticLog.w("ReceiptViewModel", "Korrigierte Beschreibung konnte nicht sofort nach Drive synchronisiert werden") }
                }
                updatedCount++
            }
            _descriptionBackfillCandidates.value = _descriptionBackfillCandidates.value.filterNot { it.receiptId in receiptIds }
            _descriptionBackfillStatus.value = "Fertig: $updatedCount Beschreibungen aktualisiert" + if (skippedCount > 0) ", $skippedCount wegen zwischenzeitlicher Änderungen übersprungen." else "."
        }
    }

    fun clearDescriptionBackfillPreview() {
        _descriptionBackfillCandidates.value = emptyList()
    }

    private val _isBackfillingPaymentMethods = MutableStateFlow(false)
    val isBackfillingPaymentMethods = _isBackfillingPaymentMethods.asStateFlow()
    private val _paymentBackfillStatus = MutableStateFlow<String?>(null)
    val paymentBackfillStatus = _paymentBackfillStatus.asStateFlow()

    private fun normalizePaymentMethod(raw: String?): String {
        val value = raw.orEmpty().trim().lowercase(Locale.GERMANY)
        return when {
            value.isBlank() || value == "unbekannt" -> "Unbekannt"
            value.contains("paypal") -> "PayPal"
            value.contains("lastschrift") -> "Lastschrift"
            value.contains("überweisung") || value.contains("ueberweisung") -> "Überweisung"
            value.contains("mastercard") || value.contains("visa") || value.contains("kreditkarte") -> "Kreditkarte"
            value.contains("girocard") || value.contains("maestro") || Regex("(^|[^a-z])ec([^a-z]|$)").containsMatchIn(value) -> "Girocard/EC"
            value.contains("bargeld") || Regex("(^|[^a-z])bar([^a-z]|$)").containsMatchIn(value) -> "Bar"
            else -> "Unbekannt"
        }
    }

    private suspend fun detectExistingPaymentMethod(receipt: Receipt): Pair<String, String>? {
        val text = listOf(receipt.aussteller, receipt.beschreibung, receipt.positionenJson).joinToString(" ")
        val fromText = normalizePaymentMethod(text)
        if (fromText != "Unbekannt") return fromText to "TEXT_HEURISTIK"

        val paths = com.example.data.ReceiptOriginalChain.paths(receipt.imageUrl).map { it.trim() }.filter { it.isNotBlank() }
        val bitmaps = kotlinx.coroutines.withContext(Dispatchers.IO) {
            paths.flatMap { path ->
                runCatching {
                    val file = File(path)
                    if (!file.exists() || !file.isFile) return@runCatching emptyList<Bitmap>()
                    if (file.extension.equals("pdf", ignoreCase = true)) {
                        val rendered = mutableListOf<Bitmap>()
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                            PdfRenderer(descriptor).use { renderer ->
                                val pagesToRead = minOf(renderer.pageCount, 3)
                                for (index in 0 until pagesToRead) {
                                    renderer.openPage(index).use { page ->
                                        val scale = minOf(2.0f, 1600.0f / page.width.coerceAtLeast(1))
                                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        rendered.add(bitmap)
                                    }
                                }
                            }
                        }
                        rendered
                    } else {
                        listOfNotNull(BitmapFactory.decodeFile(file.absolutePath))
                    }
                }.getOrElse {
                    DiagnosticLog.w("ReceiptViewModel", "Original für Zahlungsart konnte nicht gerendert werden")
                    emptyList()
                }
            }
        }
        if (bitmaps.isEmpty()) return null
        return try {
            val learned = getUserLearnedRulesPromptContext()
            val extracted = when (_aiProviderState.value.provider) {
                ReceiptAnalysisProvider.GEMINI -> {
                    val key = AiProviderSettings.getGeminiKey(getApplication())
                    try { GeminiClient.analyzeReceipt(receiptText = "Bestimme insbesondere die Zahlungsart. Bei Unsicherheit Unbekannt.", bitmaps = bitmaps, userLearnedRulesContext = learned, apiKeyOverride = key) }
                    finally { key?.fill('\u0000') }
                }
                ReceiptAnalysisProvider.OPENAI -> {
                    val key = AiProviderSettings.getOpenAiKey(getApplication()) ?: return null
                    try { OpenAiClient.analyzeReceipt(apiKey = key, model = _aiProviderState.value.openAiModel, receiptText = "Bestimme insbesondere die Zahlungsart. Bei Unsicherheit Unbekannt.", bitmaps = bitmaps, userLearnedRulesContext = learned) }
                    finally { key.fill('\u0000') }
                }
            }
            val method = normalizePaymentMethod(extracted?.zahlungsart)
            if (method == "Unbekannt") null else method to "KI_NACHERKANNT"
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    fun backfillPaymentMethods() {
        if (_isBackfillingPaymentMethods.value) return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            _isBackfillingPaymentMethods.value = true
            try {
                val candidates = receipts.value.filter { normalizePaymentMethod(it.zahlungsart) == "Unbekannt" }
                var updated = 0
                candidates.forEachIndexed { index, receipt ->
                    _paymentBackfillStatus.value = "Prüfe Beleg ${index + 1} von ${candidates.size} …"
                    val detected = runCatching { detectExistingPaymentMethod(receipt) }.getOrNull()
                    if (detected != null) {
                        repository.insert(receipt.copy(
                            zahlungsart = detected.first,
                            zahlungsartQuelle = detected.second,
                            zahlungsartConfidence = if (detected.second == "KI_NACHERKANNT") 0.92 else 0.78
                        ))
                        updated++
                    }
                }
                _paymentBackfillStatus.value = "Fertig: $updated von ${candidates.size} Belegen ergänzt."
            } finally {
                _isBackfillingPaymentMethods.value = false
            }
        }
    }

    private val receiptSaveGate = java.util.concurrent.atomic.AtomicBoolean(false)

    // Save extracted receipt to database
    fun saveReceipt(
        aussteller: String,
        datum: String,
        uhrzeit: String,
        bruttobetrag: Double,
        hauptkategorie: String,
        unterkategorie: String,
        kontoNr: String,
        beschreibung: String,
        isEigenleistung: Boolean,
        imageUrl: String = "",
        wohneinheit: String = "",
        mieter: String = "",
        zahlungsart: String = "Unbekannt",
        positionenJson: String = "",
        originals: List<com.example.data.ManagedDocument> = emptyList(),
        propertyId: String? = null,
        selectedUnitId: String? = null
    ) {
        if (runCatching { com.example.data.ReceiptItemConverter.validateJsonForWrite(positionenJson) }.isFailure) {
            _scanState.value = ScanUiState.Error(com.example.data.ReceiptItemConverter.WRITE_ERROR)
            return
        }
        if (!receiptSaveGate.compareAndSet(false, true)) return
        val navigationGeneration = _primaryNavigationReset.value.generation
        // A primary click may close the editor while its committed save finishes.
        // Keep that save's origin; only its eventual UI navigation becomes stale.
        val originatingBankTransactionId = _pendingBankTransactionId.value
        val targetPropertyId = propertyId ?: _receiptCreationPropertyId.value ?: _selectedPropertyId.value
        val targetProperty = properties.value.firstOrNull { it.propertyId == targetPropertyId && it.status != "Archiviert" }
        if (targetProperty == null) {
            _scanState.value = ScanUiState.Error("Bitte vor dem Speichern eine Immobilie wählen.")
            receiptSaveGate.set(false)
            return
        }
        val units = getWohneinheitenForProperty(targetProperty)
        val selection = ReceiptUnitResolver.resolve(wohneinheit, "", units, selectedUnitId)
        if ((!selectedUnitId.isNullOrBlank() && selection.unitId.isBlank()) ||
            (selectedUnitId == null && !ReceiptUnitResolver.isGeneral(wohneinheit) && selection.unitId.isBlank())) {
            _scanState.value = ScanUiState.Error("Die Einheit gehört nicht zur gewählten Immobilie. Bitte erneut auswählen.")
            receiptSaveGate.set(false)
            return
        }
        val stableUnitId = selection.unitId
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) { com.example.data.ReceiptOriginalStorage.validate(originals) }
            } catch (e: Exception) {
                _scanState.value = ScanUiState.Error(e.message ?: "Das Belegoriginal konnte nicht gesichert werden. Bitte erneut auswählen.")
                return@launch
            }
            // Learn rule automatically for KI adaptive memory
            learnVendorRule(aussteller, hauptkategorie, unterkategorie, kontoNr, wohneinheit)

            val newReceipt = Receipt(
                internalId = java.util.UUID.randomUUID().toString(),
                aussteller = aussteller,
                datum = datum,
                uhrzeit = uhrzeit,
                bruttobetrag = bruttobetrag,
                hauptkategorie = hauptkategorie,
                unterkategorie = unterkategorie,
                kontoNr = kontoNr,
                beschreibung = beschreibung,
                isEigenleistungSanierung = isEigenleistung,
                imageUrl = if (originals.isNotEmpty()) com.example.data.ReceiptOriginalChain.encodePaths(originals.map { it.localUri }) else imageUrl,
                originalMimeType = originals.firstOrNull()?.mimeType,
                fileSizeBytes = originals.firstOrNull()?.fileSizeBytes,
                storedFilename = originals.firstOrNull()?.storedFilename,
                wohneinheit = selection.name,
                propertyId = targetPropertyId,
                unitId = stableUnitId,
                mieter = mieter,
                zahlungsart = normalizePaymentMethod(zahlungsart),
                zahlungsartQuelle = if (normalizePaymentMethod(zahlungsart) == "Unbekannt") "UNBEKANNT" else "NUTZER_BESTAETIGT",
                zahlungsartConfidence = if (normalizePaymentMethod(zahlungsart) == "Unbekannt") 0.0 else 1.0,
                positionenJson = positionenJson
            )
            val savedReceipt = try { database.withTransaction {
                originals.forEachIndexed { index, original ->
                    repository.upsertManagedDocument(original.copy(
                        documentId = if (index == 0) com.example.data.StableDocumentIdentity.receiptDocumentId(newReceipt.internalId) else original.documentId,
                        receiptInternalId = newReceipt.internalId, propertyId = targetPropertyId,
                        unitId = stableUnitId.takeIf(String::isNotBlank), documentDate = datum, title = aussteller,
                        documentCategory = "02_Belege/${datum.take(4)}",
                        extractedFieldsJson = org.json.JSONObject().put("_receiptOriginalOrder", index).toString()
                    ), newReceipt)
                }
                val newId = repository.insert(newReceipt)
                requireNotNull(repository.getReceiptById(newId.toInt()))
            } } catch (e: Exception) {
                _scanState.value = ScanUiState.Error("Der Beleg konnte nicht gespeichert werden. Die Originale bleiben lokal erhalten. Bitte erneut versuchen. ${e.message.orEmpty()}")
                return@launch
            }

            originatingBankTransactionId?.let { pendingTransactionId ->
                database.bankDao().getTransaction(pendingTransactionId)?.let { transaction ->
                    _bankImportStatus.value = confirmBankReceiptLinkInternal(transaction, savedReceipt)
                }
                if (_primaryNavigationReset.value.generation == navigationGeneration) {
                    _pendingBankTransactionId.value = null
                }
            }

            if (FirestoreService.isCloudActive()) {
                FirestoreService.saveReceipt(savedReceipt)
            }
            
            // Auto drive backup if enabled
            if (_isDriveConnected.value && _autoDriveBackup.value) {
                uploadReceiptToDriveInternal(savedReceipt)
            }

            if (_primaryNavigationReset.value.generation != navigationGeneration) return@launch
            _scanState.value = ScanUiState.Idle
            if (!originatingBankTransactionId.isNullOrBlank()) {
                _bankTransactionDetailsReturnId.value = originatingBankTransactionId
                _currentScreen.value = AppScreen.BANK
            } else {
                _currentScreen.value = AppScreen.RECEIPTS_LIST
            }
        }.invokeOnCompletion { receiptSaveGate.set(false) }
    }

    // Update an existing receipt in database
    fun updateReceipt(receipt: Receipt, selectedUnitId: String? = null) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            if (runCatching { com.example.data.ReceiptItemConverter.validateJsonForWrite(receipt.positionenJson) }.isFailure) {
                _driveSyncStatus.value = com.example.data.ReceiptItemConverter.WRITE_ERROR
                return@launch
            }
            val persistedReceipt = repository.getReceiptById(receipt.id)
            if (persistedReceipt != null && runCatching { com.example.data.ReceiptItemConverter.validateJsonForWrite(persistedReceipt.positionenJson) }.isFailure) {
                _driveSyncStatus.value = com.example.data.ReceiptItemConverter.WRITE_ERROR
                return@launch
            }
            val property = database.propertyDao().getPropertyByPropertyId(receipt.propertyId)
            val textSelectionChanged = persistedReceipt != null && receipt.wohneinheit != persistedReceipt.wohneinheit
            val selection = property?.let {
                ReceiptUnitResolver.resolve(receipt.wohneinheit,
                    if (textSelectionChanged) "" else receipt.unitId,
                    getWohneinheitenForProperty(it), selectedUnitId)
            } ?: if (selectedUnitId == null && persistedReceipt?.propertyId == receipt.propertyId && !textSelectionChanged)
                ReceiptUnitSelection(receipt.unitId, receipt.wohneinheit) else ReceiptUnitSelection()
            val normalizedReceipt = receipt.copy(
                unitId = selection.unitId, wohneinheit = selection.name
            )
            val receiptToSave = com.example.data.DatevApprovalInvalidationPolicy.apply(
                persistedReceipt,
                normalizedReceipt
            )

            // Learn rule automatically on user corrections
            learnVendorRule(
                receiptToSave.aussteller,
                receiptToSave.hauptkategorie,
                receiptToSave.unterkategorie,
                receiptToSave.kontoNr,
                receiptToSave.wohneinheit
            )

            repository.insert(receiptToSave)

            if (FirestoreService.isCloudActive()) {
                FirestoreService.saveReceipt(receiptToSave)
            }
            
            // Auto drive backup if enabled
            if (_isDriveConnected.value && _autoDriveBackup.value && !receiptToSave.isArchivedToDrive) {
                uploadReceiptToDriveInternal(receiptToSave)
            }
        }
    }

    // Insert a new receipt quietly (without changing screen or resetting state)
    fun insertReceiptQuietly(receipt: Receipt) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            repository.insert(receipt)

            if (FirestoreService.isCloudActive()) {
                FirestoreService.saveReceipt(receipt)
            }
        }
    }

    internal suspend fun importPropertyImage(property: PropertyMetadata, uri: android.net.Uri) =
        com.example.data.importPropertyImage(getApplication(), database, property, uri.toString())

    fun updatePropertyMetadata(metadata: PropertyMetadata, explicitUnitListEdit: Boolean = false) {
        val prefs = com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "wohneinheiten_prefs")
        val previous = properties.value.singleOrNull { it.propertyId == metadata.propertyId }
            ?: propertyMetadata.value?.takeIf { it.propertyId == metadata.propertyId }
        if (previous != null && metadata.wohneinheiten != previous.wohneinheiten) {
            val before = com.example.data.UnitIdentity.read(previous.wohneinheiten, metadata.propertyId, prefs)
            val after = com.example.data.UnitIdentity.read(metadata.wohneinheiten, metadata.propertyId, prefs)
            if (before.error != null || after.error != null || (!explicitUnitListEdit && before.entries.map { it.unitId }.toSet() != after.entries.map { it.unitId }.toSet())) {
                _driveSyncStatus.value = com.example.data.UnitIdentity.ERROR
                return
            }
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            if (previous != null && previous.wohneinheiten != metadata.wohneinheiten) {
                val before = getWohneinheitenForProperty(previous).associateBy { it.unitId }
                val after = com.example.data.UnitIdentity.read(metadata.wohneinheiten, metadata.propertyId, prefs)
                val editor = prefs.edit()
                after.entries.forEach { entry ->
                    val old = before[entry.unitId]
                    if (old != null && old.label == old.name) editor.putString(scopedUnitPrefix(metadata.propertyId, entry.unitId) + "label", entry.name)
                }
                check(editor.commit())
            }
            repository.updatePropertyMetadata(metadata)
            _wohneinheitenStatus.value = getWohneinheitenForProperty(metadata)

            // Keep the cloud backup current, but never use it to overwrite existing local metadata.
            if (_isDriveConnected.value && _autoDriveBackup.value) {
                syncAllToDriveAutomatically()
            }
        }
    }

    /** Keeps the stable object identity and all historical references by archiving the property. */
    fun deleteProperty(property: PropertyMetadata) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            repository.updatePropertyMetadata(property.copy(status = "Archiviert"))
            if (_selectedPropertyId.value == property.propertyId) {
                _selectedPropertyId.value = ""
                sharedPrefs.edit().remove("selected_property_id").apply()
            }
            if (_isDriveConnected.value && _autoDriveBackup.value) syncAllToDriveAutomatically()
        }
    }

    fun deleteReceipt(id: Int, deletedBy: String = "LocalUser", reason: String = "Vom Nutzer gelöscht") {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val receipt = repository.getReceiptById(id) ?: return@launch
            val deleteDecision = com.example.data.BankReceiptDeletionPolicy.decide(
                receiptId = receipt.id,
                links = bankReceiptLinks.value
            )
            if (!deleteDecision.allowed) {
                DiagnosticLog.w("ReceiptViewModel", "ReceiptViewModel operation")
                return@launch
            }
            val email = _googleAccountEmail.value
            val isDriveActive = _isDriveConnected.value && !email.isNullOrBlank()

            if (!isDriveActive) {
                // Offline deletion: mark local status as DELETE_PENDING
                val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                val deletionUuid = java.util.UUID.randomUUID().toString()
                repository.softDelete(
                    id = id,
                    status = "DELETE_PENDING",
                    deletedAt = now,
                    deletedBy = deletedBy,
                    deletionId = deletionUuid,
                    reason = reason
                )
                if (FirestoreService.isCloudActive()) {
                    FirestoreService.deleteReceipt(id)
                }
            } else {
                try {
                    val token = getValidToken(email!!)
                    val initResult = drivePersistenceRepository.initializeDriveStorage(token)
                    val config = when (initResult) {
                        is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                        is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                        is com.example.data.DriveInitializationResult.Failure -> null
                    }
                    val result = drivePersistenceRepository.deleteReceiptWithSync(
                        accessToken = token,
                        config = config,
                        receipt = receipt,
                        deletedBy = deletedBy,
                        deletionReason = reason
                    )
                    if (FirestoreService.isCloudActive()) {
                        FirestoreService.deleteReceipt(id)
                    }
                } catch (e: Exception) {
                    DiagnosticLog.e("ReceiptViewModel", "Error deleting receipt with sync, fallback to offline pending")
                    val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                    val deletionUuid = java.util.UUID.randomUUID().toString()
                    repository.softDelete(
                        id = id,
                        status = "DELETE_PENDING",
                        deletedAt = now,
                        deletedBy = deletedBy,
                        deletionId = deletionUuid,
                        reason = reason
                    )
                }
            }
        }
    }

    fun restoreReceipt(receipt: Receipt) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val email = _googleAccountEmail.value
            val isDriveActive = _isDriveConnected.value && !email.isNullOrBlank()
            if (!isDriveActive) {
                // Restore locally
                repository.softDelete(
                    id = receipt.id,
                    status = "ACTIVE",
                    deletedAt = "",
                    deletedBy = "",
                    deletionId = "",
                    reason = ""
                )
            } else {
                try {
                    val token = getValidToken(email!!)
                    val initResult = drivePersistenceRepository.initializeDriveStorage(token)
                    val config = when (initResult) {
                        is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                        is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                        is com.example.data.DriveInitializationResult.Failure -> null
                    }
                    drivePersistenceRepository.restoreDeletedReceipt(token, config, receipt)
                } catch (e: Exception) {
                    DiagnosticLog.e("ReceiptViewModel", "Error restoring receipt with sync")
                    repository.softDelete(
                        id = receipt.id,
                        status = "ACTIVE",
                        deletedAt = "",
                        deletedBy = "",
                        deletionId = "",
                        reason = ""
                    )
                }
            }
        }
    }

    fun permanentlyDeleteReceipt(receipt: Receipt, onComplete: (com.example.data.PermanentDeleteResult) -> Unit = {}) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val deleteDecision = com.example.data.BankReceiptDeletionPolicy.decide(
                receiptId = receipt.id,
                links = bankReceiptLinks.value
            )
            if (!deleteDecision.allowed) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    onComplete(com.example.data.PermanentDeleteResult.Error(
                        deleteDecision.reason ?: "Beleg ist noch mit Bankbuchungen verknüpft."
                    ))
                }
                return@launch
            }
            val email = _googleAccountEmail.value
            val isDriveActive = _isDriveConnected.value && !email.isNullOrBlank()
            val result = if (!isDriveActive) {
                try {
                    repository.permanentlyDeleteLocal(database, receipt)
                    com.example.data.PermanentDeleteResult.Success
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    com.example.data.PermanentDeleteResult.Error("Beleg konnte nicht gelöscht werden. Bitte Papierkorb erneut öffnen.")
                }
            } else {
                try {
                    val token = getValidToken(email!!)
                    val initResult = drivePersistenceRepository.initializeDriveStorage(token)
                    val config = when (initResult) {
                        is com.example.data.DriveInitializationResult.SuccessCreatedNew -> initResult.config
                        is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> initResult.config
                        is com.example.data.DriveInitializationResult.Failure -> null
                    }
                    drivePersistenceRepository.permanentlyDeleteReceipt(token, config, receipt) {
                        repository.permanentlyDeleteLocal(database, receipt)
                    }
                } catch (e: Exception) {
                    DiagnosticLog.e("ReceiptViewModel", "Error permanently deleting receipt with sync")
                    com.example.data.PermanentDeleteResult.Error("Permanentes Löschen fehlgeschlagen: ${e.message}")
                }
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                onComplete(result)
            }
        }
    }

    private suspend fun createDuplicateCleanupController(): Triple<
        DuplicateCleanupController,
        List<com.example.data.ReceiptIndexEntry>,
        Map<String, com.example.data.ReceiptTombstone>
    > {
        val email = _googleAccountEmail.value
            ?: error("Google Drive ist nicht verbunden.")
        check(_isDriveConnected.value) { "Google Drive ist nicht verbunden." }
        val token = getValidToken(email)
        val config = when (val init = drivePersistenceRepository.initializeDriveStorage(token)) {
            is com.example.data.DriveInitializationResult.SuccessCreatedNew -> init.config
            is com.example.data.DriveInitializationResult.SuccessLoadedExisting -> init.config
            is com.example.data.DriveInitializationResult.Failure ->
                error(init.error)
        }
        val referenceMutator = com.example.data.DrivePersistenceDuplicateReferenceMutator(
            repository = drivePersistenceRepository,
            accessTokenProvider = { token },
            configProvider = { config }
        )
        val feature = com.example.data.DuplicateCleanupFeature(
            context = getApplication(),
            receiptRepository = repository,
            accessTokenProvider = { token },
            referenceMutator = referenceMutator,
            now = {
                java.text.SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss",
                    java.util.Locale.getDefault()
                ).format(java.util.Date())
            }
        )
        duplicateCleanupFeature = feature
        val controller = DuplicateCleanupController(
            DuplicateCleanupFeatureUseCase(feature)
        )
        duplicateCleanupController = controller
        return Triple(
            controller,
            drivePersistenceRepository.getReceiptIndexFromDrive(token, config),
            drivePersistenceRepository.getAllTombstonesFromDrive(token, config)
        )
    }

    fun loadPendingDuplicateCleanupOperations() {
        viewModelScope.launch(Dispatchers.IO) {
            val store = com.example.data.SharedPreferencesDuplicateCleanupJournalStore(
                getApplication()
            )
            val pending = store.listOperationIds().filterTo(mutableSetOf()) { operationId ->
                store.load(operationId)?.phase !=
                    com.example.data.DuplicateCleanupPhase.COMPLETED
            }
            if (pending.isNotEmpty()) {
                _duplicateCleanupState.value =
                    DuplicateCleanupUiState.PendingOperations(pending)
            }
        }
    }

    fun resumeDuplicateCleanupOperation(operationId: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _duplicateCleanupState.value = DuplicateCleanupUiState.Loading
            try {
                val (controller, _, _) = createDuplicateCleanupController()
                controller.resume(operationId)
                _duplicateCleanupState.value = controller.state
            } catch (exception: Exception) {
                _duplicateCleanupState.value = DuplicateCleanupUiState.Failed(
                    exception.message ?: "Bereinigung konnte nicht fortgesetzt werden."
                )
            }
        }
    }

    fun analyzeReceiptDuplicates() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _duplicateCleanupState.value = DuplicateCleanupUiState.Loading
            try {
                val (controller, indexEntries, tombstones) =
                    createDuplicateCleanupController()
                controller.load(indexEntries, tombstones)
                _duplicateCleanupState.value = controller.state
            } catch (exception: Exception) {
                _duplicateCleanupState.value = DuplicateCleanupUiState.Failed(
                    exception.message ?: "Dubletten konnten nicht geprüft werden."
                )
            }
        }
    }

    fun requestDuplicateMerge(preview: com.example.data.DuplicateGroupPreview) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val controller = duplicateCleanupController ?: return@launch
            controller.requestMerge(preview)
            _duplicateCleanupState.value = controller.state
        }
    }

    fun confirmDuplicateMerge() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val controller = duplicateCleanupController ?: return@launch
            controller.confirmMerge()
            _duplicateCleanupState.value = controller.state
        }
    }

    fun requestWholeDuplicateGroupDeletion(
        preview: com.example.data.DuplicateGroupPreview
    ) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val controller = duplicateCleanupController ?: return@launch
            controller.requestWholeGroupDeletion(preview)
            _duplicateCleanupState.value = controller.state
        }
    }

    fun setWholeDuplicateGroupConfirmations(first: Boolean, second: Boolean) {
        val controller = duplicateCleanupController ?: return
        controller.setWholeGroupConfirmations(first, second)
        _duplicateCleanupState.value = controller.state
    }

    fun confirmWholeDuplicateGroupDeletion() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            val controller = duplicateCleanupController ?: return@launch
            controller.confirmWholeGroupDeletion()
            _duplicateCleanupState.value = controller.state
        }
    }

    fun dismissDuplicateCleanupState() {
        duplicateCleanupController?.cancel()
        _duplicateCleanupState.value = DuplicateCleanupUiState.Idle
    }

    fun clearAll() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            database.receiptDao().deleteAll()
        }
    }

    /**
     * Starts the receipt workflow over on this device without touching account,
     * property, cloud connection, or AI provider settings.
     */
    fun resetLocalReceiptData() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            repository.clearAllData()
            database.bankDao().clearLinks()
            database.bankDao().reopenLinkedTransactions(java.time.Instant.now().toString())

            val editor = learnedRulesPrefs.edit()
            learnedRulesPrefs.all.keys
                .filter { it.startsWith("rule_") }
                .forEach(editor::remove)
            editor.apply()
            _learnedRules.value = emptyList()
            _bankStatementResult.value = null
            _isMatchingBankStatement.value = false
            _bankStatementResetVersion.value += 1
        }
    }

    @Synchronized
    private fun publishFirestoreStatus(message: String) {
        // Firebase's independent startup/login must not overwrite Drive auth/init/sync status.
        if (_googleAccountEmail.value.isNullOrBlank() && !sharedPrefs.getBoolean("user_disconnected", false)) {
            _driveSyncStatus.value = message
        }
    }

    fun syncWithCloud() {
        if (!FirestoreService.isCloudActive()) return
        if (FirestoreService.getCurrentUser() == null) {
            publishFirestoreStatus("Cloud-Modus lokal: Bitte anmelden, um Daten zu sichern.")
            return
        }
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope) {
            publishFirestoreStatus("Synchronisiere mit Firestore...")
            try {
                // 1. Sync Wohneinheiten
                val property = propertyMetadata.value ?: error("Bitte zuerst eine Immobilie auswählen.")
                val localUnits = getWohneinheitenForProperty(property)
                check(unitIdentityError(property) == null) { com.example.data.UnitIdentity.ERROR }
                val remoteUnits = FirestoreService.getWohneinheiten(property.propertyId)
                if (!remoteUnits.isNullOrEmpty()) {
                    val resolved = remoteUnits.map { remote ->
                        com.example.data.NumericWriteBoundary.float(remote.kaltmiete)
                        com.example.data.NumericWriteBoundary.float(remote.wohnflaeche)
                        val local = if (remote.unitId.isNotBlank()) localUnits.singleOrNull { it.unitId == remote.unitId }
                            else localUnits.singleOrNull { it.name == remote.name }
                        check(local != null) { com.example.data.UnitIdentity.ERROR }
                        remote.copy(unitId = local.unitId, name = local.name)
                    }
                    check(resolved.map { it.unitId }.distinct().size == resolved.size) { com.example.data.UnitIdentity.ERROR }
                    resolved.forEach { updateWohneinheitForProperty(it, property) }
                    _wohneinheitenStatus.value = getWohneinheitenForProperty(property)
                } else {
                    localUnits.forEach { FirestoreService.saveWohneinheit(it, property.propertyId) }
                }

                // 2. Sync Receipts
                val remoteReceipts = FirestoreService.getReceipts()
                if (remoteReceipts != null) {
                    val localReceipts = repository.allReceipts.first()
                    // Insert remote receipts into local DB
                    if (remoteReceipts.isNotEmpty()) {
                        repository.insertAll(remoteReceipts)
                        DiagnosticLog.i("ReceiptViewModel", "Belege aus Firestore geladen.")
                    }
                    
                    // Upload local receipts to Firestore if they don't exist in remote
                    val remoteIds = remoteReceipts.map { it.id }.toSet()
                    localReceipts.forEach { r ->
                        if (!remoteIds.contains(r.id)) {
                            FirestoreService.saveReceipt(r)
                        }
                    }
                }
                publishFirestoreStatus("Firestore-Synchronisierung erfolgreich!")
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Firestore sync error")
                publishFirestoreStatus("Fehler bei Firestore-Synchronisierung.")
            }
        }
    }

    fun signInWithEmail(email: String, password: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val user = FirestoreService.signIn(email, password)
                if (user != null) {
                    _currentUser.value = user
                    syncWithCloud()
                    onSuccess()
                } else {
                    onError("Anmeldung fehlgeschlagen.")
                }
            } catch (e: Exception) {
                onError(e.localizedMessage ?: "Fehler bei der Anmeldung.")
            }
        }
    }

    fun signUpWithEmail(email: String, password: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val user = FirestoreService.signUp(email, password)
                if (user != null) {
                    _currentUser.value = user
                    syncWithCloud()
                    onSuccess()
                } else {
                    onError("Registrierung fehlgeschlagen.")
                }
            } catch (e: Exception) {
                onError(e.localizedMessage ?: "Fehler bei der Registrierung.")
            }
        }
    }

    fun signOutUser() {
        FirestoreService.signOut()
        _currentUser.value = null
    }

    // --- 5 AI FEATURE EXECUTION METHODS ---

    fun runTaxPlausibilityCheck(buildingPurchaseValue: Double? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAnalyzingTaxPlausibility.value = true
            val currentList = receipts.value
            val metadata = propertyMetadata.value
            val effectiveBuildingValue = buildingPurchaseValue ?: metadata?.gebaeudewert ?: 0.0
            val result = withGeminiKey { key -> com.example.api.GeminiClient.analyzeTaxPlausibility(
                receipts = currentList,
                buildingPurchaseValue = effectiveBuildingValue,
                purchaseDate = metadata?.notariellesKaufdatum.orEmpty(),
                apiKeyOverride = key
            ) }
            _taxPlausibilityReport.value = result
            _isAnalyzingTaxPlausibility.value = false
        }
    }

    fun generateTenantUtilityStatement(
        tenantName: String,
        unitName: String,
        sqm: Double,
        totalBuildingSqm: Double? = null,
        year: Int = java.time.LocalDate.now().year
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isGeneratingUtilityStatement.value = true
            val currentList = receipts.value
            if (!sqm.isFinite() || sqm <= 0.0 || (totalBuildingSqm != null && (!totalBuildingSqm.isFinite() || totalBuildingSqm < 0.0))) {
                _driveSyncStatus.value = "Bitte eine gültige positive Fläche eingeben."
                _isGeneratingUtilityStatement.value = false
                return@launch
            }
            val effectiveBuildingSqm = totalBuildingSqm ?: propertyMetadata.value?.wohnflaeche ?: 0.0
            if (!effectiveBuildingSqm.isFinite() || effectiveBuildingSqm < 0.0) {
                _driveSyncStatus.value = "Bitte die gespeicherte Gebäudefläche prüfen."
                _isGeneratingUtilityStatement.value = false
                return@launch
            }
            val result = withGeminiKey { key -> com.example.api.GeminiClient.generateTenantUtilityStatement(
                tenantName = tenantName,
                unitName = unitName,
                sqm = sqm,
                totalBuildingSqm = effectiveBuildingSqm,
                year = year,
                receipts = currentList,
                apiKeyOverride = key
            ) }
            _tenantUtilityStatement.value = result
            _isGeneratingUtilityStatement.value = false
        }
    }

    fun runRentYieldOptimization(
        propertyLocation: String = "",
        currentUnitsInfo: String = ""
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isOptimizingRentYield.value = true
            val currentList = receipts.value
            val unitsText = if (currentUnitsInfo.isNotBlank()) currentUnitsInfo else {
                _wohneinheitenStatus.value.joinToString("\n") { u ->
                    "- ${u.name}: ${u.mieter}, Kaltmiete: ${u.kaltmiete}€, Fläche: ${u.wohnflaeche}m², Status: ${u.status}"
                }
            }
            val effectiveLocation = propertyLocation.ifBlank {
                propertyMetadata.value?.adresse?.ifBlank { propertyMetadata.value?.wohnort.orEmpty() }.orEmpty()
            }
            val result = withGeminiKey { key -> com.example.api.GeminiClient.optimizeRentAndYield(
                propertyLocation = effectiveLocation,
                currentUnitsInfo = unitsText,
                receipts = currentList,
                apiKeyOverride = key
            ) }
            _rentYieldReport.value = result
            _isOptimizingRentYield.value = false
        }
    }

    fun analyzeDamagePhoto(bitmap: android.graphics.Bitmap, userDescription: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            _isAssessingDamage.value = true
            val result = withGeminiKey { key -> com.example.api.GeminiClient.assessDamagePhoto(
                bitmap = bitmap,
                userDescription = userDescription,
                apiKeyOverride = key
            ) }
            _damageAssessment.value = result
            _isAssessingDamage.value = false
        }
    }

    fun analyzeContractDocument(bitmap: android.graphics.Bitmap? = null, textContent: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAnalyzingContract.value = true
            val result = withGeminiKey { key -> com.example.api.GeminiClient.analyzeContractDocument(
                bitmap = bitmap,
                textContent = textContent,
                apiKeyOverride = key
            ) }
            _contractAnalysis.value = result
            _isAnalyzingContract.value = false
        }
    }

    fun runBankStatementMatching(rawStatementText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _isMatchingBankStatement.value = true
            val currentList = receipts.value
            val tenantsText = _wohneinheitenStatus.value.joinToString("\n") { u ->
                "- ${u.name}: ${u.mieter}, Kaltmiete: ${u.kaltmiete}€, Status: ${u.status}"
            }
            val result = withGeminiKey { key -> com.example.api.GeminiClient.matchBankStatement(
                rawStatementText = rawStatementText,
                receipts = currentList,
                tenantsInfo = tenantsText,
                apiKeyOverride = key
            ) }
            _bankStatementResult.value = result
            _isMatchingBankStatement.value = false
        }
    }


    suspend fun calculateLogbookRoadDistance(
        stops: List<com.example.data.TripStop>,
        routeMode: com.example.data.TripRouteMode,
        sameReturnRoute: Boolean
    ): com.example.data.RouteDistanceAttempt {
        return try {
            val result = routeDistanceService.calculateRoadDistance(
                com.example.data.RouteDistanceRequest(stops, routeMode, sameReturnRoute)
            )
            if (result == null) {
                com.example.data.RouteDistanceAttempt(errorMessage = "Google-Routenberechnung derzeit nicht verfügbar.")
            } else {
                com.example.data.RouteDistanceAttempt(result = result)
            }
        } catch (e: com.example.data.RouteDistanceException) {
            com.example.data.RouteDistanceAttempt(errorMessage = e.userMessage)
        } catch (_: Exception) {
            com.example.data.RouteDistanceAttempt(errorMessage = "Google-Routenberechnung derzeit nicht verfügbar.")
        }
    }

    suspend fun findStandardRoute(routeSignature: String): com.example.data.StandardRoute? {
        database.logbookDao().findStandardRoute(routeSignature)?.let { return it }
        // Lazily index pre-v19 standard routes without changing any historic trip distance.
        val legacy = database.logbookDao().getAllStandardRoutes().firstOrNull { route ->
            if (!route.active || route.routeSignature.isNotBlank()) return@firstOrNull false
            val mode = runCatching { com.example.data.TripRouteMode.valueOf(route.routeMode) }
                .getOrDefault(com.example.data.TripRouteMode.EINFACH)
            runCatching {
                val routeStops = route.stops.takeIf { it.size >= 2 } ?: listOf(
                    com.example.data.TripStop(route.startAddress, "Start", 0),
                    com.example.data.TripStop(route.destinationAddress, "Ziel", 1)
                )
                com.example.data.TripRouteNormalizer.normalize(
                    com.example.data.RouteDistanceRequest(routeStops, mode, route.sameReturnRoute)
                ).signature == routeSignature
            }.getOrDefault(false)
        } ?: return null
        if (legacy.distanceKm.isFinite() && legacy.distanceKm > 0.0) {
            database.logbookDao().upsertStandardRoute(legacy.copy(routeSignature = routeSignature))
        }
        return legacy.copy(routeSignature = routeSignature)
    }

    suspend fun saveStandardRoute(route: com.example.data.StandardRoute): Long {
        com.example.data.NumericWriteBoundary.distance(route.distanceKm)
        val existing = database.logbookDao().findStandardRoute(route.routeSignature)
        return database.logbookDao().upsertStandardRoute(
            if (existing == null) route else route.copy(id = existing.id, createdAt = existing.createdAt)
        )
    }

    fun deleteStandardRoute(id: Long) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) { database.logbookDao().deleteStandardRoute(id) }
    }

    private val logbookBookingStore by lazy { com.example.data.LogbookBookingStore(database, repository) }

    suspend fun saveLogbookTrip(
        originalReceipt: Receipt,
        purpose: String,
        startAddress: String,
        destinationAddress: String,
        stops: List<com.example.data.TripStop>,
        routeMode: com.example.data.TripRouteMode,
        sameReturnRoute: Boolean,
        evidence: com.example.data.DistanceEvidence,
        routeResult: com.example.data.RouteDistanceResult? = null,
        standardRouteId: Long? = null,
        correctionReason: String = "",
        correctionNote: String = "",
        note: String = "",
        tripDate: String = originalReceipt.datum,
        propertyId: String = originalReceipt.propertyId,
        bookingKey: String = "",
        tripTime: String = ""
    ): Result<Long> = logbookBookingStore.saveLogbookTrip(originalReceipt, purpose, startAddress, destinationAddress,
        stops, routeMode, sameReturnRoute, evidence, routeResult, standardRouteId, correctionReason, correctionNote,
        note, tripDate, propertyId, bookingKey, tripTime)

    suspend fun correctLogbookTrip(id: Long, date: String, purpose: String, km: Double, reason: String, time: String? = null) =
        logbookBookingStore.correct(id, date, purpose, km, reason, time)
    suspend fun cancelLogbookTrip(id: Long, reason: String) = logbookBookingStore.cancel(id, reason)

    private val logbookDraftPrefs = com.example.data.PersistentPreferenceInventory.open(getApplication<Application>(), "logbook_drafts")
    private val _logbookDrafts = MutableStateFlow(logbookDraftPrefs.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap())
    val logbookDrafts = _logbookDrafts.asStateFlow()
    fun saveLogbookDraft(key: String, json: String) {
        logbookDraftPrefs.edit().putString(key, json).apply()
        _logbookDrafts.value = _logbookDrafts.value + (key to json)
    }
    fun clearLogbookDraft(key: String) {
        logbookDraftPrefs.edit().remove(key).apply()
        _logbookDrafts.value = _logbookDrafts.value - key
    }

    suspend fun estimateLogbookRouteDistance(
        startAddress: String,
        viaAddress: String,
        endAddress: String,
        routeType: String
    ): Double? {
        val key = AiProviderSettings.getGeminiKey(getApplication())
        return com.example.api.GeminiClient.estimateRouteDistance(
            startAddress = startAddress,
            viaAddress = viaAddress,
            endAddress = endAddress,
            routeType = routeType,
            apiKeyOverride = key
        )
    }

    // --- Document Repair & Manual Upload ---
    private val _repairUiState = MutableStateFlow<RepairUiState>(RepairUiState.Idle)
    val repairUiState: StateFlow<RepairUiState> = _repairUiState.asStateFlow()

    fun resetRepairUiState() {
        _repairUiState.value = RepairUiState.Idle
    }

    // --- Original Receipts Audit State & Methods ---
    private val _originalReceiptAuditReport = MutableStateFlow<com.example.data.OriginalReceiptAuditReport?>(null)
    val originalReceiptAuditReport: StateFlow<com.example.data.OriginalReceiptAuditReport?> = _originalReceiptAuditReport.asStateFlow()

    private val _isAuditingOriginalReceipts = MutableStateFlow(false)
    val isAuditingOriginalReceipts: StateFlow<Boolean> = _isAuditingOriginalReceipts.asStateFlow()

    private val _originalReceiptAuditError = MutableStateFlow<String?>(null)
    val originalReceiptAuditError: StateFlow<String?> = _originalReceiptAuditError.asStateFlow()

    fun runOriginalReceiptAudit() {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _isAuditingOriginalReceipts.value = true
            _originalReceiptAuditError.value = null
            try {
                val email = _googleAccountEmail.value
                if (email.isNullOrEmpty()) {
                    _originalReceiptAuditError.value = "Bitte melde dich zuerst bei Google Drive an."
                    _isAuditingOriginalReceipts.value = false
                    return@launch
                }
                val token = getValidToken(email)
                val config = drivePersistenceRepository.getDriveAppConfig(token)
                if (config == null) {
                    _originalReceiptAuditError.value = "Google Drive-Konfiguration konnte nicht geladen werden."
                    _isAuditingOriginalReceipts.value = false
                    return@launch
                }
                val report = drivePersistenceRepository.auditOriginalReceipts(token, config)
                _originalReceiptAuditReport.value = report
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error in runOriginalReceiptAudit")
                _originalReceiptAuditError.value = "Fehler bei der Bestandsprüfung: ${e.message}"
            } finally {
                _isAuditingOriginalReceipts.value = false
            }
        }
    }

    fun dismissOriginalReceiptAuditReport() {
        _originalReceiptAuditReport.value = null
        _originalReceiptAuditError.value = null
    }

    // --- Metadata Duplicate Report State & Methods ---
    private val _metadataDuplicateReport = MutableStateFlow<com.example.data.MetadataDuplicateReport?>(null)
    val metadataDuplicateReport: StateFlow<com.example.data.MetadataDuplicateReport?> = _metadataDuplicateReport.asStateFlow()

    private val _isCheckingMetadataDuplicates = MutableStateFlow(false)
    val isCheckingMetadataDuplicates: StateFlow<Boolean> = _isCheckingMetadataDuplicates.asStateFlow()

    private val _metadataDuplicateError = MutableStateFlow<String?>(null)
    val metadataDuplicateError: StateFlow<String?> = _metadataDuplicateError.asStateFlow()

    fun runMetadataDuplicateReport() {
        viewModelScope.launch(Dispatchers.IO) {
            _isCheckingMetadataDuplicates.value = true
            _metadataDuplicateError.value = null
            try {
                val email = _googleAccountEmail.value
                if (email.isNullOrEmpty()) {
                    _metadataDuplicateError.value = "Bitte melde dich zuerst bei Google Drive an."
                    _isCheckingMetadataDuplicates.value = false
                    return@launch
                }
                val token = getValidToken(email)
                val config = drivePersistenceRepository.getDriveAppConfig(token)
                if (config == null) {
                    _metadataDuplicateError.value = "Google Drive-Konfiguration konnte nicht geladen werden."
                    _isCheckingMetadataDuplicates.value = false
                    return@launch
                }
                val report = drivePersistenceRepository.generateMetadataDuplicateReport(token, config)
                _metadataDuplicateReport.value = report
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error in runMetadataDuplicateReport")
                _metadataDuplicateError.value = "Fehler bei der Dublettenprüfung: ${e.message}"
            } finally {
                _isCheckingMetadataDuplicates.value = false
            }
        }
    }

    fun dismissMetadataDuplicateReport() {
        _metadataDuplicateReport.value = null
        _metadataDuplicateError.value = null
    }

    private val _metadataCleanupPreview =
        MutableStateFlow<com.example.data.MetadataDuplicateCleanupPlan?>(null)
    val metadataCleanupPreview:
        StateFlow<com.example.data.MetadataDuplicateCleanupPlan?> = _metadataCleanupPreview.asStateFlow()

    private val _metadataCleanupResult =
        MutableStateFlow<com.example.data.MetadataDuplicateCleanupResult?>(null)
    val metadataCleanupResult:
        StateFlow<com.example.data.MetadataDuplicateCleanupResult?> = _metadataCleanupResult.asStateFlow()

    private val _isCleaningMetadataDuplicates = MutableStateFlow(false)
    val isCleaningMetadataDuplicates: StateFlow<Boolean> =
        _isCleaningMetadataDuplicates.asStateFlow()

    fun prepareMetadataDuplicateCleanup(group: com.example.data.MetadataDuplicateGroup) {
        try {
            _metadataCleanupPreview.value =
                com.example.data.MetadataDuplicateCleanupPlanner.plan(group)
            _metadataDuplicateError.value = null
        } catch (e: IllegalArgumentException) {
            _metadataDuplicateError.value = e.message
        }
    }

    fun cancelMetadataDuplicateCleanup() {
        _metadataCleanupPreview.value = null
    }

    fun confirmMetadataDuplicateCleanup() {
        val plan = _metadataCleanupPreview.value ?: return
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _isCleaningMetadataDuplicates.value = true
            _metadataDuplicateError.value = null
            try {
                val email = _googleAccountEmail.value
                    ?: throw IllegalStateException("Bitte melde dich zuerst bei Google Drive an.")
                val token = getValidToken(email)
                val executor = com.example.data.MetadataDuplicateCleanupExecutor(
                    deleter = com.example.data.MetadataDuplicateFileDeleter { fileId ->
                        GoogleDriveClient.deleteFile(token, fileId)
                    },
                    audit = { result -> persistMetadataCleanupAudit(result) }
                )
                val result = executor.execute(plan, explicitlyConfirmed = true)
                _metadataCleanupResult.value = result
                _metadataCleanupPreview.value = null
                if (result.completed) {
                    val config = drivePersistenceRepository.getDriveAppConfig(token)
                    if (config != null) {
                        _metadataDuplicateReport.value =
                            drivePersistenceRepository.generateMetadataDuplicateReport(token, config)
                    }
                }
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Metadata duplicate cleanup failed")
                _metadataDuplicateError.value =
                    "Metadaten-Dubletten konnten nicht sicher bereinigt werden: ${e.message}"
            } finally {
                _isCleaningMetadataDuplicates.value = false
            }
        }
    }

    fun dismissMetadataCleanupResult() {
        _metadataCleanupResult.value = null
    }

    private fun persistMetadataCleanupAudit(
        result: com.example.data.MetadataDuplicateCleanupResult
    ) {
        val prefs = getApplication<Application>().getSharedPreferences(
            "metadata_duplicate_cleanup_audit",
            Context.MODE_PRIVATE
        )
        val entry = org.json.JSONObject().apply {
            put("timestamp", System.currentTimeMillis())
            put("internalId", result.internalId)
            put("activeMetadataFileId", result.activeMetadataFileId)
            put("deletedMetadataFileIds", org.json.JSONArray(result.deletedMetadataFileIds))
            put("failures", org.json.JSONArray(result.failures))
            put("completed", result.completed)
        }
        val existing = prefs.getString("entries", "[]") ?: "[]"
        val entries = try {
            org.json.JSONArray(existing)
        } catch (_: Exception) {
            org.json.JSONArray()
        }
        entries.put(entry)
        prefs.edit().putString("entries", entries.toString()).apply()
    }

    fun correctReceiptMetadata(internalId: String, newMimeType: String, newFilename: String) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            try {
                val email = _googleAccountEmail.value ?: ""
                val token = if (email.isNotEmpty()) getValidToken(email) else ""
                val config = if (token.isNotEmpty()) drivePersistenceRepository.getDriveAppConfig(token) else null

                val success = if (config != null) {
                    drivePersistenceRepository.correctReceiptMetadata(token, config, internalId, newMimeType, newFilename)
                } else {
                    val local = repository.getAllReceiptsList().find { it.internalId == internalId }
                    if (local != null) {
                        repository.insert(local.copy(originalMimeType = newMimeType, storedFilename = newFilename))
                        true
                    } else false
                }

                if (success && token.isNotEmpty() && config != null) {
                    val updatedReport = drivePersistenceRepository.auditOriginalReceipts(token, config)
                    _originalReceiptAuditReport.value = updatedReport
                }
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error correcting receipt metadata")
            }
        }
    }

    fun validateFileForRepair(context: Context, file: File): FileValidationResult {
        if (!file.exists() || !file.canRead()) {
            return FileValidationResult(false, file, "", "", 0L, "", "Datei existiert nicht oder ist unlesbar.")
        }
        val length = file.length()
        if (length == 0L) {
            return FileValidationResult(false, file, "", "", 0L, "", "Datei ist leer (0 Bytes).")
        }

        val header = file.inputStream().use { run { val buffer = ByteArray(16); var offset = 0; while (offset < buffer.size) { val count = it.read(buffer, offset, buffer.size - offset); if (count < 0) break; offset += count }; buffer.copyOf(offset) } }
        var mimeType = ""
        var formatName = ""

        if (header.size >= 4 && header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x25, 0x50, 0x44, 0x46))) {
            mimeType = "application/pdf"
            formatName = "PDF"
        } else if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
            mimeType = "image/jpeg"
            formatName = "JPEG"
        } else if (header.size >= 8 && header.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
            mimeType = "image/png"
            formatName = "PNG"
        } else if (header.size >= 12 && header.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) && header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray())) {
            mimeType = "image/webp"
            formatName = "WEBP"
        } else {
            return FileValidationResult(false, file, "", "UNKNOWN", length, "", "Ungültiges Dateiformat (Magic Bytes): Kein PDF, JPEG, PNG oder WEBP.")
        }

        // Verify preview generation
        try {
            if (formatName == "PDF") {
                val fd = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = android.graphics.pdf.PdfRenderer(fd)
                if (renderer.pageCount <= 0) {
                    renderer.close()
                    fd.close()
                    return FileValidationResult(false, file, mimeType, formatName, length, "", "PDF enthält keine Seiten (0 Seiten).")
                }
                renderer.close()
                fd.close()
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) {
                    return FileValidationResult(false, file, mimeType, formatName, length, "", "Bilddatei konnte nicht dekodiert werden.")
                }
            }
        } catch (e: Exception) {
            return FileValidationResult(false, file, mimeType, formatName, length, "", "Vorschau konnte nicht erzeugt werden: ${e.message}")
        }

        // Calculate SHA-256
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(8192)
            var read: Int
            while (stream.read(buf).also { read = it } != -1) {
                digest.update(buf, 0, read)
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }

        return FileValidationResult(
            isValid = true,
            file = file,
            mimeType = mimeType,
            formatName = formatName,
            sizeBytes = length,
            sha256 = sha256
        )
    }

    fun repairReceiptDocument(receipt: Receipt, tempFile: File, validation: FileValidationResult) {
        com.example.data.OfflineBackupCoordinator.shared.launch(viewModelScope, Dispatchers.IO) {
            _repairUiState.value = RepairUiState.Processing("Prüfe und sichere Datei in Google Drive...")
            try {
                val email = _googleAccountEmail.value
                if (email.isNullOrEmpty()) {
                    _repairUiState.value = RepairUiState.Error("Kein Google Account angemeldet.")
                    return@launch
                }
                val token = getValidToken(email)
                val config = drivePersistenceRepository.getDriveAppConfig(token)
                if (config == null) {
                    _repairUiState.value = RepairUiState.Error("Google Drive Konfiguration konnte nicht geladen werden.")
                    return@launch
                }

                val res = drivePersistenceRepository.repairAndUploadOriginalDocument(
                    context = getApplication(),
                    accessToken = token,
                    config = config,
                    receipt = receipt,
                    localFile = tempFile,
                    validationResult = validation
                )

                if (res.success && res.updatedReceipt != null) {
                    val updated = res.updatedReceipt
                    _documentDownloadStatus.value = _documentDownloadStatus.value.toMutableMap().apply {
                        put(
                            receipt.id,
                            DocumentDownloadStatus(
                                state = DocumentState.AVAILABLE,
                                localPath = updated.imageUrl,
                                message = "Originaldokument erfolgreich zugeordnet"
                            )
                        )
                    }
                    _repairUiState.value = RepairUiState.Success(
                        message = "Originaldokument wurde erfolgreich zugeordnet und in Google Drive gesichert.",
                        updatedReceipt = updated
                    )
                } else {
                    _repairUiState.value = RepairUiState.Error(res.errorMessage ?: "Fehler bei der Dokumentenreparatur.")
                }
            } catch (e: Exception) {
                DiagnosticLog.e("ReceiptViewModel", "Error in repairReceiptDocument")
                _repairUiState.value = RepairUiState.Error("Fehler: ${e.message}")
            }
        }
    }
}

data class FileValidationResult(
    val isValid: Boolean,
    val file: File,
    val mimeType: String,
    val formatName: String,
    val sizeBytes: Long,
    val sha256: String,
    val errorMessage: String? = null
)

sealed class RepairUiState {
    object Idle : RepairUiState()
    data class Processing(val step: String) : RepairUiState()
    data class Success(val message: String, val updatedReceipt: Receipt) : RepairUiState()
    data class Error(val error: String) : RepairUiState()
}

data class DriveTestState(
    val isRunning: Boolean = false,
    val googleAccount: String = "",
    val mainFolderId: String = "",
    val systemFolderId: String = "",
    val testFileId: String = "",
    val uploadSuccess: Boolean = false,
    val downloadSuccess: Boolean = false,
    val contentIdentical: Boolean = false,
    val receiptTestSuccess: Boolean = false,
    val testReceiptInternalId: String = "",
    val testReceiptMainDriveFileId: String = "",
    val testReceiptMetadataFileId: String = "",
    val testReceiptMetadataPath: String = "",
    val isSuccess: Boolean = false,
    val affectedAction: String? = null,
    val errorMessage: String? = null,
    val httpStatusCode: Int? = null,
    val isReAuthRequired: Boolean = false,
    val testRunTime: String? = null
)


enum class DocumentState {
    CHECKING,
    DOWNLOAD_REQUIRED,
    DOWNLOADING,
    AVAILABLE,
    UNSUPPORTED,
    ERROR
}

data class DocumentDownloadStatus(
    val state: DocumentState,
    val localPath: String? = null,
    val message: String? = null
)
