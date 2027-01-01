package com.jarvis.assistant.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class BackupCryptoTest {
    private val data = ByteArray(200_000) { (it * 31).toByte() }

    private fun seal(): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.encrypting(out, "secret-pass".toCharArray()).use { it.write(data) }
        return out.toByteArray()
    }

    private fun open(bytes: ByteArray, password: String = "secret-pass") =
        BackupCrypto.decrypting(ByteArrayInputStream(bytes), password.toCharArray()).readBytes()

    @Test
    fun roundTripAcrossSeveralChunks() = assertArrayEquals(data, open(seal()))

    @Test
    fun wrongPasswordTamperingAndTruncationAreRefused() {
        val sealed = seal()
        assertThrows(IOException::class.java) { open(sealed, "other-pass") }
        val changed = sealed.copyOf().also { it[100] = (it[100] + 1).toByte() }
        assertThrows(IOException::class.java) { open(changed) }
        assertThrows(IOException::class.java) { open(sealed.copyOf(sealed.size - 10)) }
        assertThrows(IOException::class.java) { open(sealed.copyOf(5 + 16 + 5 + 65_552)) }
    }

    @Test
    fun pathsCannotEscape() {
        assertThrows(IOException::class.java) { BackupCrypto.safeFile(File("/tmp/x"), "../y") }
    }
}
