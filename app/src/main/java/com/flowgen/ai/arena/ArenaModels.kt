package com.flowgen.ai.arena

import org.json.JSONArray
import org.json.JSONObject

/**
 * Satu agent di katalog Arena Workspace. Semua fitur FLOWGEN gratis, jadi tidak
 * ada kolom plan: yang menentukan akses hanya saklar per pengguna, `staffOnly`,
 * dan kuota harian anti-penyalahgunaan.
 */
data class ArenaAgent(
    val code: String,
    val name: String,
    val description: String,
    val icon: String,
    val category: String,
    val scopes: List<String>,
    val dailyLimit: Int,
    val staffOnly: Boolean,
    val enabled: Boolean,
    val sortOrder: Int = 0
) {
    /** Label izin yang ramah dibaca, mis. "history · media thumb". */
    val scopeLabel: String
        get() = scopes.map { it.substringAfter(':').replace('_', ' ') }.joinToString(" · ")

    /** Keterangan kuota untuk kartu agent. */
    val quotaLabel: String
        get() = if (dailyLimit <= 0) "Tanpa batas harian" else "$dailyLimit pesan/hari"
}

/**
 * Gabungkan katalog `arena_agents` dengan saklar `arena_user_agents`.
 * Baris saklar yang belum ada memakai `default_enabled` dari server.
 */
internal fun parseArenaAgents(agentsJson: String, togglesJson: String = "[]"): List<ArenaAgent> {
    val toggles = HashMap<String, Boolean>()
    runCatching {
        val rows = JSONArray(togglesJson)
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val code = row.optString("agent_code").trim()
            if (code.isEmpty()) continue
            toggles[code] = row.optBoolean("enabled", false)
        }
    }

    val agents = ArrayList<ArenaAgent>()
    runCatching {
        val rows = JSONArray(agentsJson)
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val code = row.optString("code").trim()
            if (code.isEmpty()) continue
            val scopes = ArrayList<String>()
            row.optJSONArray("scopes")?.let { array ->
                for (scopeIndex in 0 until array.length()) {
                    val scope = array.optString(scopeIndex).trim()
                    if (scope.isNotEmpty()) scopes.add(scope)
                }
            }
            agents.add(
                ArenaAgent(
                    code = code,
                    name = row.optString("name").trim().ifBlank { code },
                    description = row.optString("description").trim(),
                    icon = row.optString("icon").trim().ifBlank { "spark" },
                    category = row.optString("category").trim().ifBlank { "creative" },
                    scopes = scopes,
                    dailyLimit = row.optInt("daily_message_limit", 0),
                    staffOnly = row.optBoolean("staff_only", false),
                    enabled = toggles[code] ?: row.optBoolean("default_enabled", true),
                    sortOrder = row.optInt("sort_order", 0)
                )
            )
        }
    }
    return agents.sortedWith(compareBy({ it.sortOrder }, { it.name }))
}

/** Ambil potongan jawaban dari satu baris SSE Arena (format OpenAI). */
internal fun extractArenaDelta(line: String): String {
    val trimmed = line.trim()
    if (!trimmed.startsWith("data:")) return ""
    val payload = trimmed.removePrefix("data:").trim()
    if (payload.isEmpty() || payload == "[DONE]") return ""
    return runCatching {
        val choices = JSONObject(payload).optJSONArray("choices")
        if (choices == null || choices.length() == 0) return ""
        val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: return ""
        delta.optString("content").orEmpty()
    }.getOrDefault("")
}

/** Pesan galat dari edge function, dengan cadangan yang ramah pengguna. */
internal fun parseArenaError(body: String?): String {
    val fallback = "Arena Workspace gagal memproses permintaan. Coba lagi."
    if (body.isNullOrBlank()) return fallback
    return runCatching {
        JSONObject(body).optString("error").trim().ifBlank { fallback }
    }.getOrDefault(fallback)
}

/**
 * Foto referensi yang dikirim bersama satu pesan (character sheet, moodboard).
 * Hanya hidup di memori perangkat dan pada permintaan yang sedang berjalan —
 * tidak pernah disimpan server.
 */
data class ArenaImage(val mime: String, val base64: String)

/**
 * Ringkasan History milik pengguna untuk dijadikan konteks agent.
 * Hanya tipe, model/provider, tanggal, dan potongan prompt — tanpa URL media,
 * tanpa email, dan tanpa data pengguna lain.
 */
internal fun historyContextFromRows(rowsJson: String, limit: Int = 5): String {
    val lines = ArrayList<String>()
    runCatching {
        val rows = JSONArray(rowsJson)
        val max = minOf(limit.coerceAtLeast(1), rows.length())
        for (index in 0 until max) {
            val row = rows.optJSONObject(index) ?: continue
            val type = row.optString("generation_type").trim().ifBlank { "media" }
            val metadata = row.optJSONObject("metadata") ?: JSONObject()
            val model = metadata.optString("model").trim().ifBlank {
                metadata.optString("provider").trim().ifBlank { "google_flow" }
            }
            val prompt = metadata.optString("prompt").trim()
                .ifBlank { metadata.optString("title").trim() }
                .ifBlank { metadata.optString("file_name").trim() }
                .replace('\n', ' ')
                .take(120)
            val day = row.optString("created_at").take(10)
            val line = buildString {
                append(index + 1).append(") ").append(type).append(" · ").append(model)
                if (day.isNotBlank() && day != "null") append(" · ").append(day)
                if (prompt.isNotBlank()) append(" · prompt: ").append(prompt)
            }
            lines.add(line)
        }
    }
    return lines.joinToString("\n").take(1_800)
}

/** Body JSON untuk edge function `arena-agent` (diuji unit test). */
internal fun buildChatPayload(
    agentCode: String,
    message: String,
    history: List<ArenaChatMessage>,
    context: String? = null,
    stream: Boolean = true,
    images: List<ArenaImage> = emptyList()
): String {
    val historyJson = JSONArray()
    history.takeLast(10).forEach { item ->
        historyJson.put(
            JSONObject()
                .put("role", if (item.fromUser) "user" else "assistant")
                .put("content", item.text.take(4_000))
        )
    }
    val payload = JSONObject()
        .put("agent", agentCode)
        .put("message", message.take(8_000))
        .put("stream", stream)
        .put("history", historyJson)
    if (!context.isNullOrBlank()) payload.put("context", context.take(6_000))
    if (images.isNotEmpty()) {
        val array = JSONArray()
        images.take(3).forEach { image ->
            array.put(JSONObject().put("mime", image.mime).put("data", image.base64))
        }
        payload.put("images", array)
    }
    return payload.toString()
}
