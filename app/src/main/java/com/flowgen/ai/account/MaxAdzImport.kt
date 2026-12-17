package com.flowgen.ai.account

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

internal const val MAXADZ_IMPORT_MAX_ROWS = 200
internal const val MAXADZ_IMPORT_MAX_BYTES = 256 * 1024

/** The Android client sends only email and a reported snapshot, never a password/token. */
data class MaxAdzImportRow(val email: String, val reportedCredits: Long)
data class MaxAdzImportSource(val id: Long, val label: String, val email: String)
data class MaxAdzImportFile(val name: String, val rows: List<MaxAdzImportRow>)
data class MaxAdzImportStatus(
    val jobId: String,
    val state: String,
    val total: Int,
    val existing: Int,
    val pending: Int,
    val verifying: Int,
    val imported: Int,
    val noCredit: Int,
    val failed: Int,
    val unknown: Int,
    val verifiedCredits: Long,
    val lastCode: String,
    val alreadyStaged: Boolean = false
) {
    val running: Boolean get() = state == "staged" || state == "running"
}

private val importEmailPattern = Regex("^[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}$")
private val emailHeaders = setOf("email", "e_mail", "email_address", "e_mail_address", "email_akun", "akun_email", "account_email", "maxadz_email")
private val creditHeaders = setOf("reported_credits", "reported_credit", "credits", "credit", "kredit", "poin", "points", "saldo", "balance", "credit_reported", "jumlah_kredit", "reportedcredits")
private val secretHeaders = setOf("password", "pass", "sandi", "kata_sandi", "access_token", "refresh_token", "token")

private fun header(value: String) = value.trim().removePrefix("\uFEFF").lowercase(Locale.ROOT)
    .replace(Regex("[\\s-]+"), "_")

private fun normalizeEmail(value: String) = value.trim().lowercase(Locale.ROOT)
private fun validEmail(value: String) = value.length in 3..320 && importEmailPattern.matches(value)

private data class CsvRecord(val fields: List<String>, val line: Int)
private enum class CsvState { START, UNQUOTED, QUOTED, CLOSED }

private fun csvDelimiter(text: String): Char {
    val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
    var quoted = false
    var lineHasContent = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '"') {
            lineHasContent = true
            if (quoted && i + 1 < text.length && text[i + 1] == '"') i++ else quoted = !quoted
        } else if (!quoted) {
            if (c == '\n' || c == '\r') {
                if (lineHasContent) break
            } else {
                if (!c.isWhitespace()) lineHasContent = true
                if (c in counts) counts[c] = counts.getValue(c) + 1
            }
        }
        i++
    }
    return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ','
}

/** Small RFC-4180-style reader: BOM, quoted commas/semicolons, doubled quotes and CRLF. */
private fun csvRecords(text: String): List<CsvRecord> {
    val clean = text.removePrefix("\uFEFF")
    val delimiter = csvDelimiter(clean)
    val records = mutableListOf<CsvRecord>()
    val fields = mutableListOf<String>()
    val field = StringBuilder()
    var state = CsvState.START
    var line = 1
    var rowLine = 1
    var i = 0

    fun finishField() {
        fields.add(field.toString().trim())
        field.setLength(0)
        state = CsvState.START
    }
    fun finishRecord() {
        finishField()
        if (fields.any { it.isNotBlank() }) records.add(CsvRecord(fields.toList(), rowLine))
        fields.clear()
    }

    while (i < clean.length) {
        val c = clean[i]
        if (state == CsvState.QUOTED) {
            when (c) {
                '"' -> if (i + 1 < clean.length && clean[i + 1] == '"') {
                    field.append('"'); i++
                } else state = CsvState.CLOSED
                '\r', '\n' -> {
                    field.append('\n')
                    if (c == '\r' && i + 1 < clean.length && clean[i + 1] == '\n') i++
                    line++
                }
                else -> field.append(c)
            }
        } else when (c) {
            delimiter -> finishField()
            '\r', '\n' -> {
                finishRecord()
                if (c == '\r' && i + 1 < clean.length && clean[i + 1] == '\n') i++
                line++
                rowLine = line
            }
            '"' -> when (state) {
                CsvState.START -> { field.setLength(0); state = CsvState.QUOTED }
                CsvState.UNQUOTED -> throw IllegalArgumentException("CSV baris $line: tanda kutip tidak valid.")
                CsvState.CLOSED -> throw IllegalArgumentException("CSV baris $line: teks setelah tanda kutip tidak valid.")
                CsvState.QUOTED -> Unit
            }
            else -> when (state) {
                CsvState.CLOSED -> if (!c.isWhitespace()) throw IllegalArgumentException("CSV baris $line: teks setelah tanda kutip tidak valid.")
                CsvState.START -> {
                    field.append(c)
                    if (!c.isWhitespace()) state = CsvState.UNQUOTED
                }
                CsvState.UNQUOTED -> field.append(c)
                CsvState.QUOTED -> Unit
            }
        }
        i++
    }
    require(state != CsvState.QUOTED) { "CSV baris $rowLine: tanda kutip belum ditutup." }
    if (fields.isNotEmpty() || field.isNotBlank() || state == CsvState.CLOSED) finishRecord()
    return records
}

