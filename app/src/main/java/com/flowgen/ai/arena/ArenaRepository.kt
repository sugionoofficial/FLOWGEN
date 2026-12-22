package com.flowgen.ai.arena

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/** Satu balon percakapan di layar Arena Workspace. */
data class ArenaChatMessage(val fromUser: Boolean, val text: String)

/**
 * Akses Arena Workspace: katalog agent, saklar per pengguna, pemakaian harian,
 * dan percakapan streaming lewat edge function `arena-agent`.
 *
 * Aplikasi tidak pernah memegang API key Arena. Semua permintaan model dikirim
 * ke edge function dengan token sesi pengguna; key provider hanya ada di
 * `provider_secrets` (service role).
 */
object ArenaRepository {

    private fun baseUrl(): String? {
        val url = BuildConfig.SUPABASE_URL.trimEnd('/')
        return if (url.startsWith("https://") && BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) url else null
    }

    private fun requireBase(): String =
        baseUrl() ?: error("Supabase belum dikonfigurasi pada build ini.")

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun open(method: String, url: URL, token: String): HttpURLConnection =
        (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
        }

    private fun readBody(connection: HttpURLConnection, ok: Boolean): String {
        val stream = if (ok) connection.inputStream else connection.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = open("GET", URL("${requireBase()}/rest/v1/$path"), token)
        try {
            val code = connection.responseCode
            val body = readBody(connection, code in 200..299)
            if (code !in 200..299) error(parseArenaError(body))
            body
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun post(path: String, payload: String, prefer: String): Unit = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = open("POST", URL("${requireBase()}/rest/v1/$path"), token)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Prefer", prefer)
        try {
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) error(parseArenaError(readBody(connection, false)))
        } finally {
            connection.disconnect()
        }
    }

    /** Katalog agent + saklar milik pengguna ini. */
    suspend fun loadAgents(): List<ArenaAgent> {
        val userId = AuthRepository.currentUserId()
            ?: error("Sesi login tidak memiliki user ID.")
        val agents = get(
            "arena_agents?select=code,name,description,icon,category,scopes," +
                "daily_message_limit,staff_only,default_enabled,sort_order" +
                "&is_active=eq.true&order=sort_order.asc"
        )
        val toggles = get("arena_user_agents?select=agent_code,enabled&user_id=eq.${encode(userId)}")
        return parseArenaAgents(agents, toggles)
    }

    /** Nyalakan / matikan satu agent untuk pengguna ini. */
    suspend fun setEnabled(code: String, enabled: Boolean) {
        val userId = AuthRepository.currentUserId()
            ?: error("Sesi login tidak memiliki user ID.")
        val row = JSONObject()
            .put("user_id", userId)
            .put("agent_code", code)
            .put("enabled", enabled)
        post(
            "arena_user_agents?on_conflict=user_id,agent_code",
            JSONArray().put(row).toString(),
            "resolution=merge-duplicates,return=minimal"
        )
    }

    /** Jumlah pesan agent ini yang sudah dipakai hari ini. */
    suspend fun usageToday(code: String): Int {
        val userId = AuthRepository.currentUserId() ?: return 0
        val rows = get(
            "arena_usage?select=id&user_id=eq.${encode(userId)}" +
                "&agent_code=eq.${encode(code)}&day=eq.${LocalDate.now()}"
        )
        return runCatching { JSONArray(rows).length() }.getOrDefault(0)
    }

    /**
     * Ringkasan 5 aktivitas History terakhir milik pengguna, dipakai sebagai
     * konteks agent Metadata/Asset. Hanya metadata ringkas, bukan media.
     */
    suspend fun recentHistoryContext(limit: Int = 5): String {
        val userId = AuthRepository.currentUserId() ?: return ""
        val rows = get(
            "generation_history?select=generation_type,metadata,created_at" +
                "&user_id=eq.${encode(userId)}&order=created_at.desc&limit=${limit.coerceIn(1, 10)}"
        )
        return historyContextFromRows(rows, limit)
    }

    /**
     * Kirim satu pesan ke agent dan terima jawaban bertahap (SSE).
     * [onDelta] dipanggil di main thread supaya state Compose aman diperbarui.
     */
    suspend fun chat(
        agent: ArenaAgent,
        message: String,
        history: List<ArenaChatMessage>,
        context: String? = null,
        images: List<ArenaImage> = emptyList(),
        onDelta: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("${requireBase()}/functions/v1/arena-agent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }

        val payload = buildChatPayload(agent.code, message, history, context, images = images)

        try {
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                error(parseArenaError(readBody(connection, false)))
            }
            val answer = StringBuilder()
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val delta = extractArenaDelta(line)
                    if (delta.isEmpty()) continue
                    answer.append(delta)
                    withContext(Dispatchers.Main) { onDelta(delta) }
                }
            }
            answer.toString().trim().ifBlank { error("Arena tidak mengembalikan jawaban. Coba lagi.") }
        } finally {
            connection.disconnect()
        }
    }
}
