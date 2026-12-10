package com.flowgen.ai.reply.browser

import android.content.Context
import android.util.AtomicFile
import com.flowgen.ai.reply.TikTokReplyPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Device-local deduplication survives navigation/restart/clearing WebView login.
 * Only SHA-256 fingerprints, timestamps and outcomes; no usernames/comment text.
 * Not a server-enforced cross-device limit. Failed/cancelled attempts stay counted.
 */
class TikTokBrowserLedger(context: Context, owner: String) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "tiktok-browser-ledger-${TikTokReplyPolicy.ownerKey(owner)}.json"))
    @Synchronized fun load(now: Long = System.currentTimeMillis()): List<BrowserAttempt> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists() && !File(file.baseFile.path + ".new").exists()) return emptyList()
        check(file.baseFile.length() < 2_000_000) { "Penanda kirim lokal tidak dapat dibaca. Pengiriman dihentikan." }
        val list = JSONArray(String(file.readFully(), Charsets.UTF_8))
        check(list.length() <= 10_000) { "Penanda kirim lokal tidak valid." }
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val key = o.getString("key"); val reply = o.getString("reply"); val at = o.getLong("at"); val state = o.getString("state")
            check(Regex("[a-f0-9]{64}").matches(key) && Regex("[a-f0-9]{64}").matches(reply) && at > 0 && state in setOf("uncertain", "observed")) { "Penanda kirim lokal rusak. Pengiriman dihentikan." }
            BrowserAttempt(key, reply, at, state)
        }.filter { now - it.at < TikTokBrowserPolicy.RETENTION_MS }
    }
    @Synchronized fun reserve(key: String, reply: String, daily: Int): BrowserAttempt {
        require(Regex("[a-f0-9]{64}").matches(key) && TikTokReplyPolicy.canCopy(reply, true)) { "Target atau balasan tidak valid." }
        val now = System.currentTimeMillis(); val rows = load(now)
        TikTokBrowserPolicy.budgetError(rows, key, reply, daily, now)?.let { error(it) }
        val record = BrowserAttempt(key, TikTokBrowserPolicy.replyKey(reply), now)
        write(rows + record) // Must succeed BEFORE the one allowed DOM submit.
        return record
    }
    @Synchronized fun observed(key: String) { write(load().map { if (it.key == key) it.copy(state = "observed") else it }) }
    private fun write(rows: List<BrowserAttempt>) {
        val json = JSONArray().apply { rows.forEach { put(JSONObject().put("key", it.key).put("reply", it.replyHash).put("at", it.at).put("state", it.state)) } }
        val stream = file.startWrite()
        try { stream.write(json.toString().toByteArray(Charsets.UTF_8)); file.finishWrite(stream) }
        catch (e: Exception) { file.failWrite(stream); throw e }
    }
}
