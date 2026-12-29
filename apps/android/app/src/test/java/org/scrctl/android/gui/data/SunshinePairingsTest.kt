package org.scrctl.android.gui.data

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SunshinePairingsTest {
    @get:Rule val folder = TemporaryFolder()

    // A deterministic fixture checks the endpoint binding passed to both Keystore operations.
    private fun store() = SunshinePairings(
        folder.root,
        encrypt = { identity, binding -> binding + identity },
        decrypt = { payload, binding ->
            check(payload.copyOfRange(0, binding.size).contentEquals(binding))
            payload.copyOfRange(binding.size, payload.size)
        },
    )

    @Test fun identitiesAreScopedToTheHostAndPortAcrossReopens() {
        val first = "host.local:47989"
        val second = "host.local:48000"
        val identity = byteArrayOf(0, -1, 42, 0, 127)
        val store = store()
        assertTrue(store.save(first, store.read(first), identity))
        assertArrayEquals(identity, store().read(first).identity)
        assertNull(store.read(second).identity)
        assertNull(store.read("other.local:47989").identity)
        val directory = File(folder.root, "sunshine")
        val original = directory.listFiles()!!.single()
        assertFalse(original.name.contains("host.local"))
        assertTrue(store.save(second, store.read(second), byteArrayOf(77)))
        val other = directory.listFiles()!!.single { it != original }
        original.copyTo(other, overwrite = true)
        assertTrue(store.read(second).unreadable)
        store.delete(first)
        assertNull(store.read(first).envelope)
        assertTrue(store.read(second).unreadable)
    }

    @Test fun stalePairingCannotOverwriteNewerKeysOrUndoDeletion() {
        val endpoint = "[::1]:47989"
        val store = store()
        val absent = store.read(endpoint)
        assertFalse(store.save(endpoint, absent, byteArrayOf()))
        assertTrue(store.save(endpoint, absent, byteArrayOf(1)))
        assertFalse(store.save(endpoint, absent, byteArrayOf(2)))
        val paired = store.read(endpoint)
        assertTrue(store.save(endpoint, paired, byteArrayOf(3)))
        assertFalse(store.save(endpoint, paired, byteArrayOf(4)))
        assertArrayEquals(byteArrayOf(3), store.read(endpoint).identity)
        val latest = store.read(endpoint)
        store.delete(endpoint)
        assertFalse(store.save(endpoint, latest, byteArrayOf(5)))
    }
}
