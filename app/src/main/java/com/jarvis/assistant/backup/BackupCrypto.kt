package com.jarvis.assistant.backup

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password encryption for backup files: PBKDF2 key, AES-256-GCM in independent 64 KB chunks, so a large
 * backup never has to fit in memory. The chunk number is the nonce and "last chunk" is authenticated,
 * so a changed, reordered or cut-off file is refused.
 */
object BackupCrypto {
    private val MAGIC = "JVBK1".toByteArray()
    private const val SALT = 16
    private const val ITERATIONS = 210_000
    private const val CHUNK = 64 * 1024
    private const val TAG_BYTES = 16

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    private fun cipher(mode: Int, key: SecretKeySpec, salt: ByteArray, index: Long, last: Boolean): Cipher {
        val nonce = ByteArray(12)
        for (i in 0 until 8) nonce[11 - i] = (index ushr (8 * i)).toByte()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(MAGIC); updateAAD(salt); updateAAD(byteArrayOf(if (last) 1 else 0))
        }
    }

    /** Closing the returned stream writes the final chunk and closes [sink]. */
    fun encrypting(sink: OutputStream, password: CharArray): OutputStream {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val key = key(password, salt)
        val out = DataOutputStream(sink)
        out.write(MAGIC); out.write(salt)
        return object : OutputStream() {
            private val buffer = ByteArray(CHUNK)
            private var used = 0
            private var index = 0L
            private var closed = false

            private fun seal(last: Boolean) {
                val sealed = cipher(Cipher.ENCRYPT_MODE, key, salt, index++, last).doFinal(buffer, 0, used)
                out.writeBoolean(last); out.writeInt(sealed.size); out.write(sealed)
                used = 0
            }

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                var left = len
                while (left > 0) {
                    if (used == CHUNK) seal(false)
                    val n = minOf(left, CHUNK - used)
                    System.arraycopy(b, at, buffer, used, n)
                    used += n; at += n; left -= n
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                seal(true)
                out.close()
            }
        }
    }

    fun decrypting(source: InputStream, password: CharArray): InputStream {
        val input = DataInputStream(source)
        val magic = ByteArray(MAGIC.size).also { input.readFully(it) }
        if (!magic.contentEquals(MAGIC)) throw IOException("This is not a Jarvis backup file.")
        val salt = ByteArray(SALT).also { input.readFully(it) }
        val key = key(password, salt)
        return object : InputStream() {
            private var chunk = ByteArrayInputStream(ByteArray(0))
            private var index = 0L
            private var finished = false

            private fun fill(): Boolean {
                while (chunk.available() == 0) {
                    if (finished) return false
                    val last = input.readBoolean()
                    val size = input.readInt()
                    if (size < TAG_BYTES || size > CHUNK + TAG_BYTES) throw IOException("The backup file is damaged.")
                    val sealed = ByteArray(size).also { input.readFully(it) }
                    val plain = try {
                        cipher(Cipher.DECRYPT_MODE, key, salt, index++, last).doFinal(sealed)
                    } catch (e: Exception) {
                        throw IOException("Wrong password, or the backup file is damaged.")
                    }
                    finished = last
                    chunk = ByteArrayInputStream(plain)
                }
                return true
            }

            override fun read(): Int = if (fill()) chunk.read() else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                if (len == 0) 0 else if (fill()) chunk.read(b, off, len) else -1

            override fun close() = input.close()
        }
    }

    /** Resolves an archive entry inside [root], refusing names that would escape it. */
    fun safeFile(root: File, name: String): File {
        val file = File(root, name)
        if (!file.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw IOException("Unsafe path in backup.")
        return file
    }
}
