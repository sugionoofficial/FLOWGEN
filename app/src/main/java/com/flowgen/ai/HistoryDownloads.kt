package com.flowgen.ai

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal const val HISTORY_DOWNLOAD_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
internal data class HistoryDownloadStatus(val busy: Boolean = false, val label: String = "Unduh", val error: String? = null)

/** Only refresh signed URLs belonging to this app's own bucket; never send a session to a CDN. */
internal fun historyStoragePath(url: String, base: String): String? {
    val source = Uri.parse(url)
    val trusted = Uri.parse(base)
    if (source.scheme != "https" || source.host != trusted.host || source.port != trusted.port) return null
    val prefix = "/storage/v1/object/sign/generation-results/"
    return source.path?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf {
        it.isNotBlank() && it.split('/').none { part -> part == ".." || part == "." }
    }
}

internal suspend fun refreshHistoryDownloadUrl(media: HistoryMedia): String = withContext(Dispatchers.IO) {
    val raw = media.url?.trim()?.takeIf { it.isNotEmpty() } ?: error("File sudah kedaluwarsa dan tidak bisa diunduh.")
    require(Uri.parse(raw).scheme == "https") { "Tautan unduhan tidak didukung. Muat ulang riwayat." }
    val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    val path = historyStoragePath(raw, base) ?: return@withContext raw
    val token = AuthRepository.currentAccessToken() ?: error("Sesi login berakhir. Silakan login kembali.")
    val encodedPath = path.split('/').joinToString("/") { Uri.encode(it) }
    val connection = (URL("$base/storage/v1/object/sign/generation-results/$encodedPath").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 20_000; readTimeout = 30_000
        instanceFollowRedirects = false
        doOutput = true
        setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Content-Type", "application/json")
    }
    try {
        connection.outputStream.use { it.write("{\"expiresIn\":3600}".toByteArray()) }
        check(connection.responseCode in 200..299) {
            "Tautan hasil tidak dapat diperbarui (HTTP ${connection.responseCode}). Muat ulang riwayat; file mungkin sudah dihapus setelah 24 jam."
        }
        val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        val signed = response.optString("signedURL").ifBlank { response.optString("signedUrl") }
        val resolved = when {
            signed.startsWith("https://") -> signed
            signed.startsWith("/storage/v1/") -> base + signed
            signed.startsWith("/object/sign/") -> "$base/storage/v1$signed"
            else -> error("Layanan tidak mengembalikan tautan unduhan yang valid.")
        }
        check(historyStoragePath(resolved, base) == path) { "Tautan hasil tidak valid." }
        resolved
    } finally { connection.disconnect() }
}

internal fun historyDownloadRequest(media: HistoryMedia, url: String, name: String): DownloadManager.Request {
    require(Uri.parse(url).scheme == "https") { "Tautan unduhan tidak didukung." }
    return DownloadManager.Request(Uri.parse(url))
        .setTitle(name).setDescription("FLOWGEN — hasil generate")
        .setMimeType(media.mimeType)
        .addRequestHeader("User-Agent", HISTORY_DOWNLOAD_UA)
        .addRequestHeader("Referer", "https://maxadz.com/")
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
}

internal fun historyDownloadFailure(reason: Int): String = when (reason) {
    401, 403 -> "Akses file ditolak atau tautan kedaluwarsa. Muat ulang riwayat lalu coba lagi."
    404, 410 -> "File sudah tidak tersedia di server. Muat ulang riwayat."
    DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Ruang penyimpanan tidak cukup."
    DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "Nama file sudah ada. Tekan coba lagi."
    DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Penyimpanan perangkat tidak tersedia."
    DownloadManager.ERROR_CANNOT_RESUME, DownloadManager.ERROR_HTTP_DATA_ERROR -> "Koneksi unduhan terputus. Tekan coba lagi."
    else -> "Unduhan gagal (kode $reason). Periksa koneksi dan muat ulang riwayat."
}

