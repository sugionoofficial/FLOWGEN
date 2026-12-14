package com.flowgen.ai.metadata

import android.content.Context
import com.flowgen.ai.HistoryMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Import the original result, never its preview/thumbnail, without re-encoding. */
internal object HistoryMetadataSource {
    const val MAX_BYTES = 250L * 1024 * 1024

    suspend fun download(context: Context, media: HistoryMedia): File {
        // Also clean up if cancellation wins the dispatch back to the UI thread.
        var downloaded: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val url = URL(media.url?.takeIf { it.isNotBlank() }
                    ?: error("File hasil sudah kedaluwarsa. Muat ulang History atau pilih file dari perangkat."))
                require(url.protocol == "https" || url.protocol == "http") { "URL hasil tidak didukung." }
                val dir = File(context.cacheDir, "metadata-history").apply { mkdirs() }
                val file = File.createTempFile("result-", ".media", dir)
                downloaded = file
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                    setRequestProperty("Referer", "https://maxadz.com/")
                }
                try {
                    check(connection.responseCode in 200..299) {
                        "Gagal memuat hasil (HTTP ${connection.responseCode}). URL mungkin kedaluwarsa; muat ulang History atau pilih file dari perangkat."
                    }
                    check(connection.contentLengthLong <= MAX_BYTES) { "Ukuran file melebihi batas 250 MB." }
                    val coroutine = currentCoroutineContext()
                    connection.inputStream.use { input ->
                        file.outputStream().use { output ->
                            copyBounded(input, output, MAX_BYTES) { coroutine.ensureActive() }
                        }
                    }
                    coroutine.ensureActive()
                    file
                } catch (e: Exception) {
                    file.delete()
                    throw e
                } finally {
                    connection.disconnect()
                }
            }

        } catch (e: Exception) {
            downloaded?.delete()
            throw e
        }
    }

    internal fun copyBounded(input: InputStream, output: OutputStream, limit: Long, checkActive: () -> Unit = {}) {
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            check(total <= limit) { "Ukuran file melebihi batas 250 MB." }
            output.write(buffer, 0, count)
        }
        check(total > 0) { "File kosong tidak dapat dipindai." }
    }
}
