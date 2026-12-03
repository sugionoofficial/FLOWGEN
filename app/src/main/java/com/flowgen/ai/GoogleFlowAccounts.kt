package com.flowgen.ai

import android.content.Context
import android.os.FileObserver
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Daftar akun Google Flow yang selalu dibaca dari file akun (dibaca ulang saat
 * file berubah). Akun disimpan di file di [Context.filesDir] karena browser
 * slot berjalan di proses terpisah (:flow_account_N) — SharedPreferences
 * MODE_PRIVATE tidak di-share lintas proses, sehingga email/credit yang ditulis
 * browser tidak pernah muncul di proses utama.
 *
 * FileObserver memantau file akun; saat proses browser slot menulis
 * email/credit, proses utama langsung me-refresh daftar akun tanpa perlu
 * navigasi ulang.
 */
@Composable
fun rememberFlowAccounts(context: Context): List<GoogleFlowAccount> {
    var accounts by remember(context) {
        mutableStateOf<List<GoogleFlowAccount>>(GoogleFlowAccountStore.load(context))
    }

    // Reload saat file akun berubah (ditulis oleh proses browser slot atau
    // proses utama saat tambah/hapus akun).
    DisposableEffect(context) {
        val file = File(context.filesDir, GoogleFlowAccountStore.FILE_NAME)
        val observer = object : FileObserver(file) {
            override fun onEvent(event: Int, path: String?) {
                accounts = GoogleFlowAccountStore.load(context)
            }
        }
        observer.startWatching()
        onDispose { observer.stopWatching() }
    }

    return accounts
}
