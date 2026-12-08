package com.flowgen.ai.mail

import androidx.core.text.HtmlCompat
import com.sun.mail.imap.IMAPFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.search.OrTerm
import javax.mail.search.RecipientStringTerm

/** Satu email dari inbox asli (Gmail IMAP). */
data class MailMessage(
    /** Nama folder IMAP tempat pesan berada. */
    val folder: String,
    /** Label folder yang mudah dibaca (Inbox / Spam / Sampah / All Mail). */
    val folderLabel: String,
    val uid: Long,
    val messageId: String,
    val from: String,
    val to: String,
    val subject: String,
    val date: Long,
    val text: String = "",
    val html: String = "",
    /** false = hanya header (daftar Inbox); isi dimuat saat dibuka. */
    val loaded: Boolean = false
) {
    val key: String get() = "$folder#$uid"
    val plain: String by lazy { MailText.plain(text, html) }
    val code: String? by lazy { if (loaded) MailText.extractCode(subject, plain) else MailText.extractCode(subject, "") }
    val links: List<String> by lazy { if (loaded) MailText.links(html, text) else emptyList() }
}

/** Utilitas teks: HTML → teks bersih, ekstraksi kode verifikasi & link. */
object MailText {
    fun plain(text: String, html: String): String {
        if (text.isNotBlank()) return tidy(text)
        if (html.isBlank()) return ""
        val cleaned = html.replace(Regex("(?is)<(style|script|head)[^>]*>.*?</\\1>"), " ")
        val rendered = runCatching { HtmlCompat.fromHtml(cleaned, HtmlCompat.FROM_HTML_MODE_COMPACT).toString() }
            .getOrElse { cleaned.replace(Regex("(?s)<[^>]+>"), " ") }
        return tidy(rendered.replace('\uFFFC', ' '))
    }

    private fun tidy(s: String): String = s.replace("\r", "")
        .replace(Regex("[ \\t\\u00A0]+"), " ")
        .replace(Regex("\\n\\s*\\n+"), "\n")
        .trim()

    /**
     * Kode verifikasi (port `_extract_code` Tempmail-MCP, sedikit diperketat):
     * 6 angka di subjek → angka di dekat kata "code/kode/OTP" → 6 angka →
     * 4 angka (bukan tahun) → 8 angka → alfanumerik 6–8 (huruf + angka).
     */
    fun extractCode(subject: String, plain: String): String? {
        val six = Regex("(?<!\\d)\\d{6}(?!\\d)")
        six.find(subject)?.let { return it.value }
        if (plain.isBlank()) return null
        Regex("(?i)(?:code|kode|otp|pin|passcode|verification|verifikasi|token)\\D{0,40}?(?<!\\d)(\\d{4,8})(?!\\d)")
            .find(plain)?.let { return it.groupValues[1] }
        six.find(plain)?.let { return it.value }
        Regex("(?<!\\d)\\d{4}(?!\\d)").findAll(plain)
            .firstOrNull { val n = it.value.toInt(); n !in 1900..2099 }?.let { return it.value }
        Regex("(?<!\\d)\\d{8}(?!\\d)").find(plain)?.let { return it.value }
        Regex("\\b[A-Z0-9]{6,8}\\b").findAll(plain)
            .firstOrNull { m -> m.value.any(Char::isDigit) && m.value.any(Char::isLetter) }?.let { return it.value }
        return null
    }

    /** Link verifikasi/konfirmasi (maks 3) dari HTML/teks pesan. */
    fun links(html: String, text: String): List<String> {
        val hrefs = Regex("(?i)href\\s*=\\s*[\"'](https?://[^\"']+)[\"']").findAll(html).map { it.groupValues[1] }
        val bare = Regex("https?://[^\\s\"'<>)\\]]+").findAll(text).map { it.value }
        val all = (hrefs + bare).map { HtmlCompat.fromHtml(it, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim() }
            .filter { it.length in 12..2000 }.distinct().toList()
        val hint = Regex("(?i)verif|confirm|activat|aktivasi|login|signin|sign-in|auth|magic|token|signup|register|callback|reset|code")
        return all.filter { hint.containsMatchIn(it) && !it.contains("unsubscribe", true) }.take(3)
    }
}

/**
 * Mesin Mail (port Tempmail-MCP ke APK): baca inbox asli Gmail via IMAP
 * (JavaMail Android) — cari pesan untuk alias Tag+ / SimpleLogin di
 * Inbox, Spam, Sampah & All Mail, buka isi, dan bersihkan mail alias.
 */
object MailEngine {
    private const val HOST = "imap.gmail.com"
    private const val PORT = 993
    private val mutex = Mutex()
    private var store: Store? = null
    private var storeUser = ""
    private val folderCache = HashMap<String, GmailFolders>()

