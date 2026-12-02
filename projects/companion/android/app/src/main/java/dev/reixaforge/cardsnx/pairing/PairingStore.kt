package dev.reixaforge.cardsnx.pairing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Persists the single paired Switch. */
class PairingStore(private val dataStore: DataStore<Preferences>) {
    val paired: Flow<PairedSwitch?> = dataStore.data.map { prefs ->
        prefs[KEY]?.let { PairedSwitch(it, prefs[IP]) }
    }

    suspend fun save(s: PairedSwitch) {
        dataStore.edit { prefs ->
            prefs[KEY] = s.key
            if (s.ip != null) prefs[IP] = s.ip else prefs.remove(IP)
        }
    }

    suspend fun forget() {
        dataStore.edit { prefs ->
            prefs.remove(KEY)
            prefs.remove(IP)
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("key")
        val IP = stringPreferencesKey("ip")
    }
}
