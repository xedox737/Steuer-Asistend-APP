package com.example.app.darstellung

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PersistentPreferenceInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DarstellungStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun startsWithEverythingVisibleAndKeepsChanges() {
        assertEquals(Darstellung(true, true, Vorschaugroesse.MITTEL), DarstellungStore(context).laden())
        val changed = Darstellung(immobilienbilder = false, belegvorschauen = true, groesse = Vorschaugroesse.GROSS)
        DarstellungStore(context).speichern(changed)
        assertEquals(changed, DarstellungStore(context).laden())
    }

    @Test fun unknownStoredSizeFallsBackToMedium() {
        context.getSharedPreferences(DarstellungStore.PREFS, 0).edit().putString("preview_size", "RIESIG").commit()
        assertEquals(Vorschaugroesse.MITTEL, DarstellungStore(context).laden().groesse)
    }

    @Test fun colorSchemeFollowsTheDeviceUntilChosen() {
        assertEquals(Farbschema.SYSTEM, DarstellungStore(context).laden().farbschema)
        assertTrue(Farbschema.SYSTEM.istDunkel(true)); assertFalse(Farbschema.SYSTEM.istDunkel(false))
        assertFalse(Farbschema.HELL.istDunkel(true)); assertTrue(Farbschema.DUNKEL.istDunkel(false))
        context.getSharedPreferences(DarstellungStore.PREFS, 0).edit().putString("color_scheme", "BUNT").commit()
        assertEquals(Farbschema.SYSTEM, DarstellungStore(context).laden().farbschema)
    }

    @Test fun reportsOnlyChangesOfTheColorScheme() = runBlocking {
        val store = DarstellungStore(context)
        val seen = mutableListOf<Farbschema>()
        val job = launch(Dispatchers.Unconfined) { store.farbschema().toList(seen) }
        store.speichern(Darstellung(farbschema = Farbschema.DUNKEL))
        store.speichern(Darstellung(farbschema = Farbschema.DUNKEL, belegvorschauen = false))
        store.speichern(Darstellung(farbschema = Farbschema.HELL))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        job.cancel()
        assertEquals(listOf(Farbschema.SYSTEM, Farbschema.DUNKEL, Farbschema.HELL), seen)
    }

    @Test fun staysOnThisDeviceAndOutOfBackups() =
        assertEquals(PersistentPreferenceInventory.Kind.LOCAL_ONLY, PersistentPreferenceInventory.stores.single { it.name == DarstellungStore.PREFS }.kind)
}
