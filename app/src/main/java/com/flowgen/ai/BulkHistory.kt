package com.flowgen.ai

import com.flowgen.ai.auth.AuthRepository
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Satu baris `generation_history` per tugas Bulk Flow (baris induk). Setiap batch
 * di browser akun tetap mencatat barisnya sendiri dengan `metadata.bulk_parent`
 * = id induk; halaman History hanya menampilkan baris induk dan menggabungkan
 * semua hasil batch di dalam satu blok.
 */
object BulkHistory {
    /** Buat baris induk (id = [bulkId]) — dipanggil saat bulk dimulai. */
    fun createParent(item: BulkFlowItem, bulkId: String, target: Int, batches: Int, slots: List<Int>) {
        val userId = AuthRepository.currentUserId().orEmpty()
        val token = AuthRepository.currentAccessToken().orEmpty()
        if (userId.isBlank() || token.isBlank()) return
        val now = java.time.Instant.now()
        val metadata = JSONObject()
            .put("kind", "bulk")
            .put("bulk_id", bulkId)
            .put("provider", "google_flow")
            .put("model", item.model)
            .put("ratio", item.ratio)
            .put("output_count", target)
            .put("bulk_batches", batches)
            .put("account_slots", JSONArray(slots))
            .put("reference_count", item.references.size)
            // Untuk tombol USE di History: parameter lengkap + URI referensi lokal.
            .put("reference_names", JSONArray(item.referenceNames))
            .put("references", JSONArray(item.references.map { it.toString() }))
            .put("video_mode", if (item.type == BulkFlowType.VIDEO) item.videoMode.code else "")
            .put("resolution", if (item.type == BulkFlowType.VIDEO) item.videoResolution() else "")
            .put("duration", if (item.type == BulkFlowType.VIDEO) item.videoDuration().toString() else "")
            .put("created_at", now.toString())
            .put("expires_at", now.plusSeconds(86400).toString())
        val body = JSONObject()
            .put("id", bulkId)
            .put("user_id", userId)
            .put("generation_type", if (item.type == BulkFlowType.VIDEO) "video" else "image")
            .put("prompt", item.prompt.trim())
            .put("status", "processing")
            .put("metadata", metadata)
        Thread({ runCatching { request("POST", "", body, token) } }, "FlowGen-Bulk-History").start()
    }

    /** Status akhir tugas bulk: success / failed / cancelled. */
    fun finishParent(bulkId: String, status: String, done: Int) {
        val token = AuthRepository.currentAccessToken().orEmpty()
        if (bulkId.isBlank() || token.isBlank()) return
        val body = JSONObject().put("status", status)
        Thread({
            runCatching {
                // Gabungkan metadata lama agar konfigurasi tugas tetap tersimpan.
                val current = runCatching {
                    JSONArray(request("GET", "?id=eq.$bulkId&select=metadata", null, token))
                        .optJSONObject(0)?.optJSONObject("metadata")
                }.getOrNull() ?: JSONObject()
                current.put("done_count", done).put("finished_at", java.time.Instant.now().toString())
                body.put("metadata", current)
                request("PATCH", "?id=eq.$bulkId", body, token)
            }
        }, "FlowGen-Bulk-History").start()
    }

    private fun request(method: String, query: String, body: JSONObject?, token: String): String {
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/generation_history" + query
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "return=minimal")
            }
        }
        body?.let { b -> connection.outputStream.use { it.write(b.toString().toByteArray(Charsets.UTF_8)) } }
        val code = connection.responseCode
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        check(code in 200..299) { "Supabase $code: " + text.take(200) }
        return text
    }
}
