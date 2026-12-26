package com.babofon.app.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupCryptoTest {

  @Test
  fun encryptAndDecrypt_roundTripsPlaintextAndDetectsHeader() {
    val plaintext = "Babofon encrypted backup payload тест 🚀".toByteArray(Charsets.UTF_8)
    val encryptedOut = ByteArrayOutputStream()
    BackupCrypto.encryptToStream(
      outputStream = encryptedOut,
      password = "secret-pass-123".toCharArray(),
      iterations = 100_000,
    ) { out ->
      out.write(plaintext)
    }

    val encryptedBytes = encryptedOut.toByteArray()
    assertTrue(BackupCrypto.isEncryptedHeader(encryptedBytes))
    assertFalse(BackupCrypto.isEncryptedHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0)))
    assertFalse(BackupCrypto.isEncryptedHeader(byteArrayOf('B'.code.toByte()), length = 1))

    val decrypted = BackupCrypto.decryptToBytes(
      inputStream = ByteArrayInputStream(encryptedBytes),
      password = "secret-pass-123".toCharArray(),
    )
    assertArrayEquals(plaintext, decrypted)
  }

  @Test
  fun encryptToStream_withZipOutputStreamUseDoesNotFlushOrDoubleCloseStrictOutputStream() {
    // Regression test for Bug D2: SAF DocumentsProvider streams throw IOException on flush() after close().
    val rawBytes = ByteArrayOutputStream()
    var closeCount = 0
    val strictStream = object : FilterOutputStream(rawBytes) {
      private var closed = false
      override fun write(b: ByteArray, off: Int, len: Int) {
        if (closed) throw IOException("Stream closed on write")
        out.write(b, off, len)
      }
      override fun write(b: Int) {
        if (closed) throw IOException("Stream closed on write")
        out.write(b)
      }
      override fun flush() {
        if (closed) throw IOException("Stream closed on flush")
        out.flush()
      }
      override fun close() {
        if (closed) throw IOException("Stream already closed")
        closed = true
        closeCount++
        out.close()
      }
    }

    BackupCrypto.encryptToStream(
      outputStream = strictStream,
      password = "unicode-пароль-🔐".toCharArray(),
      iterations = 100_000,
    ) { target ->
      ZipOutputStream(target).use { zip ->
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write("""{"version":1}""".toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }

    assertEquals(1, closeCount)
    val decryptedZip = BackupCrypto.decryptToBytes(
      inputStream = ByteArrayInputStream(rawBytes.toByteArray()),
      password = "unicode-пароль-🔐".toCharArray(),
    )
    ZipInputStream(ByteArrayInputStream(decryptedZip)).use { zis ->
      val entry = zis.nextEntry
      assertEquals("manifest.json", entry?.name)
      assertEquals("""{"version":1}""", zis.readBytes().toString(Charsets.UTF_8))
    }
  }

  @Test
  fun encryptAndDecrypt_handlesEmptyAndLargePayloadsWithRandomSaltAndIv() {
    val emptyOut = ByteArrayOutputStream()
    BackupCrypto.encryptToStream(emptyOut, "pw".toCharArray(), iterations = 100_000) { }
    val emptyPlain = BackupCrypto.decryptToBytes(ByteArrayInputStream(emptyOut.toByteArray()), "pw".toCharArray())
    assertEquals(0, emptyPlain.size)

    val large = ByteArray(256 * 1024) { (it % 251).toByte() }
    val out1 = ByteArrayOutputStream()
    val out2 = ByteArrayOutputStream()
    BackupCrypto.encryptToStream(out1, "same-pass".toCharArray(), iterations = 100_000) { it.write(large) }
    BackupCrypto.encryptToStream(out2, "same-pass".toCharArray(), iterations = 100_000) { it.write(large) }

    // Random salt + IV ensure non-deterministic ciphertext
    assertFalse(out1.toByteArray().contentEquals(out2.toByteArray()))
    assertArrayEquals(large, BackupCrypto.decryptToBytes(ByteArrayInputStream(out1.toByteArray()), "same-pass".toCharArray()))
    assertArrayEquals(large, BackupCrypto.decryptToBytes(ByteArrayInputStream(out2.toByteArray()), "same-pass".toCharArray()))
  }

  @Test
  fun encryptAndDecrypt_validatePasswordAndIterationBounds() {
    try {
      BackupCrypto.encryptToStream(ByteArrayOutputStream(), charArrayOf(), iterations = 100_000) { }
      fail("Expected IllegalArgumentException for empty password")
    } catch (_: IllegalArgumentException) {
      // expected
    }

    try {
      BackupCrypto.encryptToStream(ByteArrayOutputStream(), "pw".toCharArray(), iterations = 1_000) { }
      fail("Expected IllegalArgumentException for low iterations")
    } catch (_: IllegalArgumentException) {
      // expected
    }

    try {
      BackupCrypto.encryptToStream(ByteArrayOutputStream(), "pw".toCharArray(), iterations = 2_000_000) { }
      fail("Expected IllegalArgumentException for huge iterations")
    } catch (_: IllegalArgumentException) {
      // expected
    }

    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(ByteArray(64)), charArrayOf())
      fail("Expected BackupPasswordRequiredException for empty password")
    } catch (_: BackupPasswordRequiredException) {
      // expected
    }
  }

  @Test
  fun decrypt_rejectsWrongPasswordTamperedBytesTruncatedStreamsBadVersionAndOversizedPayloads() {
    val encryptedOut = ByteArrayOutputStream()
    BackupCrypto.encryptToStream(
      outputStream = encryptedOut,
      password = "correct-password".toCharArray(),
      iterations = 100_000,
    ) { out ->
      out.write("sensitive data payload for integrity check".toByteArray(Charsets.UTF_8))
    }
    val validBytes = encryptedOut.toByteArray()

    // Wrong password
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(validBytes), "wrong-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for wrong password")
    } catch (_: BackupInvalidPasswordException) {
    }

    // Tampered salt (header AAD mismatch)
    val tamperedSalt = validBytes.copyOf()
    tamperedSalt[15] = (tamperedSalt[15].toInt() xor 0xFF).toByte()
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(tamperedSalt), "correct-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for tampered salt")
    } catch (_: BackupInvalidPasswordException) {
    }

    // Tampered IV
    val tamperedIv = validBytes.copyOf()
    tamperedIv[35] = (tamperedIv[35].toInt() xor 0x0F).toByte()
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(tamperedIv), "correct-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for tampered IV")
    } catch (_: BackupInvalidPasswordException) {
    }

    // Tampered ciphertext / GCM tag
    val tamperedCipher = validBytes.copyOf()
    tamperedCipher[tamperedCipher.lastIndex - 2] = (tamperedCipher[tamperedCipher.lastIndex - 2].toInt() xor 0x01).toByte()
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(tamperedCipher), "correct-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for tampered ciphertext")
    } catch (_: BackupInvalidPasswordException) {
    }

    // Unsupported format version
    val badVersion = validBytes.copyOf()
    badVersion[8] = 2
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(badVersion), "correct-password".toCharArray())
      fail("Expected IllegalArgumentException for unsupported version")
    } catch (_: IllegalArgumentException) {
    }

    // Truncated stream (shorter than 41-byte header, and header-only without tag)
    for (cut in listOf(0, 10, 41, 45)) {
      try {
        BackupCrypto.decryptToBytes(ByteArrayInputStream(validBytes.copyOf(cut)), "correct-password".toCharArray())
        fail("Expected BackupInvalidPasswordException for truncated length $cut")
      } catch (_: BackupInvalidPasswordException) {
      }
    }

    // Payload exceeding maxPlaintextBytes
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(validBytes), "correct-password".toCharArray(), maxPlaintextBytes = 5)
      fail("Expected IllegalArgumentException for oversized payload")
    } catch (_: IllegalArgumentException) {
    }
    assertNotEquals(0, validBytes.size)
  }
}