/** Header `email` is required when a header is present; `reported_credits` is optional. */
internal fun parseMaxAdzImportCsv(text: String): List<MaxAdzImportRow> {
    val records = csvRecords(text)
    require(records.isNotEmpty()) { "File CSV kosong. Tambahkan minimal satu email MaxAdz." }
    val first = records.first().fields
    val headers = first.map(::header)
    require(headers.none { it in secretHeaders }) { "Jangan unggah kolom password atau token. Impor memakai sandi tersimpan akun sumber." }
    val emailColumns = headers.indices.filter { headers[it] in emailHeaders }
    val creditColumns = headers.indices.filter { headers[it] in creditHeaders }
    require(emailColumns.size <= 1 && creditColumns.size <= 1) { "Header email atau kredit berulang. Gunakan satu kolom masing-masing." }
    val hasHeader = emailColumns.isNotEmpty()
    val emailIndex = if (hasHeader) emailColumns.single() else first.indexOfFirst { validEmail(normalizeEmail(it)) }
    require(emailIndex >= 0) { "Kolom email wajib. Gunakan header email atau baris email,reported_credits." }
    val creditIndex = if (hasHeader) creditColumns.singleOrNull() else if (first.size > emailIndex + 1) emailIndex + 1 else null
    val data = if (hasHeader) records.drop(1) else records
    require(data.isNotEmpty()) { "CSV hanya berisi header. Tambahkan minimal satu email MaxAdz." }
    require(data.size <= MAXADZ_IMPORT_MAX_ROWS) { "Maksimal $MAXADZ_IMPORT_MAX_ROWS akun per file." }
    val seen = mutableSetOf<String>()
    return data.map { record ->
        val email = normalizeEmail(record.fields.getOrNull(emailIndex).orEmpty())
        require(validEmail(email)) { "Email tidak valid pada baris ${record.line}." }
        require(seen.add(email)) { "Email duplikat pada baris ${record.line}: $email" }
        val credit = if (creditIndex == null) 0L else {
            val value = record.fields.getOrNull(creditIndex).orEmpty()
            require(value.matches(Regex("^[0-9]+$"))) { "Kredit pada baris ${record.line} harus berupa angka bulat 0–1.000.000.000." }
            val number = value.toLongOrNull() ?: throw IllegalArgumentException("Kredit pada baris ${record.line} harus antara 0 dan 1.000.000.000.")
            require(number in 0..1_000_000_000L) { "Kredit pada baris ${record.line} harus antara 0 dan 1.000.000.000." }
            number
        }
        MaxAdzImportRow(email, credit)
    }
}

internal fun matchingMaxAdzImportSources(rows: List<MaxAdzImportRow>, sources: List<MaxAdzImportSource>): List<MaxAdzImportSource> {
    val emails = rows.mapTo(mutableSetOf()) { normalizeEmail(it.email) }
    return sources.filter { normalizeEmail(it.email) in emails }
}

internal fun autoMaxAdzImportSource(rows: List<MaxAdzImportRow>, sources: List<MaxAdzImportSource>): Long? =
    matchingMaxAdzImportSources(rows, sources).singleOrNull()?.id

internal fun maxAdzImportRowsJson(rows: List<MaxAdzImportRow>): JSONArray = JSONArray().apply {
    rows.forEach { row -> put(JSONObject().put("email", row.email).put("reported_credits", row.reportedCredits)) }
}