/** DownloadManager owns the transfer, so closing a preview never cancels the download. */
internal object HistoryDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val states = MutableStateFlow<Map<String, HistoryDownloadStatus>>(emptyMap())

    fun start(context: Context, media: HistoryMedia, publicDir: Boolean) {
        if (states.value[media.key]?.busy == true) return
        val app = context.applicationContext
        fun status(value: HistoryDownloadStatus) { states.update { it + (media.key to value) } }
        status(HistoryDownloadStatus(true, "Menyiapkan…"))
        scope.launch {
            try {
                val url = refreshHistoryDownloadUrl(media)
                val name = historyDownloadName(media.fileName)
                val dir = if (media.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                val manager = app.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: error("Layanan unduhan Android tidak tersedia.")
                val request = historyDownloadRequest(media, url, name)
                val canWritePublic = publicDir && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
                val where = if (canWritePublic) {
                    try {
                        request.setDestinationInExternalPublicDir(dir, "FLOWGEN/$name")
                        "$dir/FLOWGEN"
                    } catch (_: Exception) {
                        request.setDestinationInExternalFilesDir(app, dir, "FLOWGEN/$name")
                        "folder aplikasi FLOWGEN ($dir)"
                    }
                } else {
                    request.setDestinationInExternalFilesDir(app, dir, "FLOWGEN/$name")
                    "folder aplikasi FLOWGEN ($dir)"
                }
                val id = manager.enqueue(request)
                Toast.makeText(app, "Mengunduh ke $where…", Toast.LENGTH_SHORT).show()
                while (true) {
                    val snapshot = withContext(Dispatchers.IO) {
                        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                            check(cursor.moveToFirst()) { "Unduhan dibatalkan atau dihapus. Tekan coba lagi." }
                            fun long(column: String) = cursor.getLong(cursor.getColumnIndexOrThrow(column))
                            listOf(long(DownloadManager.COLUMN_STATUS), long(DownloadManager.COLUMN_REASON), long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        } ?: error("Status unduhan tidak dapat dibaca.")
                    }
                    when (snapshot[0].toInt()) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            status(HistoryDownloadStatus(label = "Unduh lagi"))
                            Toast.makeText(app, "Unduhan selesai: $where/$name", Toast.LENGTH_LONG).show()
                            break
                        }
                        DownloadManager.STATUS_FAILED -> error(historyDownloadFailure(snapshot[1].toInt()))
                        DownloadManager.STATUS_PAUSED -> status(HistoryDownloadStatus(true, "Menunggu koneksi…"))
                        else -> status(HistoryDownloadStatus(true, if (snapshot[3] > 0) "Unduh ${snapshot[2] * 100 / snapshot[3]}%" else "Mengunduh…"))
                    }
                    delay(1000)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = e.message ?: "Unduhan gagal. Tekan coba lagi."
                status(HistoryDownloadStatus(label = "Coba lagi", error = message))
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}

internal fun historyDownloadName(original: String): String {
    val safe = original.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').take(150).ifBlank { "flowgen_result" }
    val ext = safe.substringAfterLast('.', "")
    val suffix = java.util.UUID.randomUUID().toString().take(8)
    return if (ext.isNotEmpty()) "${safe.substringBeforeLast('.')}-$suffix.$ext" else "$safe-$suffix"
}

@Composable
internal fun rememberHistoryDownloadAction(): (HistoryMedia) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<HistoryMedia?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.let { downloadHistoryMedia(context, it, granted) }; pending = null
    }
    return { media ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pending = media; permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else downloadHistoryMedia(context, media)
    }
}

@Composable
internal fun HistoryDownloadButton(media: HistoryMedia, state: HistoryDownloadStatus = HistoryDownloadStatus(), onDownload: (HistoryMedia) -> Unit) {
    Column {
        Button(onClick = { onDownload(media) }, enabled = !media.url.isNullOrBlank() && !state.busy,
            modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF3038))) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(12.dp))
            Spacer(Modifier.size(3.dp))
            Text(state.label, fontSize = 10.sp, maxLines = 1)
        }
        state.error?.let { Text(it, color = Color(0xFFFF7779), fontSize = 10.sp) }
    }
}

/** The same actions stay available on a result tile and in its preview. */
@Composable
internal fun HistoryResultActions(media: HistoryMedia, state: HistoryDownloadStatus, onDownload: (HistoryMedia) -> Unit, onCheckMetadata: ((HistoryMedia) -> Unit)?) {
    Column {
        HistoryDownloadButton(media, state, onDownload)
        if (onCheckMetadata != null) HistoryCheckMetadataButton(media, onCheckMetadata)
    }
}
