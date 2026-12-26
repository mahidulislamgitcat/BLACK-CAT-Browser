package app.blackcat.browser.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EncryptedBrowserBackupTest {
    @Test fun pbkdf2Sha256MatchesKnownVector() {
        val actual = EncryptedBrowserBackup.deriveKeyBytes(
            "password".toCharArray(),
            "salt".toByteArray(),
            iterations = 1
        )
        val expected = "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(expected, actual)
        actual.fill(0)
    }

    @Test fun encryptedBackupRoundTrips() {
        val plain = """{"format":"black-cat-browser-backup","value":"hello"}""".toByteArray()
        val password = "correct horse battery".toCharArray()
        val encrypted = EncryptedBrowserBackup.encrypt(plain, password)
        assertArrayEquals(plain, EncryptedBrowserBackup.decrypt(encrypted, password))
        encrypted.fill(0)
        password.fill('\u0000')
    }

    @Test fun rejectsWrongPassphrase() {
        val encrypted = EncryptedBrowserBackup.encrypt(
            "private browser data".toByteArray(),
            "correct horse battery".toCharArray()
        )
        assertThrows(SecurityException::class.java) {
            EncryptedBrowserBackup.decrypt(encrypted, "wrong passphrase 123".toCharArray())
        }
        encrypted.fill(0)
    }

    @Test fun rejectsUnknownEnvelope() {
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBrowserBackup.decrypt(ByteArray(64), "correct horse battery".toCharArray())
        }
    }

    @Test fun rejectsShortPassphrase() {
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBrowserBackup.encrypt(byteArrayOf(1), "short".toCharArray())
        }
    }

    @Test fun rejectsTamperedCiphertext() {
        val encrypted = EncryptedBrowserBackup.encrypt(
            "backup data".toByteArray(),
            "correct horse battery".toCharArray()
        )
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(SecurityException::class.java) {
            EncryptedBrowserBackup.decrypt(encrypted, "correct horse battery".toCharArray())
        }
        encrypted.fill(0)
    }
}
