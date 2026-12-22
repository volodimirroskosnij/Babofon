package com.babofon.app.data.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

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

    val decrypted = BackupCrypto.decryptToBytes(
      inputStream = ByteArrayInputStream(encryptedBytes),
      password = "secret-pass-123".toCharArray(),
    )
    assertArrayEquals(plaintext, decrypted)
  }

  @Test
  fun decrypt_rejectsWrongPasswordAndTamperedHeaderOrCiphertext() {
    val encryptedOut = ByteArrayOutputStream()
    BackupCrypto.encryptToStream(
      outputStream = encryptedOut,
      password = "correct-password".toCharArray(),
      iterations = 100_000,
    ) { out ->
      out.write("sensitive data".toByteArray(Charsets.UTF_8))
    }
    val validBytes = encryptedOut.toByteArray()

    // Wrong password
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(validBytes), "wrong-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for wrong password")
    } catch (_: BackupInvalidPasswordException) {
      // expected
    }

    // Tampered header (salt byte flipped — AAD mismatch)
    val tamperedHeader = validBytes.copyOf()
    tamperedHeader[15] = (tamperedHeader[15].toInt() xor 0xFF).toByte()
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(tamperedHeader), "correct-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for tampered header")
    } catch (_: BackupInvalidPasswordException) {
      // expected
    }

    // Tampered ciphertext byte
    val tamperedCipher = validBytes.copyOf()
    tamperedCipher[tamperedCipher.lastIndex - 2] = (tamperedCipher[tamperedCipher.lastIndex - 2].toInt() xor 0x01).toByte()
    try {
      BackupCrypto.decryptToBytes(ByteArrayInputStream(tamperedCipher), "correct-password".toCharArray())
      fail("Expected BackupInvalidPasswordException for tampered ciphertext")
    } catch (_: BackupInvalidPasswordException) {
      // expected
    }
  }
}
