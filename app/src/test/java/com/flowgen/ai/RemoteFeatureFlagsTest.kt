package com.flowgen.ai

import android.app.Application
import com.flowgen.ai.config.FeatureKeys
import com.flowgen.ai.config.applyFeatureEdits
import com.flowgen.ai.config.parseFeatureFlags
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Konfigurasi fitur halaman Generate (admin → app_settings › feature_flags):
 * baca info/maintenance per fitur dan edit admin yang tidak menghapus key lama.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class RemoteFeatureFlagsTest {
    @Test fun defaultsKeepEveryFeatureActiveWithoutMaintenance() {
        val cfg = parseFeatureFlags(JSONObject())
        assertTrue(cfg.googleFlow)
        assertTrue(cfg.freebeat)
        assertTrue(cfg.maxadz)
        for (key in FeatureKeys.ALL) {
            assertFalse(cfg.maintenanceFor(key))
            assertEquals("", cfg.infoFor(key))
            assertEquals("", cfg.maintenanceMessageFor(key))
        }
    }

    @Test fun readsActiveInfoAndMaintenancePerFeature() {
        val flags = JSONObject()
            .put("google_flow", false)
            .put("info_freebeat", "Generate lagu AI terbaru")
            .put("maint_maxadz", true)
            .put("maint_msg_maxadz", "Perawatan server hingga 15.00 WIB")
            .put("maint_google_flow", false)
        val cfg = parseFeatureFlags(flags)
        assertFalse(cfg.googleFlow)
        assertTrue(cfg.freebeat)
        assertTrue(cfg.maxadz)
        assertEquals("Generate lagu AI terbaru", cfg.infoFor(FeatureKeys.FREEBEAT))
        assertTrue(cfg.maintenanceFor(FeatureKeys.MAXADZ))
        assertEquals("Perawatan server hingga 15.00 WIB", cfg.maintenanceMessageFor(FeatureKeys.MAXADZ))
        assertFalse(cfg.maintenanceFor(FeatureKeys.GOOGLE_FLOW))
    }

    @Test fun adminEditsPreserveUnknownAndUnrelatedKeys() {
        val raw = JSONObject()
            .put("announcement", "Pengumuman lama")
            .put("history", false)
            .put("image_generator", true)
        val merged = applyFeatureEdits(
            raw,
            mapOf(
                FeatureKeys.FREEBEAT to false,
                "info_freebeat" to "Info baru",
                "maint_freebeat" to true
            )
        )
        assertFalse(merged.getBoolean(FeatureKeys.FREEBEAT))
        assertEquals("Info baru", merged.getString("info_freebeat"))
        assertTrue(merged.getBoolean("maint_freebeat"))
        assertEquals("Pengumuman lama", merged.getString("announcement"))
        assertFalse(merged.getBoolean("history"))
        assertTrue(merged.getBoolean("image_generator"))
    }

    @Test fun nullEditRemovesKeyAndOriginalIsUntouched() {
        val raw = JSONObject().put("info_google_flow", "Lama")
        val merged = applyFeatureEdits(raw, mapOf("info_google_flow" to null))
        assertFalse(merged.has("info_google_flow"))
        assertEquals("Lama", raw.getString("info_google_flow"))
    }

    @Test fun featureKeysCoverEveryGenerateEntry() {
        assertEquals(listOf("google_flow", "freebeat", "maxadz"), FeatureKeys.ALL)
    }
}
