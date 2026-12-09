package com.flowgen.ai.reply

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class TikTokReplyState(
    val input: ReplyInput = ReplyInput(),
    val videoUrl: String = "",
    val models: List<ReplyModel> = emptyList(),
    val modelsLoading: Boolean = true,
    val modelError: String? = null,
    val busy: Boolean = false,
    val consent: Boolean = false,
    val result: ReplyResult? = null,
    val selected: Int = 0,
    val editedReply: String = "",
    val reviewed: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val savedId: String? = null,
    val history: List<SavedReplyDraft> = emptyList(),
    val historyLoading: Boolean = true,
    val historyBusy: Boolean = false,
    val historyError: String? = null
)

/** Activity-scoped, keyed by the FLOWGEN user ID: survives rotation without
 * issuing another paid inference and never mixes another user's form/history.
 */
class TikTokReplyViewModel(application: Application, private val userId: String) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(TikTokReplyState())
    val state = mutable.asStateFlow()

    init { reloadModels(); reloadHistory() }

    private fun requireSession() {
        check(AuthRepository.currentUserId() == userId) { "Sesi akun berubah. Buka ulang alat ini." }
    }
    fun setInput(transform: (ReplyInput) -> ReplyInput) {
        if (mutable.value.busy || mutable.value.historyBusy) return
        mutable.update { it.copy(input = transform(it.input), result = null, editedReply = "", reviewed = false,
            error = null, notice = null, savedId = null, selected = 0) }
    }
    fun setVideoUrl(value: String) { if (!mutable.value.busy) mutable.update { it.copy(videoUrl = value.take(1000), notice = null) } }
    fun setConsent(value: Boolean) { mutable.update { it.copy(consent = value) } }
    fun setReviewed(value: Boolean) { mutable.update { it.copy(reviewed = value) } }
    fun editReply(value: String) { mutable.update { it.copy(editedReply = TikTokReplyPolicy.takeCharacters(value, TikTokReplyPolicy.REPLY_LIMIT), reviewed = false, notice = null) } }
    fun selectReply(index: Int) {
        val result = mutable.value.result ?: return
        val text = result.replies.getOrNull(index) ?: return
        mutable.update { it.copy(selected = index, editedReply = text, reviewed = false, notice = null) }
    }
    fun copied() { mutable.update { it.copy(notice = "Balasan disalin, belum dikirim. Tempel dan kirim sendiri di TikTok.") } }
    fun clearComment() {
        if (mutable.value.busy || mutable.value.historyBusy) return
        mutable.update { it.copy(input = it.input.copy(comment = ""), videoUrl = "", result = null, editedReply = "", reviewed = false, error = null, notice = null, savedId = null) }
    }
    fun reloadModels() {
        if (mutable.value.busy || mutable.value.historyBusy) return
        mutable.update { it.copy(modelsLoading = true, modelError = null) }
        viewModelScope.launch {
            try {
                requireSession()
                val list = TikTokReplyRepository.models(userId)
                mutable.update { current ->
                    val code = if (current.result != null) current.input.model else
                        current.input.model.takeIf { chosen -> list.models.any { it.code == chosen } } ?: list.models.firstOrNull()?.code.orEmpty()
                    current.copy(models = list.models, input = current.input.copy(model = code),
                        modelError = list.reason.takeIf { it.isNotBlank() })
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(modelError = e.message ?: "Daftar model belum dapat dimuat.") } }
            finally { mutable.update { it.copy(modelsLoading = false) } }
        }
    }
    fun generate() {
        val snapshot = mutable.value
        if (snapshot.busy || snapshot.modelsLoading || snapshot.historyBusy) return
        val error = TikTokReplyPolicy.inputError(snapshot.input)
            ?: if (!snapshot.consent) "Setujui pemrosesan komentar oleh provider AI terlebih dahulu."
            else if (snapshot.models.none { it.code == snapshot.input.model }) "Pilih model aktif sebelum membuat draf baru." else null
        if (error != null) { mutable.update { it.copy(error = error) }; return }
        mutable.update { it.copy(busy = true, error = null, notice = null, reviewed = false) }
        viewModelScope.launch {
            try {
                requireSession()
                val result = TikTokReplyRepository.draft(userId, snapshot.input, snapshot.consent)
                requireSession()
                mutable.update { it.copy(result = result, selected = 0, editedReply = result.replies.first(), savedId = null) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(error = e.message ?: "Gagal membuat draf AI.") } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    private fun reloadHistory() {
        viewModelScope.launch {
            try {
                requireSession()
                val rows = withContext(Dispatchers.IO) { TikTokDraftStore.load(getApplication<Application>(), userId) }
                mutable.update { it.copy(history = rows) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(historyError = "Riwayat lokal tidak dapat dibaca. Hapus riwayat jika ingin memulai ulang; draf baru tidak akan menimpa file yang gagal dibaca.") } }
            finally { mutable.update { it.copy(historyLoading = false) } }
        }
    }
    fun saveDraft() {
        val s = mutable.value
        if (s.busy || s.historyBusy || !TikTokReplyPolicy.canCopy(s.editedReply, s.reviewed)) return
        val result = s.result ?: return
        val item = SavedReplyDraft(s.savedId ?: UUID.randomUUID().toString(), System.currentTimeMillis(),
            s.input.copy(model = result.model), TikTokReplyPolicy.videoUrl(s.videoUrl).orEmpty(), s.editedReply.trim(), result.modelName)
        mutable.update { it.copy(historyBusy = true, historyError = null) }
        viewModelScope.launch {
            try {
                requireSession()
                val rows = withContext(Dispatchers.IO) { TikTokDraftStore.save(getApplication<Application>(), userId, item) }
                mutable.update { it.copy(history = rows, savedId = item.id, notice = "Draf disimpan terenkripsi di perangkat ini. Belum dikirim ke TikTok.") }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(historyError = "Draf belum berhasil disimpan. Periksa ruang penyimpanan atau hapus riwayat yang tidak dapat dibaca.") } }
            finally { mutable.update { it.copy(historyBusy = false) } }
        }
    }
    fun restoreDraft(item: SavedReplyDraft) {
        if (mutable.value.busy || mutable.value.historyBusy) return
        mutable.update { it.copy(input = item.input, videoUrl = item.videoUrl,
            result = ReplyResult(listOf(item.reply), "Draf tersimpan. Periksa kembali informasi sebelum digunakan.", item.input.model, item.modelName),
            selected = 0, editedReply = item.reply, reviewed = false, consent = false, savedId = item.id, error = null,
            notice = "Draf lokal dibuka. Tidak ada komentar yang dikirim.") }
    }
    fun deleteHistory(id: String? = null) {
        if (mutable.value.historyBusy) return
        mutable.update { it.copy(historyBusy = true) }
        viewModelScope.launch {
            try {
                requireSession()
                val rows = withContext(Dispatchers.IO) {
                    if (id == null) { TikTokDraftStore.clear(getApplication<Application>(), userId); emptyList() }
                    else TikTokDraftStore.delete(getApplication<Application>(), userId, id)
                }
                mutable.update { it.copy(history = rows, historyError = null,
                    savedId = it.savedId?.takeUnless { saved -> id == null || saved == id }) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.update { it.copy(historyError = "Riwayat belum berhasil dihapus. Coba lagi.") } }
            finally { mutable.update { it.copy(historyBusy = false) } }
        }
    }
}
