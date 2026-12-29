package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import com.example.app.darstellung.DarstellungStore
import com.example.ui.RestoreStatusScreen
import com.example.ui.RestoreStatusDialog
import com.example.ui.LocalFreezeDashboard
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.OfflineBackupScheduleReceiver
import com.example.data.OfflineBackupCoordinator
import com.example.data.OfflineRestoreRecovery
import com.example.data.LocalOriginalPath
import kotlinx.coroutines.CancellationException
import com.example.ui.AppScreen
import com.example.ui.ReceiptAppUi
import com.example.ui.ReceiptViewModel
import com.example.ui.theme.MyApplicationTheme

// Dieselben Werte wie der Standard von enableEdgeToEdge.
private val NAVIGATION_SCRIM_LIGHT = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val NAVIGATION_SCRIM_DARK = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    LocalOriginalPath.initialize(applicationContext)
    enableEdgeToEdge()
    // Read before constructing ReceiptViewModel: it opens Room and starts sync work.
    // A malformed or unreadable marker is treated as pending, never as absent.
    val initialRestorePending = OfflineBackupCoordinator.shared.observeRestoreJournal(applicationContext)
    val displayStore = DarstellungStore(applicationContext)
    val initialColorScheme = displayStore.laden().farbschema
    setContent {
      val colorSchemeFlow = remember { displayStore.farbschema() }
      val colorSchemeChoice by colorSchemeFlow.collectAsStateWithLifecycle(initialColorScheme)
      val dark = colorSchemeChoice.istDunkel(isSystemInDarkTheme())
      // Die Symbole der Systemleisten müssen zur App passen, nicht zur Geräteeinstellung.
      DisposableEffect(dark) {
        enableEdgeToEdge(
          SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
          SystemBarStyle.auto(NAVIGATION_SCRIM_LIGHT, NAVIGATION_SCRIM_DARK) { dark }
        )
        onDispose {}
      }
      MyApplicationTheme(darkTheme = dark) {
        var restorePending by remember { mutableStateOf(initialRestorePending) }
        val restoreGuardPending by OfflineBackupCoordinator.shared.restorePending.collectAsStateWithLifecycle()
        var recoveryFailed by remember { mutableStateOf(false) }
        var recoveryAttempt by remember { mutableStateOf(0) }
        var backdrop by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
        if (restorePending || restoreGuardPending) {
          LaunchedEffect(recoveryAttempt) {
            recoveryFailed = false
            try {
              OfflineRestoreRecovery.recoverOnStartup(applicationContext)
              restorePending = false
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { recoveryFailed = true }
          }
          RestoreStatusScreen(failed = recoveryFailed, backdrop = backdrop, retry = { recoveryAttempt++ })
        } else {
        LaunchedEffect(Unit) { OfflineBackupScheduleReceiver.reconcile(applicationContext) }
        val viewModel: ReceiptViewModel = viewModel()
        val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
        val primaryNavigationReset by viewModel.primaryNavigationReset.collectAsStateWithLifecycle()
        var lastPrimaryGeneration by remember { mutableStateOf(primaryNavigationReset.generation) }
        val backStack = remember { mutableStateListOf<AppScreen>() }
        var lastObservedScreen by remember { mutableStateOf(currentScreen) }
        var handlingBackNavigation by remember { mutableStateOf(false) }

        LaunchedEffect(currentScreen, primaryNavigationReset) {
          if (primaryNavigationReset.generation != lastPrimaryGeneration) {
            // The two flows may be observed in either order. Wait for the requested
            // root before accepting the reset; never record its departed child.
            if (currentScreen != primaryNavigationReset.destination) return@LaunchedEffect
            backStack.clear()
            handlingBackNavigation = false
            lastObservedScreen = currentScreen
            lastPrimaryGeneration = primaryNavigationReset.generation
            return@LaunchedEffect
          }
          if (currentScreen != lastObservedScreen) {
            if (handlingBackNavigation) {
              handlingBackNavigation = false
            } else {
              val returnIndex = backStack.indexOfLast { it == currentScreen }
              if (returnIndex >= 0) {
                // Local back arrows/handlers already returned to an earlier destination.
                // Remove that destination and its closed children instead of recording them again.
                while (backStack.size > returnIndex) backStack.removeAt(backStack.lastIndex)
              } else {
                if (backStack.lastOrNull() != lastObservedScreen) {
                  backStack.add(lastObservedScreen)
                }
                if (backStack.size > 20) {
                  backStack.removeAt(0)
                }
              }
            }
            lastObservedScreen = currentScreen
          }
        }

        BackHandler(
          enabled = currentScreen != AppScreen.DASHBOARD || backStack.isNotEmpty()
        ) {
          val previousScreen = backStack.lastOrNull() ?: AppScreen.DASHBOARD
          if (backStack.isNotEmpty()) {
            backStack.removeAt(backStack.lastIndex)
          }
          handlingBackNavigation = true
          viewModel.setScreen(previousScreen)
        }

        val host = LocalView.current
        val notice by viewModel.restoreNotice.collectAsStateWithLifecycle()
        CompositionLocalProvider(LocalFreezeDashboard provides {
          backdrop = runCatching {
            val scale = minOf(1f, 960f / maxOf(host.width, host.height))
            android.graphics.Bitmap.createBitmap((host.width * scale).toInt(), (host.height * scale).toInt(),
              android.graphics.Bitmap.Config.ARGB_8888).also { bitmap ->
              host.draw(android.graphics.Canvas(bitmap).apply { scale(scale, scale) })
            }
          }.getOrNull()
        }) {
          com.example.ui.VerbesserungenAnschluss.modul?.Beobachten(viewModel)
          ReceiptAppUi(viewModel = viewModel)
        }
        notice?.let { result ->
          RestoreStatusDialog(result, close = {
            backdrop = null
            viewModel.restoreNotice.value = null
          })
        }
        }
      }
    }
  }
}
