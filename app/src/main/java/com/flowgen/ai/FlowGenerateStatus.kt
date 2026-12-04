package com.flowgen.ai

import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.io.File

/**
 * Status generate Google Flow tunggal, ditulis oleh proses browser slot
 * (:flow_account_N) dan dibaca layar Generate di proses utama. Dipakai untuk
 * menampilkan progres generate yang berjalan di balik layar serta notifikasi
 * hasil di bagian bawah layar Generate.
 */
object FlowGenerateStatusStore {
    private const val FILE_NAME = "flow_generate_status.json"
    const val ACTION_CANCEL = "com.flowgen.ai.CANCEL_FLOW_GENERATE"
    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_BULK_ID = "bulkId"

    data class Status(
        val taskId: String,
        val slot: Int,
        val title: String,
        val detail: String,
        /** running | success | failed | stopped | cancelled */
        val state: String,
        val headless: Boolean,
        val results: Int,
        val updatedAt: Long,
        val startedAt: Long
    ) {
        val running get() = state == "running"
        /** A running status that stopped updating (process killed) is stale. */
        fun isActive(now: Long = System.currentTimeMillis()) = running && now - updatedAt < 150_000L
    }

    fun write(
        context: Context, taskId: String, slot: Int, title: String, detail: String,
        state: String, headless: Boolean, results: Int
    ) {
        runCatching {
            val dir = context.filesDir
            val previous = read(context)
            val started = if (previous?.taskId == taskId) previous.startedAt else System.currentTimeMillis()
            val json = JSONObject()
                .put("taskId", taskId).put("slot", slot)
                .put("title", title).put("detail", detail.take(300))
                .put("state", state).put("headless", headless)
                .put("results", results)
                .put("updatedAt", System.currentTimeMillis())
                .put("startedAt", started)
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(File(dir, FILE_NAME))
        }
    }

    fun read(context: Context): Status? = runCatching {
        val o = JSONObject(File(context.filesDir, FILE_NAME).readText())
        Status(
            taskId = o.optString("taskId"), slot = o.optInt("slot", -1),
            title = o.optString("title"), detail = o.optString("detail"),
            state = o.optString("state"), headless = o.optBoolean("headless"),
            results = o.optInt("results"), updatedAt = o.optLong("updatedAt"),
            startedAt = o.optLong("startedAt")
        )
    }.getOrNull()

    /**
     * Status proses per akun untuk Bulk Flow. Tiap slot berjalan di prosesnya
     * sendiri (:flow_account_N), jadi tiap slot menulis file sendiri agar tidak
     * saling menimpa. Dibaca blok loading di layar Bulk Flow.
     */
    data class BulkSlotStatus(
        val bulkId: String,
        val slot: Int,
        val batchIndex: Int,
        val title: String,
        val detail: String,
        val running: Boolean,
        val results: Int,
        val updatedAt: Long,
        val startedAt: Long
    )

    private fun bulkFile(context: Context, slot: Int) = File(context.filesDir, "flow_bulk_status_$slot.json")

    fun writeBulk(
        context: Context, bulkId: String, slot: Int, batchIndex: Int,
        title: String, detail: String, running: Boolean, results: Int
    ) {
        if (bulkId.isBlank() || slot < 0) return
        runCatching {
            val previous = readBulk(context, slot)
            val started = if (previous?.bulkId == bulkId && previous.batchIndex == batchIndex) previous.startedAt
                else System.currentTimeMillis()
            val json = JSONObject()
                .put("bulkId", bulkId).put("slot", slot).put("batchIndex", batchIndex)
                .put("title", title).put("detail", detail.take(300))
                .put("running", running).put("results", results)
                .put("updatedAt", System.currentTimeMillis())
                .put("startedAt", started)
            val target = bulkFile(context, slot)
            val tmp = File(context.filesDir, target.name + ".tmp")
            tmp.writeText(json.toString())
            tmp.renameTo(target)
        }
    }

    fun readBulk(context: Context, slot: Int): BulkSlotStatus? = runCatching {
        val o = JSONObject(bulkFile(context, slot).readText())
        BulkSlotStatus(
            bulkId = o.optString("bulkId"), slot = o.optInt("slot", slot),
            batchIndex = o.optInt("batchIndex", -1),
            title = o.optString("title"), detail = o.optString("detail"),
            running = o.optBoolean("running"), results = o.optInt("results"),
            updatedAt = o.optLong("updatedAt"), startedAt = o.optLong("startedAt")
        )
    }.getOrNull()

    /** Batalkan semua batch Bulk Flow [bulkId] yang sedang berjalan. */
    fun requestBulkCancel(context: Context, bulkId: String) {
        context.sendBroadcast(
            Intent(ACTION_CANCEL).setPackage(context.packageName).putExtra(EXTRA_BULK_ID, bulkId)
        )
    }

    /** Batalkan generate yang berjalan (di proses browser slot). */
    fun requestCancel(context: Context, taskId: String) {
        context.sendBroadcast(
            Intent(ACTION_CANCEL).setPackage(context.packageName).putExtra(EXTRA_TASK_ID, taskId)
        )
    }
}

/** Mode inspeksi khusus Admin/Owner (disimpan di proses utama). */
object FlowInspectSettings {
    private const val PREFS = "flowgen_inspect"
    private const val KEY_FLOW_SCREEN = "flow_screen_visible"

    fun flowScreenVisible(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_FLOW_SCREEN, false)

    fun setFlowScreenVisible(context: Context, visible: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_FLOW_SCREEN, visible).apply()
    }
}

/** Info sesi aplikasi di proses utama (role + paket langganan pengguna yang login). */
object FlowGenSession {
    @Volatile var isStaff: Boolean = false
    @Volatile var planCode: String? = null
    @Volatile var planName: String? = null
    @Volatile var maxBulkAccounts: Int? = null
    @Volatile var subscriptionActive: Boolean = false
}
