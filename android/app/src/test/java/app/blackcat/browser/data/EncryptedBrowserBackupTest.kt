package app.blackcat.browser.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EncryptedBrowserBackupTest {
    @Test fun encryptedBackupRoundTrips() {
        val plain = """{"format":"black-cat-browser-backup","value":"hello"}""".toByteArray()
        val password = "correct horse battery".toCharArray()
        val encrypted = EncryptedBrowserBackup.encrypt(plain, password)
        assertArrayEquals(plain, EncryptedBrowserBackup.decrypt(encrypted, password))
    }

    @Test fun rejectsWrongPassphrase() {
        val encrypted = EncryptedBrowserBackup.encrypt(
            "private browser data".toByteArray(),
            "correct horse battery".toCharArray()
        )
        assertThrows(SecurityException::class.java) {
            EncryptedBrowserBackup.decrypt(encrypted, "wrong passphrase 123".toCharArray())
        }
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
}
