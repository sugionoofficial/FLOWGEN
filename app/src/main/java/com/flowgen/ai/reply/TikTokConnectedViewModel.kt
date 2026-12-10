package com.flowgen.ai.reply

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class TikTokConnectedState(
    val status: TikTokConnectedStatus = TikTokConnectedStatus(), val input: TikTokCampaignInput = TikTokCampaignInput(),
    val loaded: Boolean = false, val busy: Boolean = false, val error: String? = null, val notice: String? = null,
    val posts: List<TikTokPost> = emptyList(), val nextCursor: Long? = null, val models: List<ReplyModel> = emptyList(),
    val modelReason: String = "", val browserUrl: String? = null
)
class TikTokConnectedViewModel(private val uid: String) : ViewModel() {
    private val mutable = MutableStateFlow(TikTokConnectedState())
    val state = mutable.asStateFlow()
    private val mutex = Mutex()
    private var proof: String? = null // memory only; restart authorization if process was killed
    init {
        refresh()
        viewModelScope.launch {
            TikTokOAuthReturn.event.collect { event ->
                if (event == null || AuthRepository.currentUserId() != uid) return@collect
                if (event.error || proof == null) {
                    mutable.update { it.copy(error = "Otorisasi gagal, izin belum lengkap, atau aplikasi sempat ditutup. Hubungkan ulang dari perangkat ini.") }
                    TikTokOAuthReturn.clear(); return@collect
                }
                task {
                    TikTokConnectedRepository.request(uid, "connect_complete", JSONObject().put("ticket", event.ticket).put("proof", proof))
                    proof = null; TikTokOAuthReturn.clear()
                    mutable.update { it.copy(notice = "Akun terotorisasi. Pilih postingan dan pengaturan sebelum mulai.", posts = emptyList()) }
                }
            }
        }
    }
    private fun session() { check(AuthRepository.currentUserId() == uid) { "Sesi akun berubah. Buka ulang alat ini." } }
    private suspend fun reload() {
        session()
        val status = TikTokConnectedRepository.status(uid)
        mutable.update { old -> old.copy(status = status, loaded = true, input = if (!old.loaded) status.settings else old.input) }
    }
    private fun task(block: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                mutable.update { it.copy(busy = true, error = null, notice = null) }
                try { session(); block(); reload() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    mutable.update { it.copy(error = e.message ?: "Permintaan belum berhasil. Muat ulang status.") }
                    // A lost response may still have published; fetch persisted state, never replay the write.
                    runCatching { reload() }
                } finally { mutable.update { it.copy(busy = false) } }
            }
        }
    }
    fun refresh() {
        if (mutable.value.busy) return
        task {
            reload()
            if (mutable.value.models.isEmpty()) {
                runCatching { TikTokReplyRepository.models(uid) }.onSuccess { list ->
                    mutable.update { it.copy(models = list.models, modelReason = list.reason,
                        input = if (it.input.model.isBlank()) it.input.copy(model = list.models.firstOrNull()?.code.orEmpty()) else it.input) }
                }.onFailure { e -> mutable.update { it.copy(modelReason = e.message ?: "Model belum tersedia.") } }
            }
        }
    }
    fun edit(transform: (TikTokCampaignInput) -> TikTokCampaignInput) { if (!mutable.value.busy) mutable.update { it.copy(input = transform(it.input)) } }
    fun togglePost(id: String) = edit { input -> input.copy(videoIds = if (id in input.videoIds) input.videoIds - id else if (input.videoIds.size < 3) input.videoIds + id else input.videoIds) }
    fun connect() = task {
        TikTokOAuthReturn.clear()
        val p = TikTokConnectedPolicy.proof(); proof = p
        val r = TikTokConnectedRepository.request(uid, "connect_begin", JSONObject().put("proof_hash", TikTokConnectedPolicy.hash(p)))
        val url = r.getString("url")
        check(TikTokConnectedPolicy.startUrl(url, BuildConfig.SUPABASE_URL)) { "URL otorisasi tidak valid." }
        mutable.update { it.copy(browserUrl = url) }
    }
    fun browserOpened() { mutable.update { it.copy(browserUrl = null) } }
    fun browserFailed() { mutable.update { it.copy(browserUrl = null, error = "Browser tidak dapat dibuka. Pasang/aktifkan browser lalu hubungkan ulang.") } }
    fun loadPosts(more: Boolean = false) = task {
        val body = JSONObject()
        if (more) mutable.value.nextCursor?.let { body.put("cursor", it) }
        val r = TikTokConnectedRepository.request(uid, "posts", body)
        val rows = r.optJSONArray("posts")
        val posts = buildList { if (rows != null) for (i in 0 until rows.length()) {
            val p = rows.optJSONObject(i) ?: continue
            add(TikTokPost(p.optString("id"), p.optString("caption"), p.optString("share_url")))
        } }
        mutable.update { it.copy(posts = (if (more) it.posts + posts else posts).distinctBy { p -> p.id }, nextCursor = if (r.optBoolean("has_more") && !r.isNull("cursor")) r.optLong("cursor") else null) }
    }
    fun start() {
        val input = mutable.value.input
        if (!TikTokConnectedPolicy.canStart(input) || mutable.value.models.none { it.code == input.model }) return
        task { TikTokConnectedRepository.request(uid, "campaign_save", input.json()); mutable.update { it.copy(notice = "Dimulai. Server akan memindai komentar, biasanya dalam 1–5 menit. Mode otomatis hanya untuk komentar baru setelah mulai.") } }
    }
    fun pause() = task { TikTokConnectedRepository.request(uid, "pause"); mutable.update { it.copy(notice = "Dijeda. Kiriman yang sudah dimulai tidak dapat ditarik kembali.") } }
    fun sync() = task { TikTokConnectedRepository.request(uid, "request_sync"); mutable.update { it.copy(notice = "Sinkronisasi dijadwalkan. Muat ulang status sekitar satu menit lagi.") } }
    fun disconnect() = task {
        val r = TikTokConnectedRepository.request(uid, "disconnect", JSONObject().put("confirmed", true))
        proof = null
        mutable.update { TikTokConnectedState(busy = true, models = it.models, notice = r.optString("message")) }
    }
    fun skip(id: String) = task { TikTokConnectedRepository.request(uid, "skip", JSONObject().put("job_id", id)) }
    fun generate(id: String) = task {
        check(mutable.value.input.consent) { "Setujui pemrosesan komentar oleh provider AI terlebih dahulu." }
        TikTokConnectedRepository.request(uid, "generate", JSONObject().put("job_id", id).put("consent", true), dispatch = true)
    }
    fun send(job: TikTokJob, text: String, reviewed: Boolean) {
        if (!TikTokConnectedPolicy.canSend(text, reviewed, job.state)) return
        task {
            TikTokConnectedRepository.request(uid, "send", JSONObject().put("job_id", job.id).put("text", text.trim()).put("confirmed", true), dispatch = true)
            mutable.update { it.copy(notice = "Balasan dikonfirmasi API TikTok. Visibilitas mengikuti moderasi TikTok.") }
        }
    }
    fun reconcile(id: String) = task {
        val r = TikTokConnectedRepository.request(uid, "reconcile", JSONObject().put("job_id", id), dispatch = true)
        mutable.update { it.copy(notice = r.optString("message").ifBlank { "Balasan telah dikonfirmasi dari TikTok." }) }
    }
}
