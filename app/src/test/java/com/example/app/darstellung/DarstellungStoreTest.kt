package com.example.app.darstellung

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PersistentPreferenceInventory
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

    @Test fun staysOnThisDeviceAndOutOfBackups() =
        assertEquals(PersistentPreferenceInventory.Kind.LOCAL_ONLY, PersistentPreferenceInventory.stores.single { it.name == DarstellungStore.PREFS }.kind)
}
