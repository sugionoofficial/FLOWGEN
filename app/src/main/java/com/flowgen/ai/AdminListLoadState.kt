package com.flowgen.ai

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

/** Read-only list loading. Unknown/error is not an empty result; failures retain
 * the last successful snapshot. Repeated taps never start concurrent requests. */
internal class AdminListLoadState<T>(private val fallbackError: String) {
    var rows: List<T>? by mutableStateOf(null)
        private set
    var loading: Boolean by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set

    val loaded: Boolean get() = rows != null
    val empty: Boolean get() = loaded && !loading && error == null && rows!!.isEmpty()

    /** Apply a confirmed mutation to the visible snapshot without clearing it. */
    fun updateRows(transform: (List<T>) -> List<T>) {
        rows?.let { rows = transform(it) }
    }

    suspend fun refresh(load: suspend () -> List<T>) {
        if (loading) return
        loading = true
        error = null
        try {
            rows = load().toList()
        } catch (cancelled: CancellationException) {
            // A disposed tab/logout must not turn cancellation into empty data
            // or launch another request from a cancelled polling coroutine.
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message?.trim()?.takeIf { it.isNotEmpty() }?.take(300) ?: fallbackError
        } finally {
            loading = false
        }
    }
}