    private data class GmailFolders(val inbox: String, val spam: String?, val trash: String?, val all: String?)

    private val session: Session by lazy {
        Session.getInstance(Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", HOST)
            put("mail.imaps.port", PORT.toString())
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
            put("mail.imaps.connectiontimeout", "15000")
            put("mail.imaps.timeout", "30000")
            put("mail.imaps.writetimeout", "30000")
            put("mail.imaps.partialfetch", "false")
        })
    }

    private fun connect(account: MailAccount): Store {
        val current = store
        if (current != null && current.isConnected && storeUser.equals(account.email, true)) return current
        closeQuietly()
        val s = session.getStore("imaps")
        try {
            s.connect(HOST, PORT, account.email.trim(), account.appPassword.replace(" ", "").trim())
        } catch (e: AuthenticationFailedException) {
            throw IllegalStateException(
                "Login IMAP ${account.email} gagal. Periksa Email + App Password (16 karakter tanpa spasi) dan pastikan IMAP Gmail aktif."
            )
        }
        store = s
        storeUser = account.email
        return s
    }

    private fun closeQuietly() {
        runCatching { store?.close() }
        store = null
        storeUser = ""
    }

    /** Jalankan [block] dengan koneksi IMAP (dipakai ulang; reconnect 1× bila putus). */
    private suspend fun <T> withStore(account: MailAccount, block: (Store) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                block(connect(account))
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: MessagingException) {
                closeQuietly()
                try {
                    block(connect(account))
                } catch (e2: MessagingException) {
                    closeQuietly()
                    throw IllegalStateException("IMAP gagal: " + (e2.message ?: e2.javaClass.simpleName))
                }
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) { mutex.withLock { closeQuietly() } }

    /** Tes login IMAP; mengembalikan jumlah pesan di INBOX. */
    suspend fun test(account: MailAccount): Int {
        withContext(Dispatchers.IO) { mutex.withLock { if (storeUser.equals(account.email, true)) closeQuietly() } }
        return withStore(account) { s ->
            val inbox = s.getFolder("INBOX")
            inbox.open(Folder.READ_ONLY)
            try { inbox.messageCount } finally { runCatching { inbox.close(false) } }
        }
    }

    private fun folders(s: Store, user: String): GmailFolders {
        folderCache[user.lowercase()]?.let { return it }
        var spam: String? = null
        var trash: String? = null
        var all: String? = null
        runCatching {
            s.defaultFolder.list("*").forEach { f ->
                val attrs = (f as? IMAPFolder)?.attributes?.map { it.lowercase() }.orEmpty()
                when {
                    "\\junk" in attrs -> spam = f.fullName
                    "\\trash" in attrs -> trash = f.fullName
                    "\\all" in attrs -> all = f.fullName
                }
            }
        }
        fun existing(vararg names: String) = names.firstOrNull { n -> runCatching { s.getFolder(n).exists() }.getOrDefault(false) }
        val result = GmailFolders(
            inbox = "INBOX",
            spam = spam ?: existing("[Gmail]/Spam", "SPAM"),
            trash = trash ?: existing("[Gmail]/Trash", "[Gmail]/Bin", "TRASH"),
            all = all ?: existing("[Gmail]/All Mail")
        )
        folderCache[user.lowercase()] = result
        return result
    }

    private fun label(f: GmailFolders, name: String): String = when (name) {
        f.inbox -> "Inbox"
        f.spam -> "Spam"
        f.trash -> "Sampah"
        f.all -> "All Mail"
        else -> name.substringAfterLast('/')
    }

    private fun addressList(list: Array<javax.mail.Address>?): String =
        list.orEmpty().joinToString(", ") { a -> (a as? InternetAddress)?.toUnicodeString() ?: a.toString() }

