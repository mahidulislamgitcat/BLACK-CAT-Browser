package app.blackcat.browser.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Password-based portable AES-256-GCM backup envelope. */
object EncryptedBrowserBackup {
    private val magic = byteArrayOf(0x42, 0x43, 0x41, 0x54) // BCAT
    private const val VERSION: Byte = 1
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + NONCE_BYTES

    fun encrypt(plainText: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 12) { "Use a passphrase with at least 12 characters." }
        val salt = ByteArray(SALT_BYTES)
        val nonce = ByteArray(NONCE_BYTES)
        SecureRandom().nextBytes(salt)
        SecureRandom().nextBytes(nonce)

        val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN).apply {
            put(magic)
            put(VERSION)
            putInt(ITERATIONS)
            put(salt)
            put(nonce)
        }.array()

        val key = deriveKey(passphrase, salt, ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header)
        val encrypted = cipher.doFinal(plainText)
        return header + encrypted
    }

    fun decrypt(envelope: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 12) { "Passphrase is too short." }
        require(envelope.size >= HEADER_BYTES + TAG_BITS / 8) { "Backup file is incomplete." }

        val buffer = ByteBuffer.wrap(envelope).order(ByteOrder.BIG_ENDIAN)
        val fileMagic = ByteArray(magic.size)
        buffer.get(fileMagic)
        require(fileMagic.contentEquals(magic)) { "This is not a BLACK CAT encrypted backup." }

        val version = buffer.get()
        require(version == VERSION) { "This backup version is not supported." }
        val iterations = buffer.int
        require(iterations == ITERATIONS) { "Backup key settings are not supported." }

        val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
        val nonce = ByteArray(NONCE_BYTES).also { buffer.get(it) }
        val header = envelope.copyOfRange(0, HEADER_BYTES)
        val cipherText = envelope.copyOfRange(HEADER_BYTES, envelope.size)
        val key = deriveKey(passphrase, salt, iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header)
        return try {
            cipher.doFinal(cipherText)
        } catch (error: AEADBadTagException) {
            throw SecurityException("Incorrect passphrase or damaged backup file.", error)
        } finally {
            salt.fill(0)
            nonce.fill(0)
            header.fill(0)
            cipherText.fill(0)
        }
    }

    private fun deriveKey(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int
    ): SecretKeySpec {
        val raw = deriveKeyBytes(passphrase, salt, iterations)
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    /**
     * PBKDF2-HMAC-SHA256 implemented with Android's HmacSHA256 primitive.
     * This keeps the same KDF available on API 23-25, where the named
     * PBKDF2WithHmacSHA256 SecretKeyFactory is not provided by Android.
     */
    internal fun deriveKeyBytes(
        passphrase: CharArray,
        salt: ByteArray,
        iterations: Int
    ): ByteArray {
        require(iterations > 0) { "PBKDF2 iteration count must be positive." }
        val encodedPassword = Charsets.UTF_8.encode(CharBuffer.wrap(passphrase))
        val passwordBytes = ByteArray(encodedPassword.remaining())
        encodedPassword.get(passwordBytes)
        if (encodedPassword.hasArray()) encodedPassword.array().fill(0)

        val block = ByteArray(salt.size + 4)
        salt.copyInto(block)
        block[block.lastIndex] = 1 // INT_32_BE(1), first PBKDF2 block.

        var currentU = ByteArray(0)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(passwordBytes, "HmacSHA256"))
            currentU = mac.doFinal(block)
            val derived = currentU.copyOf(KEY_BITS / 8)

            repeat(iterations - 1) {
                val previousU = currentU
                currentU = mac.doFinal(previousU)
                previousU.fill(0)
                for (index in derived.indices) {
                    derived[index] = (derived[index].toInt() xor currentU[index].toInt()).toByte()
                }
            }
            return derived
        } finally {
            passwordBytes.fill(0)
            block.fill(0)
            currentU.fill(0)
        }
    }
}
