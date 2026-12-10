package com.flowgen.ai.reply.browser

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.flowgen.ai.auth.AuthRepository

/** Non-exported same-UID IPC. The isolated browser checks the MAIN process's
 * live FLOWGEN login instead of keeping a stale cross-process auth session.
 * No TikTok cookies/passwords/tokens ever enter this provider.
 */
class TikTokBrowserSessionProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(Binder.getCallingUid() == Process.myUid()) { "Private provider" }
        check(method == "session") { "Unsupported operation" }
        return Bundle().apply {
            putString("owner", AuthRepository.currentUserId())
            putString("token", AuthRepository.currentAccessToken())
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
