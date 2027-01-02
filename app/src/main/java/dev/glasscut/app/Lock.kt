package dev.glasscut.app

import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class NeedsPassword : Exception("This project has a password")
class Expired : Exception("This project file has expired")

/** Password protection for project files. */
object Lock {
    private val MARK = "GCLOCK1\n".toByteArray()
    private val CHECK = "opened".toByteArray()

    private fun cipher(mode: Int, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 20_000, 128)).encoded
        return Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
    }

    /** Everything written to the result is encrypted into [out]. */
    fun seal(out: OutputStream, password: String): OutputStream {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(16).also(random::nextBytes)
        out.write(MARK)
        out.write(salt)
        out.write(iv)
        return CipherOutputStream(out, cipher(Cipher.ENCRYPT_MODE, password, salt, iv)).also { it.write(CHECK) }
    }

    /** The plain contents of [input], which may or may not be locked. */
    fun open(input: InputStream, password: String): InputStream {
        val peek = PushbackInputStream(input, MARK.size)
        val head = ByteArray(MARK.size)
        val got = read(peek, head)
        if (got < MARK.size || !head.contentEquals(MARK)) {
            peek.unread(head, 0, got)
            return peek
        }
        if (password.isEmpty()) throw NeedsPassword()
        val salt = ByteArray(16).also { read(peek, it) }
        val iv = ByteArray(16).also { read(peek, it) }
        val plain = CipherInputStream(peek, cipher(Cipher.DECRYPT_MODE, password, salt, iv))
        val check = ByteArray(CHECK.size).also { read(plain, it) }
        if (!check.contentEquals(CHECK)) throw NeedsPassword()
        return plain
    }

    private fun read(input: InputStream, into: ByteArray): Int {
        var n = 0
        while (n < into.size) {
            val got = input.read(into, n, into.size - n)
            if (got < 0) break
            n += got
        }
        return n
    }
}
