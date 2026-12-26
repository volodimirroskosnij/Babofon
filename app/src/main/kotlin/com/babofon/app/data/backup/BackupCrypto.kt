package com.babofon.app.data.backup

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPasswordRequiredException : Exception("Backup archive is password-protected")

class BackupInvalidPasswordException : Exception("Invalid backup password or corrupted archive")

/**
 * Authenticated encryption wrapper (PBKDF2WithHmacSHA256 + AES-256-GCM) for Babofon backups.
 *
 * Binary format (41-byte authenticated header followed by AES-256-GCM ciphertext + 16-byte tag):
 * - 8 bytes: ASCII magic "BABOFON1"
 * - 1 byte:  format version (0x01)
 * - 4 bytes: big-endian PBKDF2 iteration count
 * - 16 bytes: random salt
 * - 12 bytes: random GCM IV (96-bit)
 * - remaining bytes: AES-256-GCM ciphertext + 128-bit authentication tag (with the 41-byte header as AAD)
 */
object BackupCrypto {
  private val MAGIC = byteArrayOf('B'.code.toByte(), 'A'.code.toByte(), 'B'.code.toByte(), 'O'.code.toByte(), 'F'.code.toByte(), 'O'.code.toByte(), 'N'.code.toByte(), '1'.code.toByte())
  private const val FORMAT_VERSION: Byte = 1
  private const val DEFAULT_ITERATIONS = 200_000
  private const val MIN_ITERATIONS = 100_000
  private const val MAX_ITERATIONS = 1_000_000
  private const val SALT_BYTES = 16
  private const val IV_BYTES = 12
  private const val KEY_BITS = 256
  private const val GCM_TAG_BITS = 128
  private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
  const val MAGIC_LENGTH = 8
  private const val HEADER_BYTES = MAGIC_LENGTH + 1 + 4 + SALT_BYTES + IV_BYTES
  const val MAX_ENCRYPTED_PAYLOAD_BYTES = 26 * 1024 * 1024

  fun isEncryptedHeader(prefix: ByteArray, length: Int = prefix.size): Boolean {
    if (length < MAGIC_LENGTH) return false
    for (i in 0 until MAGIC_LENGTH) {
      if (prefix[i] != MAGIC[i]) return false
    }
    return true
  }

  fun encryptToStream(
    outputStream: OutputStream,
    password: CharArray,
    iterations: Int = DEFAULT_ITERATIONS,
    writePlaintext: (OutputStream) -> Unit,
  ) {
    require(password.isNotEmpty()) { "Backup password must not be empty" }
    require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsupported iteration count" }

    val secureRandom = SecureRandom()
    val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
    val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
    val header = buildHeader(iterations = iterations, salt = salt, iv = iv)

    val keyBytes = deriveKeyBytes(password, salt, iterations)
    try {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
      cipher.updateAAD(header)

      outputStream.write(header)
      outputStream.flush()
      CipherOutputStream(outputStream, cipher).use { cipherOut ->
        val nonClosingOut = object : FilterOutputStream(cipherOut) {
          override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
          }
          override fun close() {
            // Let outer CipherOutputStream.use perform the single final flush & close (GCM tag).
            out.flush()
          }
        }
        writePlaintext(nonClosingOut)
        cipherOut.flush()
      }
    } finally {
      keyBytes.fill(0)
    }
  }

  /**
   * Decrypts and authenticates the full AES-256-GCM payload before returning plaintext bytes,
   * ensuring tampered ciphertext is never exposed to the ZIP parser.
   */
  fun decryptToBytes(
    inputStream: InputStream,
    password: CharArray,
    maxPlaintextBytes: Int = MAX_ENCRYPTED_PAYLOAD_BYTES,
  ): ByteArray {
    if (password.isEmpty()) throw BackupPasswordRequiredException()

    val dataIn = DataInputStream(inputStream)
    val header = ByteArray(HEADER_BYTES)
    try {
      dataIn.readFully(header)
    } catch (_: EOFException) {
      throw BackupInvalidPasswordException()
    }
    if (!isEncryptedHeader(header, HEADER_BYTES)) {
      throw BackupInvalidPasswordException()
    }
    val version = header[MAGIC_LENGTH]
    if (version != FORMAT_VERSION) {
      throw IllegalArgumentException("Unsupported encrypted backup version: $version")
    }
    val iterations = ((header[9].toInt() and 0xFF) shl 24) or
      ((header[10].toInt() and 0xFF) shl 16) or
      ((header[11].toInt() and 0xFF) shl 8) or
      (header[12].toInt() and 0xFF)
    if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
      throw BackupInvalidPasswordException()
    }
    val salt = header.copyOfRange(13, 13 + SALT_BYTES)
    val iv = header.copyOfRange(13 + SALT_BYTES, HEADER_BYTES)

    val ciphertext = readBoundedAll(dataIn, maxPlaintextBytes + GCM_TAG_BYTES)
    if (ciphertext.size < GCM_TAG_BYTES) {
      throw BackupInvalidPasswordException()
    }

    val keyBytes = deriveKeyBytes(password, salt, iterations)
    return try {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
      cipher.updateAAD(header)
      cipher.doFinal(ciphertext)
    } catch (_: AEADBadTagException) {
      throw BackupInvalidPasswordException()
    } catch (_: Exception) {
      throw BackupInvalidPasswordException()
    } finally {
      keyBytes.fill(0)
    }
  }

  private fun buildHeader(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(HEADER_BYTES)
    DataOutputStream(out).use { dos ->
      dos.write(MAGIC)
      dos.writeByte(FORMAT_VERSION.toInt())
      dos.writeInt(iterations)
      dos.write(salt)
      dos.write(iv)
    }
    return out.toByteArray()
  }

  private fun deriveKeyBytes(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
    val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
    return try {
      SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
      spec.clearPassword()
    }
  }

  private fun readBoundedAll(input: InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
      val read = input.read(buf)
      if (read == -1) break
      if (read == 0) continue
      total += read
      if (total > maxBytes) {
        throw IllegalArgumentException("Encrypted backup archive exceeds safe size limit")
      }
      out.write(buf, 0, read)
    }
    return out.toByteArray()
  }
}
