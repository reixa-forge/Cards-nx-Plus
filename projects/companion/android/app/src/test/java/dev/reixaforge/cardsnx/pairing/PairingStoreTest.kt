package dev.reixaforge.cardsnx.pairing

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PairingStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun save_read_forget() = runTest {
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { tmp.newFile("p.preferences_pb").also { it.delete() } }
        val store = PairingStore(ds)
        assertNull(store.paired.first())
        val s = PairedSwitch("0123456789abcdef0123456789abcdef", "192.168.1.37")
        store.save(s)
        assertEquals(s, store.paired.first())
        store.save(s.copy(ip = null))
        assertEquals(s.copy(ip = null), store.paired.first())
        store.forget()
        assertNull(store.paired.first())
    }
}
