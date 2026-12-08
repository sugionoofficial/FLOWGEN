package com.flowgen.ai.mail

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Akun Gmail (inbox asli) yang dibaca lewat IMAP dengan App Password. */
data class MailAccount(val email: String, val appPassword: String)

/**
 * Data Mail (port config.json Tempmail-MCP):
 *  - realInbox       = inbox asli tujuan forward SimpleLogin (dibaca via IMAP)
 *  - simpleLoginKey  = API key SimpleLogin
 *  - accounts        = akun Gmail {email, app password}
 */
data class MailConfig(
    val realInbox: String = "",
    val simpleLoginKey: String = "",
    val accounts: List<MailAccount> = emptyList()
) {
    fun account(email: String?): MailAccount? =
        if (email.isNullOrBlank()) null else accounts.firstOrNull { it.email.equals(email, true) }

    /** Inbox asli: realInbox bila terdaftar, kalau tidak akun pertama. */
    val inboxAccount: MailAccount? get() = account(realInbox) ?: accounts.firstOrNull()
}

/** Alias yang pernah dibuat (riwayat lokal, tanpa rahasia). */
data class MailAlias(
    val email: String,
    /** Tag (mode tag) atau alias id SimpleLogin (mode simplelogin). */
    val token: String,
    /** "tag" atau "simplelogin". */
    val mode: String,
    /** Inbox asli tempat pesan alias ini dibaca. */
    val inbox: String,
    val createdAt: Long
)

/**
 * Penanda "sedang menunggu kode verifikasi" untuk email tertentu. Dipakai banner
 * mail masuk & halaman login provider supaya kode terbaru untuk email ini
 * ditampilkan/diambil tanpa bergantung pada alias Mail.
 */
object MailWatch {
    private const val PREFS = "flowgen_mail_watch"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Email yang ditunggu; null bila tidak ada (atau sudah kedaluwarsa). */
    fun target(context: Context): String? {
        val email = prefs(context).getString("email", "").orEmpty().trim()
        if (email.isBlank()) return null
        val until = prefs(context).getLong("until", 0L)
        if (until in 1L until System.currentTimeMillis()) return null
        return email
    }

    fun start(context: Context, email: String, minutes: Int = 30) {
        if (email.isBlank()) return
        prefs(context).edit()
            .putString("email", email.trim())
            .putLong("until", System.currentTimeMillis() + minutes * 60_000L)
            .apply()
    }

    fun stop(context: Context) {
        prefs(context).edit().remove("email").remove("until").apply()
    }
}

/**
 * Penyimpanan data Mail di perangkat ini. App Password & API key dienkripsi
 * AES-256-GCM dengan kunci Android Keystore (tidak pernah keluar dari HP).
 */
object MailVault {
    private const val PREFS = "flowgen_mail"
    private const val KEY_CONFIG = "config_enc"
    private const val KEY_ALIASES = "aliases"
    private const val KEYSTORE_ALIAS = "flowgen_mail_vault"
    private const val MAX_ALIASES = 60

    fun load(context: Context): MailConfig {
        val enc = prefs(context).getString(KEY_CONFIG, null) ?: return MailConfig()
        val json = runCatching { JSONObject(decrypt(enc)) }.getOrNull() ?: return MailConfig()
        val arr = json.optJSONArray("accounts") ?: JSONArray()
        val accounts = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val email = o.optString("email").trim()
            if (email.isBlank()) null else MailAccount(email, o.optString("app_password"))
        }
        return MailConfig(
            realInbox = json.optString("real_inbox"),
            simpleLoginKey = json.optString("simplelogin_api_key"),
            accounts = accounts
        )
    }

    fun save(context: Context, config: MailConfig) {
        val json = JSONObject()
            .put("real_inbox", config.realInbox)
            .put("simplelogin_api_key", config.simpleLoginKey)
            .put("accounts", JSONArray().apply {
                config.accounts.forEach { put(JSONObject().put("email", it.email).put("app_password", it.appPassword)) }
            })
        prefs(context).edit().putString(KEY_CONFIG, encrypt(json.toString())).apply()
    }

    fun aliases(context: Context): List<MailAlias> {
        val arr = runCatching { JSONArray(prefs(context).getString(KEY_ALIASES, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            MailAlias(
                email = o.optString("email"),
                token = o.optString("token"),
                mode = o.optString("mode", "tag"),
                inbox = o.optString("inbox"),
                createdAt = o.optLong("created_at")
            ).takeIf { it.email.isNotBlank() }
        }
    }

    fun saveAliases(context: Context, list: List<MailAlias>) {
        val arr = JSONArray()
        list.distinctBy { it.email.lowercase() }.take(MAX_ALIASES).forEach {
            arr.put(
                JSONObject().put("email", it.email).put("token", it.token).put("mode", it.mode)
                    .put("inbox", it.inbox).put("created_at", it.createdAt)
            )
        }
        prefs(context).edit().putString(KEY_ALIASES, arr.toString()).apply()
    }

    fun addAlias(context: Context, alias: MailAlias): List<MailAlias> {
        val list = listOf(alias) + aliases(context).filterNot { it.email.equals(alias.email, true) }
        saveAliases(context, list)
        return aliases(context)
    }

    fun removeAlias(context: Context, email: String): List<MailAlias> {
        saveAliases(context, aliases(context).filterNot { it.email.equals(email, true) })
        return aliases(context)
    }

    // ---- Enkripsi -----------------------------------------------------------
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + body.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(body, 0, out, 1 + iv.size, body.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = data[0].toInt()
        val iv = data.copyOfRange(1, 1 + ivLen)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data, 1 + ivLen, data.size - 1 - ivLen), Charsets.UTF_8)
    }
}
