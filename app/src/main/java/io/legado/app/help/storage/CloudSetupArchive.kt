package io.legado.app.help.storage

import io.legado.app.domain.model.settings.CLOUD_SETUP_MAX_PASSWORD_LENGTH
import io.legado.app.domain.model.settings.CLOUD_SETUP_MIN_PASSWORD_LENGTH
import io.legado.app.domain.model.settings.CloudSetupProfile
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The versioned header is followed by a salt, nonce and an authenticated gzip payload. */
internal object CloudSetupArchive {
    private val header = "LEGADO-CLOUD-SETUP\u0001".encodeToByteArray()
    private val random = SecureRandom()
    private const val SALT_LENGTH = 16
    private const val NONCE_LENGTH = 12
    private const val TAG_BITS = 128
    private const val KDF_ITERATIONS = 600_000
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_ARCHIVE_BYTES = MAX_JSON_BYTES + 4096

    fun encode(profile: CloudSetupProfile, password: String): ByteArray {
        require(validPassword(password))
        val json = Json.encodeToString(profile).encodeToByteArray()
        val compressed = try {
            require(json.size <= MAX_JSON_BYTES)
            ByteArrayOutputStream().use { bytes ->
                GZIPOutputStream(bytes).use { it.write(json) }
                bytes.toByteArray()
            }
        } finally {
            json.fill(0)
        }
        val salt = ByteArray(SALT_LENGTH).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LENGTH).also(random::nextBytes)
        return try {
            header + salt + nonce + cipher(Cipher.ENCRYPT_MODE, password, salt, nonce).doFinal(compressed)
        } finally {
            compressed.fill(0)
        }
    }

    fun decode(input: InputStream, password: String): CloudSetupProfile {
        require(validPassword(password))
        val bytes = input.readBounded(MAX_ARCHIVE_BYTES)
        val nonceOffset = header.size + SALT_LENGTH
        val payloadOffset = nonceOffset + NONCE_LENGTH
        require(bytes.size >= payloadOffset + TAG_BITS / 8)
        require(bytes.copyOfRange(0, header.size).contentEquals(header))
        val salt = bytes.copyOfRange(header.size, nonceOffset)
        val nonce = bytes.copyOfRange(nonceOffset, payloadOffset)
        val compressed = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
            .doFinal(bytes, payloadOffset, bytes.size - payloadOffset)
        return try {
            val json = GZIPInputStream(compressed.inputStream()).use { it.readBounded(MAX_JSON_BYTES) }
            try {
                Json.decodeFromString(json.decodeToString(throwOnInvalidSequence = true))
            } finally {
                json.fill(0)
            }
        } finally {
            compressed.fill(0)
        }
    }

    private fun validPassword(password: String) =
        password.length in CLOUD_SETUP_MIN_PASSWORD_LENGTH..CLOUD_SETUP_MAX_PASSWORD_LENGTH && password.isNotBlank()

    private fun cipher(mode: Int, password: String, salt: ByteArray, nonce: ByteArray): Cipher {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, KDF_ITERATIONS, 256)
        chars.fill('\u0000')
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(header)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun InputStream.readBounded(limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            require(count <= limit - output.size())
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
