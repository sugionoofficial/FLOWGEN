package com.flowgen.ai.reply

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Opt-in local history only: AES-GCM, per-user file + AAD, excluded from backup.
 * No comments, context or drafted replies are saved in Supabase by this tool.
 */
object TikTokDraftStore {
    private const val ALIAS = "flowgen_tiktok_drafts_v1"

    @Synchronized
    fun load(context: Context, userId: String): List<SavedReplyDraft> {
        val file = file(context, userId)
        if (!file.baseFile.exists()) return emptyList()
        check(file.baseFile.length() <= 1_048_576) { "Riwayat draf terlalu besar. Hapus riwayat lokal untuk memulai ulang." }
        val bytes = file.readFully()
        check(bytes.size > 29 && bytes[0].toInt() == 1) { "Format riwayat draf tidak valid." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
        cipher.updateAAD(userId.toByteArray(Charsets.UTF_8))
        val rows = JSONArray(String(cipher.doFinal(bytes, 13, bytes.size - 13), Charsets.UTF_8))
        return (0 until minOf(rows.length(), TikTokReplyPolicy.HISTORY_LIMIT)).map { i ->
            val row = rows.getJSONObject(i)
            SavedReplyDraft(row.getString("id"), row.getLong("created_at"), replyInputFromJson(row.getJSONObject("input")),
                row.optString("video_url"), row.getString("reply"), row.optString("model_name"))
        }
    }

    @Synchronized
    fun save(context: Context, userId: String, draft: SavedReplyDraft): List<SavedReplyDraft> {
        require(TikTokReplyPolicy.canCopy(draft.reply, reviewed = true)) { "Draf balasan tidak valid." }
        val list = (listOf(draft) + load(context, userId).filterNot { it.id == draft.id }).take(TikTokReplyPolicy.HISTORY_LIMIT)
        write(context, userId, list)
        return list
    }

    @Synchronized
    fun delete(context: Context, userId: String, id: String): List<SavedReplyDraft> {
        val list = load(context, userId).filterNot { it.id == id }
        if (list.isEmpty()) clear(context, userId) else write(context, userId, list)
        return list
    }

    @Synchronized
    fun clear(context: Context, userId: String) { file(context, userId).delete() }

    private fun file(context: Context, userId: String) =
        AtomicFile(File(context.noBackupFilesDir, "tiktok-drafts-${TikTokReplyPolicy.ownerKey(userId)}.bin"))

    private fun write(context: Context, userId: String, drafts: List<SavedReplyDraft>) {
        val rows = JSONArray().apply { drafts.forEach { d -> put(JSONObject()
            .put("id", d.id).put("created_at", d.createdAt).put("input", d.input.toJson())
            .put("video_url", d.videoUrl).put("reply", d.reply).put("model_name", d.modelName)) } }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(userId.toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == 12)
        val bytes = byteArrayOf(1) + cipher.iv + cipher.doFinal(rows.toString().toByteArray(Charsets.UTF_8))
        val target = file(context, userId)
        val stream = target.startWrite()
        try { stream.write(bytes); target.finishWrite(stream) }
        catch (error: Exception) { target.failWrite(stream); throw error }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
}