    private fun toMail(folder: Folder, f: GmailFolders, msg: Message, withBody: Boolean): MailMessage {
        val uid = runCatching { (folder as UIDFolder).getUID(msg) }.getOrDefault(msg.messageNumber.toLong())
        val body = if (withBody) MailBody().also { runCatching { readParts(msg, it) } } else MailBody()
        return MailMessage(
            folder = folder.fullName,
            folderLabel = label(f, folder.fullName),
            uid = uid,
            messageId = runCatching { msg.getHeader("Message-ID")?.firstOrNull() }.getOrNull().orEmpty(),
            from = runCatching { addressList(msg.from) }.getOrDefault(""),
            to = runCatching { addressList(msg.getRecipients(Message.RecipientType.TO)) }.getOrDefault(""),
            subject = runCatching { msg.subject }.getOrNull().orEmpty(),
            date = runCatching { (msg.receivedDate ?: msg.sentDate)?.time }.getOrNull() ?: 0L,
            text = body.text,
            html = body.html,
            loaded = withBody
        )
    }

    private class MailBody { var text = ""; var html = "" }

    private fun readParts(part: Part, out: MailBody) {
        val attachment = Part.ATTACHMENT.equals(part.disposition, true)
        when {
            part.isMimeType("text/plain") && !attachment -> if (out.text.isEmpty()) out.text = readText(part).take(200_000)
            part.isMimeType("text/html") && !attachment -> if (out.html.isEmpty()) out.html = readText(part).take(400_000)
            part.isMimeType("multipart/*") -> {
                val mp = part.content as? Multipart ?: return
                for (i in 0 until mp.count) readParts(mp.getBodyPart(i), out)
            }
            part.isMimeType("message/rfc822") -> (part.content as? Part)?.let { readParts(it, out) }
        }
    }

