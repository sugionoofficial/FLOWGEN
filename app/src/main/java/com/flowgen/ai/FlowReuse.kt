package com.flowgen.ai

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Permintaan "USE" dari halaman History: parameter + prompt dipakai ulang di
 * halaman Generate. Foto referensi yang sudah expired / tidak bisa dibaca lagi
 * dikosongkan — yang dipakai hanya parameter dan prompt.
 */
data class FlowReuseRequest(
    /** "image" / "video" / "music". */
    val type: String,
    val prompt: String,
    val model: String = "",
    val ratio: String = "",
    val output: Int = 1,
    val duration: Int = 0,
    val resolution: String = "",
    /** "ingredients" / "frames" (video). */
    val videoMode: String = "",
    val references: List<Uri> = emptyList(),
    val referenceNames: List<String> = emptyList(),
    /** true bila riwayat sudah expired → referensi tidak dipakai. */
    val expired: Boolean = false,
    val requestedAt: Long = System.currentTimeMillis()
)

object FlowReuse {
    var pending by mutableStateOf<FlowReuseRequest?>(null)

    fun request(req: FlowReuseRequest) {
        pending = req
    }

    /** Ambil permintaan sekali pakai. */
    fun consume(): FlowReuseRequest? = pending.also { pending = null }

    /** true bila file referensi lokal masih bisa dibaca (izin & file masih ada). */
    fun isReadable(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { true } ?: false
    }.getOrDefault(false)
}
