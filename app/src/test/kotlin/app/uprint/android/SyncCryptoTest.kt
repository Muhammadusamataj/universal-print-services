package app.uprint.android

import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyncCryptoTest {
    private val salt = ByteArray(16) { it.toByte() }

    @Test
    fun sameSecretAndSaltDeriveTheSameKey() {
        assertArrayEquals(
            SyncCrypto.deriveKek("hunter2", salt).encoded,
            SyncCrypto.deriveKek("hunter2", salt).encoded,
        )
    }

    @Test
    fun differentSaltDerivesADifferentKey() {
        assertFalse(
            SyncCrypto.deriveKek("hunter2", salt).encoded
                .contentEquals(SyncCrypto.deriveKek("hunter2", ByteArray(16) { (it + 1).toByte() }).encoded),
        )
    }

    @Test
    fun passphraseWrapsAndUnwrapsTheMasterKey() {
        val master = SyncCrypto.newMasterKey()
        val wrapped = SyncCrypto.wrap(master, "correct horse", salt)
        assertArrayEquals(master.encoded, SyncCrypto.unwrap(wrapped, "correct horse", salt).encoded)
    }

    @Test
    fun recoveryKeyUnwrapsTheMasterKey() {
        val master = SyncCrypto.newMasterKey()
        val recovery = SyncCrypto.newRecoveryKey()
        assertArrayEquals(master.encoded, SyncCrypto.unwrap(SyncCrypto.wrap(master, recovery, salt), recovery, salt).encoded)
    }

    @Test
    fun wrongSecretIsRejected() {
        val wrapped = SyncCrypto.wrap(SyncCrypto.newMasterKey(), "right", salt)
        assertThrows(AEADBadTagException::class.java) { SyncCrypto.unwrap(wrapped, "wrong", salt) }
    }

    @Test
    fun recoveryKeysAreRandom() {
        assertNotEquals(SyncCrypto.newRecoveryKey(), SyncCrypto.newRecoveryKey())
    }
}
