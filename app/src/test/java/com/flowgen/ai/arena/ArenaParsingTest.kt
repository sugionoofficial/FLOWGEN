package com.flowgen.ai.arena

import com.flowgen.ai.config.parseFeatureFlags
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Katalog Arena Workspace: penggabungan katalog + saklar pengguna, pembacaan
 * stream SSE Arena, dan galat yang ramah pengguna. Tidak ada jaringan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ArenaParsingTest {

    private fun agent(
        code: String,
        name: String = code,
        sortOrder: Int = 0,
        defaultEnabled: Boolean = true,
        staffOnly: Boolean = false,
        scopes: String = "[]",
        limit: Int = 30
    ) = JSONObject()
        .put("code", code)
        .put("name", name)
        .put("description", "deskripsi $code")
        .put("icon", "movie")
        .put("category", "creative")
        .put("scopes", org.json.JSONArray(scopes))
        .put("daily_message_limit", limit)
        .put("staff_only", staffOnly)
        .put("default_enabled", defaultEnabled)
        .put("sort_order", sortOrder)

    @Test
    fun catalogMergesUserTogglesAndFollowsServerOrder() {
        val agents = org.json.JSONArray()
            .put(agent("metadata", "Metadata Agent", sortOrder = 40, scopes = "[\"read:history\"]"))
            .put(agent("prompt", "Prompt Engineer", sortOrder = 10, defaultEnabled = false))
            .put(agent("admin", "Admin Copilot", sortOrder = 80, defaultEnabled = false, staffOnly = true))
        val toggles = org.json.JSONArray()
            .put(JSONObject().put("agent_code", "prompt").put("enabled", true))

        val parsed = parseArenaAgents(agents.toString(), toggles.toString())

        assertEquals(listOf("prompt", "metadata", "admin"), parsed.map { it.code })
        assertTrue("saklar pengguna menang atas default server", parsed.first { it.code == "prompt" }.enabled)
        assertFalse("agent tanpa baris saklar memakai default server", parsed.first { it.code == "admin" }.enabled)
        assertTrue(parsed.first { it.code == "admin" }.staffOnly)
        assertEquals("history", parsed.first { it.code == "metadata" }.scopeLabel)
    }

    @Test
    fun brokenOrEmptyPayloadNeverInventsAgents() {
        assertTrue(parseArenaAgents("bukan json").isEmpty())
        assertTrue(parseArenaAgents("[]").isEmpty())
        assertTrue(parseArenaAgents("[{\"name\":\"tanpa kode\"}]").isEmpty())
        // Toggle rusak diabaikan, katalog tetap terbaca dengan default server.
        val parsed = parseArenaAgents(org.json.JSONArray().put(agent("ideas")).toString(), "bukan json")
        assertEquals(1, parsed.size)
        assertTrue(parsed.single().enabled)
    }

    @Test
    fun quotaAndScopeLabelsAreHumanReadable() {
        val limited = parseArenaAgents(
            org.json.JSONArray().put(
                agent("clip", scopes = "[\"read:transcript\",\"read:history\"]", limit = 25)
            ).toString()
        ).single()
        assertEquals("25 pesan/hari", limited.quotaLabel)
        assertEquals("transcript · history", limited.scopeLabel)

        val unlimited = parseArenaAgents(
            org.json.JSONArray().put(agent("admin", staffOnly = true, limit = 0, scopes = "[]")).toString()
        ).single()
        assertEquals("Tanpa batas harian", unlimited.quotaLabel)
        assertEquals("", unlimited.scopeLabel)
    }

    @Test
    fun sseDeltasAreExtractedAndUnsafePayloadsIgnored() {
        assertEquals("Halo", extractArenaDelta("data: {\"choices\":[{\"delta\":{\"content\":\"Halo\"}}]}"))
        assertEquals("", extractArenaDelta("data: [DONE]"))
        assertEquals("", extractArenaDelta("event: ping"))
        assertEquals("", extractArenaDelta("data: bukan json"))
        assertEquals("", extractArenaDelta("data: {\"choices\":[]}"))
        assertEquals("", extractArenaDelta(""))
        // Potongan usage (tanpa delta) tidak boleh menjadi teks jawaban.
        assertEquals("", extractArenaDelta("data: {\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3}}"))
    }

    @Test
    fun errorBodiesBecomeFriendlyMessages() {
        assertEquals("Kuota harian habis.", parseArenaError("{\"error\":\"Kuota harian habis.\"}"))
        assertEquals(
            "Arena Workspace gagal memproses permintaan. Coba lagi.",
            parseArenaError("<html>502</html>")
        )
        assertEquals(
            "Arena Workspace gagal memproses permintaan. Coba lagi.",
            parseArenaError(null)
        )
    }

    @Test
    fun historyContextKeepsOnlyCompactUserOwnedMetadata() {
        val rows = org.json.JSONArray()
            .put(
                JSONObject()
                    .put("generation_type", "video")
                    .put("created_at", "2026-12-20T10:00:00Z")
                    .put(
                        "metadata",
                        JSONObject()
                            .put("prompt", "Kucing oranye berjalan di atap\nkota saat senja")
                            .put("model", "veo-3")
                            .put("signed_url", "https://storage.test/secret")
                            .put("email", "user@test.invalid")
                    )
            )
            .put(
                JSONObject()
                    .put("generation_type", "image")
                    .put("metadata", JSONObject().put("title", "Poster uji"))
            )
        val context = historyContextFromRows(rows.toString(), 5)

        assertTrue(context.startsWith("1) video · veo-3 · 2026-12-20 · prompt: Kucing oranye"))
        assertTrue(context.contains("Poster uji"))
        // Baris baru di prompt diratakan supaya konteks tetap satu baris per item.
        assertTrue(context.lines().size <= 5)
        // Tidak ada URL bertanda tangan maupun email yang ikut terkirim.
        assertFalse(context.contains("storage.test"))
        assertFalse(context.contains("user@test.invalid"))
        assertEquals("", historyContextFromRows("bukan json"))
        assertEquals("", historyContextFromRows("[]"))
    }

    @Test
    fun chatPayloadCarriesBoundedHistoryAndOptionalContext() {
        val history = listOf(
            ArenaChatMessage(fromUser = true, text = "halo"),
            ArenaChatMessage(fromUser = false, text = "hai"),
            ArenaChatMessage(fromUser = true, text = "x".repeat(9000))
        )
        val withoutContext = JSONObject(buildChatPayload("metadata", "judul?", history))
        assertEquals("metadata", withoutContext.getString("agent"))
        assertEquals("judul?", withoutContext.getString("message"))
        assertTrue(withoutContext.getBoolean("stream"))
        assertFalse(withoutContext.has("context"))
        val rows = withoutContext.getJSONArray("history")
        assertEquals(3, rows.length())
        assertEquals("assistant", rows.getJSONObject(1).getString("role"))
        assertEquals(4_000, rows.getJSONObject(2).getString("content").length)

        val withContext = JSONObject(
            buildChatPayload("clip", "pilih segmen", emptyList(), context = "y".repeat(9000), stream = false)
        )
        assertEquals(6_000, withContext.getString("context").length)
        assertFalse(withContext.getBoolean("stream"))
        assertTrue(buildChatPayload("prompt", "ide", emptyList(), context = "  ").contains("\"history\":[]"))
    }

    @Test
    fun adminStatusParsesProviderAgentsAndUsageWithoutAnyKey() {
        val raw = JSONObject()
            .put("ok", true)
            .put(
                "provider",
                JSONObject()
                    .put("name", "Arena API")
                    .put("is_active", true)
                    .put("base_url", "https://api.arena.ai/v1")
                    .put("token_set", true)
                    .put("token_hint", "••••1234")
            )
            .put(
                "agents",
                org.json.JSONArray()
                    .put(
                        JSONObject()
                            .put("code", "prompt")
                            .put("name", "Prompt Engineer")
                            .put("is_active", true)
                            .put("staff_only", false)
                            .put("daily_message_limit", 30)
                            .put("max_output_tokens", 1200)
                            .put("model_preference", "arena-auto")
                    )
                    .put(JSONObject().put("code", "admin").put("staff_only", true).put("is_active", false))
            )
            .put(
                "usage",
                JSONObject()
                    .put("today_messages", 4)
                    .put("today_prompt_tokens", 120)
                    .put("today_completion_tokens", 80)
            )
        val state = parseArenaAdminState(raw.toString())

        assertEquals("Arena API", state.providerName)
        assertTrue(state.providerActive)
        assertTrue(state.tokenSet)
        assertEquals("••••1234", state.tokenHint)
        assertEquals(2, state.agents.size)
        assertEquals("Prompt Engineer", state.agents.first().name)
        assertEquals(30, state.agents.first().dailyLimit)
        assertTrue(state.agents.last().staffOnly)
        assertFalse(state.agents.last().isActive)
        assertEquals(200, state.totalTokens)
        assertEquals(4, state.usage.todayMessages)
    }

    @Test
    fun adminStatusDefaultsAreSafeAndErrorsSurface() {
        val minimal = parseArenaAdminState(JSONObject().put("provider", JSONObject()).toString())
        assertFalse(minimal.providerActive)
        assertFalse(minimal.tokenSet)
        assertEquals("", minimal.tokenHint)
        assertEquals("Arena API", minimal.providerName)
        assertEquals("https://api.arena.ai/v1", minimal.baseUrl)
        assertTrue(minimal.agents.isEmpty())
        assertEquals(0, minimal.totalTokens)

        val failure = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            parseArenaAdminState(JSONObject().put("error", "Khusus Owner/Admin.").toString())
        }
        assertEquals("Khusus Owner/Admin.", failure.message)
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            parseArenaAdminState("{}")
        }
    }

    @Test
    fun arenaFeatureFlagIsOffByDefaultAndEnabledByStaff() {
        // Default OFF: APK baru tidak menampilkan tab sebelum backend siap.
        assertFalse(parseFeatureFlags(JSONObject()).arena)
        assertTrue(parseFeatureFlags(JSONObject().put("arena", true)).arena)
        assertFalse(parseFeatureFlags(JSONObject().put("arena", false)).arena)
    }

    @Test
    fun motionAgentBedsVideoFramesIntoPrompt() {
        val spec = arenaSpec("motion")
        assertEquals("motion", spec.code)
        assertTrue(spec.videoFrames == 6)
        assertTrue(spec.imageLabel == null)
        assertTrue(spec.fields.any { it.key == "fokus" && it.required })
        assertFalse(arenaFormReady(spec, mapOf("detail" to "Ringkas")))
        assertTrue(arenaFormReady(spec, mapOf("fokus" to "gerakan tangan penari")))

        val message = composeAgentMessage(
            spec,
            mapOf("fokus" to "gerakan tangan penari", "durasi" to "6s")
        )
        assertTrue(message.contains("contact sheet", ignoreCase = true))
        assertTrue(message.contains("Yang disorot: gerakan tangan penari"))
        assertTrue(message.contains("Durasi target: 6s"))

        // Agent tanpa video tidak boleh mengaku punya lampiran contact sheet.
        val promptSpec = arenaSpec("prompt")
        assertTrue(promptSpec.videoFrames == 0)
        assertFalse(
            composeAgentMessage(promptSpec, mapOf("ide" to "iklan parfum"))
                .contains("contact sheet", ignoreCase = true)
        )
    }
}
