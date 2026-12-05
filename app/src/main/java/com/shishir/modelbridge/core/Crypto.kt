package com.shishir.modelbridge.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.SecretKeySpec

/**
 * Keystore-backed encryption for secrets at rest (API keys, GitHub token, scoped tokens).
 * Ciphertext format: "enc1:" + base64(iv || ciphertext+tag). Values without the prefix are
 * legacy plaintext and are returned unchanged (transparent migration on next save).
 */
object SecretBox {
    private const val ALIAS = "modelbridge_secrets"
    private const val PREFIX = "enc1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun seal(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            PREFIX + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    fun open(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        return runCatching {
            val raw = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            String(c.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        }.getOrDefault("")
    }

    /** Seal every secret field of a state snapshot (used before writing to disk). */
    fun sealState(s: PersistedState): PersistedState = s.copy(
        keys = s.keys.map { it.copy(apiKey = seal(it.apiKey)) },
        settings = s.settings.copy(
            githubToken = seal(s.settings.githubToken),
            localApiKey = seal(s.settings.localApiKey),
            scopedKeys = s.settings.scopedKeys.map { it.copy(token = seal(it.token)) },
            mcpServers = s.settings.mcpServers.map { it.copy(token = seal(it.token)) }
        )
    )

    /** Reverse of [sealState]; legacy plaintext passes through untouched. */
    fun openState(s: PersistedState): PersistedState = s.copy(
        keys = s.keys.map { it.copy(apiKey = open(it.apiKey)) },
        settings = s.settings.copy(
            githubToken = open(s.settings.githubToken),
            localApiKey = open(s.settings.localApiKey),
            scopedKeys = s.settings.scopedKeys.map { it.copy(token = open(it.token)) },
            mcpServers = s.settings.mcpServers.map { it.copy(token = open(it.token)) }
        )
    )
}

/** Passphrase-encrypted backup envelope (PBKDF2-HMAC-SHA256 + AES-GCM), portable across devices. */
object BackupCrypto {
    private const val MAGIC = "MBBK1:"

    fun encrypt(json: String, passphrase: String): String {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val key = derive(passphrase, salt)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val body = c.doFinal(json.toByteArray(Charsets.UTF_8))
        return MAGIC + java.util.Base64.getEncoder().encodeToString(salt + iv + body)
    }

    fun decrypt(blob: String, passphrase: String): String {
        require(blob.startsWith(MAGIC)) { "Not a ModelBridge backup file" }
        val raw = java.util.Base64.getDecoder().decode(blob.removePrefix(MAGIC))
        require(raw.size > 28) { "Backup file is truncated" }
        val salt = raw.copyOfRange(0, 16)
        val iv = raw.copyOfRange(16, 28)
        val key = derive(passphrase, salt)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(c.doFinal(raw.copyOfRange(28, raw.size)), Charsets.UTF_8)
    }

    private fun derive(passphrase: String, salt: ByteArray): SecretKey {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 120_000, 256)
        return SecretKeySpec(f.generateSecret(spec).encoded, "AES")
    }
}