    private fun readText(part: Part): String =
        runCatching { part.content as? String }.getOrNull()
            ?: runCatching { part.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrDefault("")

    /** Folder yang dicari untuk alias: All Mail (atau INBOX) + Spam + Sampah. */
    private fun searchFolders(f: GmailFolders): List<String> = listOfNotNull(f.all ?: f.inbox, f.spam, f.trash).distinct()

    /**
     * Pesan terbaru untuk alamat [email] (alias ATAU email asli pendaftaran),
     * di Inbox/Spam/Sampah/All Mail — termasuk email yang di-*forward*.
     * Dipakai saat menunggu kode verifikasi provider (mis. Freebeat) yang
     * dikirim ke email akun, bukan ke alias Mail.
     */
    suspend fun messagesFor(account: MailAccount, email: String, limit: Int = 5): List<MailMessage> = withStore(account) { s ->
        val f = folders(s, account.email)
        val out = ArrayList<MailMessage>()
        for (name in searchFolders(f)) {
            val folder = runCatching { s.getFolder(name) }.getOrNull() ?: continue
            if (runCatching { folder.open(Folder.READ_ONLY) }.isFailure) continue
            try {
                val msgs = matchAlias(folder, email)
                msgs.sortedByDescending { it.messageNumber }.take(limit).forEach { out.add(toMail(folder, f, it, withBody = true)) }
            } finally {
                runCatching { folder.close(false) }
            }
        }
        out.distinctBy { it.messageId.ifBlank { it.key } }.sortedByDescending { it.date }.take(limit)
    }

    /** Alamat email dari akun Gmail yang dipakai (untuk menyamakan pengirim). */
    fun inboxAddress(account: MailAccount): String = account.email

    private fun matchAlias(folder: Folder, alias: String): Array<Message> {
        val term = OrTerm(
            RecipientStringTerm(Message.RecipientType.TO, alias),
            RecipientStringTerm(Message.RecipientType.CC, alias)
        )
        val found = runCatching { folder.search(term) }.getOrDefault(emptyArray())
        if (found.isNotEmpty()) return found
        // Fallback: pindai header 30 pesan terakhir (Delivered-To / X-Forwarded dsb.).
        val count = folder.messageCount
        if (count <= 0) return emptyArray()
        val recent = folder.getMessages(maxOf(1, count - 29), count)
        folder.fetch(recent, FetchProfile().apply { add(IMAPFolder.FetchProfileItem.HEADERS) })
        val needle = alias.lowercase()
        return recent.filter { m ->
            runCatching {
                val lines = (m as javax.mail.internet.MimeMessage).allHeaderLines
                var hit = false
                while (lines.hasMoreElements()) {
                    if ((lines.nextElement() as String).lowercase().contains(needle)) { hit = true; break }
                }
                hit
            }.getOrDefault(false)
        }.toTypedArray()
    }

    /** Pesan yang masuk ke [alias] (isi lengkap), terbaru dulu. */
    suspend fun aliasMessages(account: MailAccount, alias: String, limit: Int = 20): List<MailMessage> = withStore(account) { s ->
        val f = folders(s, account.email)
        val out = ArrayList<MailMessage>()
        for (name in searchFolders(f)) {
            val folder = runCatching { s.getFolder(name) }.getOrNull() ?: continue
            if (runCatching { folder.open(Folder.READ_ONLY) }.isFailure) continue
            try {
                val msgs = matchAlias(folder, alias)
                msgs.sortedByDescending { it.messageNumber }.take(limit).forEach { out.add(toMail(folder, f, it, withBody = true)) }
            } finally {
                runCatching { folder.close(false) }
            }
        }
        out.distinctBy { it.messageId.ifBlank { it.key } }.sortedByDescending { it.date }.take(limit)
    }

    /** Diagnosis inbox asli: [perFolder] pesan terakhir di Inbox, Spam, Sampah & All Mail (header saja). */
    suspend fun recent(account: MailAccount, perFolder: Int = 10): List<MailMessage> = withStore(account) { s ->
        val f = folders(s, account.email)
        val out = ArrayList<MailMessage>()
        for (name in listOfNotNull(f.inbox, f.spam, f.trash, f.all).distinct()) {
            val folder = runCatching { s.getFolder(name) }.getOrNull() ?: continue
            if (runCatching { folder.open(Folder.READ_ONLY) }.isFailure) continue
            try {
                val count = folder.messageCount
                if (count > 0) {
                    val msgs = folder.getMessages(maxOf(1, count - perFolder + 1), count)
                    folder.fetch(msgs, FetchProfile().apply {
                        add(FetchProfile.Item.ENVELOPE)
                        add(UIDFolder.FetchProfileItem.UID)
                    })
                    msgs.reversed().forEach { out.add(toMail(folder, f, it, withBody = false)) }
                }
            } finally {
                runCatching { folder.close(false) }
            }
        }
        out.distinctBy { if (it.folder == f.all) it.messageId.ifBlank { it.key } else it.key }
            .sortedByDescending { it.date }
    }

    /** Muat isi lengkap satu pesan. */
    suspend fun open(account: MailAccount, message: MailMessage): MailMessage = withStore(account) { s ->
        val f = folders(s, account.email)
        val folder = s.getFolder(message.folder)
        folder.open(Folder.READ_ONLY)
        try {
            val msg = (folder as UIDFolder).getMessageByUID(message.uid)
                ?: throw IllegalStateException("Pesan sudah tidak ada di ${message.folderLabel}.")
            toMail(folder, f, msg, withBody = true)
        } finally {
            runCatching { folder.close(false) }
        }
    }

    /** Hapus semua mail untuk [alias] dari Inbox/All Mail/Spam (Gmail memindahkannya ke Sampah). Mengembalikan jumlahnya. */
    suspend fun clearAlias(account: MailAccount, alias: String): Int = withStore(account) { s ->
        val f = folders(s, account.email)
        var total = 0
        for (name in listOfNotNull(f.inbox, f.all, f.spam).distinct()) {
            val folder = runCatching { s.getFolder(name) }.getOrNull() ?: continue
            if (runCatching { folder.open(Folder.READ_WRITE) }.isFailure) continue
            var expunge = false
            try {
                val msgs = matchAlias(folder, alias)
                if (msgs.isNotEmpty()) {
                    folder.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
                    total += msgs.size
                    expunge = true
                }
            } finally {
                runCatching { folder.close(expunge) }
            }
        }
        total
    }

    /** Alias Tag+: user+<tag>@gmail.com (tag 10 karakter acak). */
    fun tagAlias(email: String): Pair<String, String> {
        val user = email.substringBefore('@').substringBefore('+')
        val domain = email.substringAfter('@')
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val tag = (1..10).map { chars.random() }.joinToString("")
        return "$user+$tag@$domain" to tag
    }

    fun detectMode(email: String): String = if (email.lowercase().contains("@gmail.com")) "tag" else "simplelogin"
}

/** Alias SimpleLogin dari API. */
data class SimpleLoginAlias(val id: String, val email: String, val enabled: Boolean, val forwards: Int, val createdAt: Long)

data class SimpleLoginUser(val name: String, val email: String, val premium: Boolean)

/** Klien API SimpleLogin (https://app.simplelogin.io/api), header `Authentication`. */
object SimpleLogin {
    private const val BASE = "https://app.simplelogin.io/api"

