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
    fun arenaFeatureFlagIsOffByDefaultAndEnabledByStaff() {
        // Default OFF: APK baru tidak menampilkan tab sebelum backend siap.
        assertFalse(parseFeatureFlags(JSONObject()).arena)
        assertTrue(parseFeatureFlags(JSONObject().put("arena", true)).arena)
        assertFalse(parseFeatureFlags(JSONObject().put("arena", false)).arena)
    }
}