internal fun parseMaxAdzImportSources(value: Any?): List<MaxAdzImportSource> {
    val array = value as? JSONArray ?: throw IllegalStateException("Respons akun sumber impor tidak valid.")
    return (0 until array.length()).map { index ->
        val o = array.optJSONObject(index) ?: throw IllegalStateException("Respons akun sumber impor tidak valid.")
        val id = o.optLong("id")
        val email = o.optString("email").takeUnless { it == "null" }.orEmpty()
        require(id > 0 && validEmail(normalizeEmail(email))) { "Respons akun sumber impor tidak valid." }
        MaxAdzImportSource(id, o.optString("label").takeUnless { it == "null" }.orEmpty(), email)
    }
}

internal fun parseMaxAdzImportStatus(value: Any?): MaxAdzImportStatus {
    val o = value as? JSONObject ?: throw IllegalStateException("Respons status impor tidak valid.")
    val id = o.optString("job_id").takeUnless { it.isBlank() || it == "null" }
    val state = o.optString("state").takeUnless { it.isBlank() || it == "null" }
    require(id != null && state != null && state in setOf("staged", "running", "completed", "halted")) { "Respons status impor tidak valid." }
    return MaxAdzImportStatus(
        id, state, o.optInt("total"), o.optInt("existing"), o.optInt("pending"), o.optInt("verifying"),
        o.optInt("imported"), o.optInt("no_credit"), o.optInt("failed"), o.optInt("unknown"),
        o.optLong("verified_credits"), o.optString("last_code").takeUnless { it == "null" }.orEmpty(),
        o.optBoolean("already_staged", false)
    )
}

internal fun maxAdzImportError(message: String?): String = when {
    message == null -> "Impor MaxAdz gagal. Coba lagi."
    message.contains("staff_required", true) -> "Hanya Admin dan Owner yang dapat mengimpor akun MaxAdz."
    message.contains("consent_required", true) -> "Centang izin penggunaan sandi tersimpan sebelum memulai impor."
    message.contains("invalid_source_account", true) -> "Akun sumber harus aktif, menyimpan sandi, dan emailnya harus ada di CSV."
    message.contains("source_password_not_consistent", true) -> "Akun yang sudah ada di CSV harus memakai sandi tersimpan yang sama. Tidak ada akun yang diubah."
    message.contains("another_import_in_progress", true) -> "Impor lain masih berjalan. Tunggu sampai selesai sebelum memulai yang baru."
    message.contains("invalid_import", true) -> "CSV tidak valid. Gunakan 1–200 email unik dan kredit bulat 0–1.000.000.000."
    message.contains("import_not_found", true) -> "Status impor tidak ditemukan. Unggah CSV yang sama untuk memeriksa ulang."
    message.contains("permission denied", true) -> "Akses impor tidak tersedia untuk akun ini. Hanya Admin dan Owner."
    else -> message.trim().takeIf { it.isNotBlank() }?.take(300) ?: "Impor MaxAdz gagal. Coba lagi."
}

internal fun maxAdzImportLastCode(code: String): String = when (code) {
    "rate_limited" -> "MaxAdz membatasi permintaan. Impor dihentikan; akun yang tersisa tidak diulang otomatis."
    "challenge_required" -> "MaxAdz meminta verifikasi tambahan. Impor dihentikan tanpa melewati verifikasi."
    "source_changed" -> "Akun sumber berubah atau tidak aktif. Impor dihentikan."
    "import_expired" -> "Batas waktu impor tercapai. Akun yang tersisa tidak diulang otomatis."
    "worker_lease_expired" -> "Pekerja impor tidak mengonfirmasi hasil tepat waktu. Impor dihentikan; hasil yang belum pasti tidak diulang."
    "auth_rejected", "upstream_error", "invalid_response", "network_error" -> "Beberapa akun gagal diverifikasi. Akun yang tersisa tidak diulang otomatis."
    else -> ""
}

internal fun readMaxAdzImportFile(context: Context, uri: Uri): MaxAdzImportFile {
    var name = uri.lastPathSegment?.substringAfterLast('/')?.take(120) ?: "akun.csv"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0) cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it.take(120) }
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                require(cursor.getLong(sizeIndex) <= MAXADZ_IMPORT_MAX_BYTES) { "File CSV maksimal 256 KB." }
            }
        }
    }
    val bytes = ByteArrayOutputStream()
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(bytes.size() + read <= MAXADZ_IMPORT_MAX_BYTES) { "File CSV maksimal 256 KB." }
            bytes.write(buffer, 0, read)
        }
    } ?: throw IllegalStateException("File CSV tidak bisa dibaca.")
    val text = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("File harus berupa CSV UTF-8.")
    }
    return MaxAdzImportFile(name, parseMaxAdzImportCsv(text))
}