    private class SlResponse(val code: Int, val body: String) {
        val json: JSONObject? get() = runCatching { JSONObject(body) }.getOrNull()
        val error: String get() = json?.optString("error")?.takeIf { it.isNotBlank() } ?: body.take(200)
    }

    private fun call(key: String, method: String, path: String, body: JSONObject? = null): SlResponse {
        require(key.isNotBlank()) { "API key SimpleLogin belum diisi (Mail → Data)." }
        val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authentication", key.trim())
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json")
            if (body != null) doOutput = true
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            return SlResponse(code, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun fail(r: SlResponse): Nothing = throw IllegalStateException(
        when (r.code) {
            401 -> "API key SimpleLogin tidak valid."
            429 -> "SimpleLogin membatasi (429 rate limit). Tunggu beberapa menit lalu coba lagi."
            else -> "SimpleLogin gagal (${r.code}): ${r.error}"
        }
    )

    suspend fun user(key: String): SimpleLoginUser = withContext(Dispatchers.IO) {
        val r = call(key, "GET", "/user_info")
        if (r.code !in 200..299) fail(r)
        val o = r.json ?: JSONObject()
        SimpleLoginUser(o.optString("name"), o.optString("email"), o.optBoolean("is_premium"))
    }

    /** Buat alias acak (retry 429 dengan backoff 4/8/16 detik). Mengembalikan (email, alias id). */
    suspend fun create(key: String, note: String = "flowgen"): Pair<String, String> = withContext(Dispatchers.IO) {
        var last: SlResponse? = null
        for (attempt in 0 until 4) {
            val r = runCatching { call(key, "POST", "/alias/random/new?mode=uuid", JSONObject().put("note", note)) }
                .getOrElse { e ->
                    if (attempt == 3) throw IllegalStateException("Tidak bisa menghubungi SimpleLogin: ${e.message}")
                    delay(4_000L shl attempt); null
                } ?: continue
            if (r.code == 429 && attempt < 3) { last = r; delay(4_000L shl attempt); continue }
            if (r.code !in 200..299) fail(r)
            // Bentuk respons bervariasi: {"alias":"x"} | {"alias":{email,id}} | {email,id} | "x"
            val o = r.json
            var email: String? = null
            var id = ""
            if (o == null) {
                email = r.body.trim().trim('"').takeIf { it.contains('@') }
            } else {
                when (val alias = o.opt("alias")) {
                    is String -> email = alias
                    is JSONObject -> { email = alias.optString("email"); id = alias.optString("id") }
                }
                if (email.isNullOrBlank()) email = o.optString("email")
                if (id.isBlank() || id == "null") id = o.optString("id")
            }
            if (email.isNullOrBlank()) throw IllegalStateException("Respons SimpleLogin tanpa email alias.")
            if (id.isBlank() || id == "null") id = aliasesBlocking(key).firstOrNull { it.email.equals(email, true) }?.id.orEmpty()
            return@withContext email to id
        }
        fail(last ?: SlResponse(429, ""))
    }

    private fun aliasesBlocking(key: String): List<SimpleLoginAlias> {
        val out = ArrayList<SimpleLoginAlias>()
        for (page in 0 until 5) {
            val r = call(key, "GET", "/v2/aliases?page_id=$page")
            if (r.code !in 200..299) fail(r)
            val arr = r.json?.optJSONArray("aliases") ?: runCatching { JSONArray(r.body) }.getOrNull() ?: JSONArray()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                out.add(
                    SimpleLoginAlias(
                        id = a.optString("id"),
                        email = a.optString("email"),
                        enabled = a.optBoolean("enabled", true),
                        forwards = a.optInt("nb_forward"),
                        createdAt = a.optLong("creation_timestamp") * 1000L
                    )
                )
            }
            if (arr.length() < 20) break
        }
        return out.sortedByDescending { it.createdAt }
    }

    suspend fun aliases(key: String): List<SimpleLoginAlias> = withContext(Dispatchers.IO) { aliasesBlocking(key) }

    suspend fun delete(key: String, id: String) = withContext(Dispatchers.IO) {
        require(id.isNotBlank() && id.all(Char::isDigit)) { "ID alias SimpleLogin tidak valid." }
        val r = call(key, "DELETE", "/aliases/$id")
        if (r.code !in 200..299 && r.code != 404) fail(r)
    }
}
