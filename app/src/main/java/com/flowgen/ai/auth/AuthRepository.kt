package com.flowgen.ai.auth

import com.flowgen.ai.BuildConfig
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.first
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import org.json.JSONObject

/**
 * Supabase Auth client. Only the public/publishable key belongs in the Android app.
 * Never place the service_role key in this project.
 */
object AuthRepository {
    /** Selaras rencana server: password baru minimal 8 karakter. */
    const val MIN_PASSWORD_LENGTH = 8
    const val AUTH_REDIRECT = "flowgen://auth"

    private val configured: Boolean
        get() = BuildConfig.SUPABASE_URL.isNotBlank() &&
            BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()

    private val client by lazy {
        check(configured) {
            "Supabase belum dikonfigurasi. Isi FLOWGEN_SUPABASE_URL dan FLOWGEN_SUPABASE_PUBLISHABLE_KEY di local.properties."
        }
        createSupabaseClient(
            supabaseUrl = BuildConfig.SUPABASE_URL,
            supabaseKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
        ) {
            install(Auth)
        }
    }

    fun isConfigured(): Boolean = configured

    fun currentAccessToken(): String? = if (configured) client.auth.currentAccessTokenOrNull() else null

    fun currentUserId(): String? = if (configured) client.auth.currentUserOrNull()?.id else null

    fun currentEmail(): String? = if (configured) client.auth.currentUserOrNull()?.email else null

    suspend fun restoreSession(): Boolean {
        if (!configured) return false
        client.auth.sessionStatus.first { it !is SessionStatus.Initializing }
        return client.auth.currentSessionOrNull() != null
    }

    suspend fun signIn(email: String, password: String) {
        requireConfigured()
        client.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    /**
     * Daftar akun baru. Mengembalikan true bila akun menunggu konfirmasi
     * email (server autoconfirm mati, belum ada sesi), false bila akun
     * langsung aktif dan sesi sudah terbentuk (autoconfirm masih menyala).
     */
    suspend fun signUp(email: String, password: String): Boolean {
        requireConfigured()
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "Password minimal $MIN_PASSWORD_LENGTH karakter."
        }
        val user = client.auth.signUpWith(Email, redirectUrl = AUTH_REDIRECT) {
            this.email = email.trim()
            this.password = password
        }
        return user != null
    }

    /** Kirim ulang email konfirmasi pendaftaran. */
    suspend fun resendConfirmationEmail(email: String) {
        requireConfigured()
        require(email.isNotBlank()) { "Alamat email wajib diisi." }
        val response = recoveryHttpClient.post(
            "${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/resend?redirect_to=${android.net.Uri.encode(AUTH_REDIRECT)}"
        ) {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            contentType(ContentType.Application.Json)
            setBody("""{"type":"signup","email":${JSONObject.quote(email.trim())}}""")
        }
        check(response.status.isSuccess()) {
            val detail = response.bodyAsText().take(300)
            "Kirim ulang email konfirmasi gagal (${response.status.value}): $detail"
        }
    }

    /** True bila error login disebabkan email yang belum terkonfirmasi. */
    fun isEmailNotConfirmed(error: Throwable): Boolean {
        val text = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return "email not confirmed" in text || "email_not_confirmed" in text
    }

    private val recoveryHttpClient by lazy { HttpClient(Android) }

    suspend fun sendRecoveryEmail(email: String) {
        requireConfigured()
        require(email.isNotBlank()) { "Alamat email wajib diisi." }

        val redirectTo = "flowgen://auth"
        val response = recoveryHttpClient.post(
            "${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/recover?redirect_to=${android.net.Uri.encode(redirectTo)}"
        ) {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            contentType(ContentType.Application.Json)
            setBody("""{"email":${JSONObject.quote(email.trim())}}""")
        }

        check(response.status.isSuccess()) {
            val detail = response.bodyAsText().take(300)
            "Permintaan reset password gagal (${response.status.value}): $detail"
        }
    }

    suspend fun updatePassword(accessToken: String, newPassword: String) {
        requireConfigured()
        require(accessToken.isNotBlank()) { "Token pemulihan tidak valid atau sudah kedaluwarsa." }
        require(newPassword.length >= MIN_PASSWORD_LENGTH) { "Password minimal $MIN_PASSWORD_LENGTH karakter." }

        val response = recoveryHttpClient.put(
            "${BuildConfig.SUPABASE_URL.trimEnd('/')}/auth/v1/user"
        ) {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            header("Authorization", "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"password":${JSONObject.quote(newPassword)}}""")
        }

        check(response.status.isSuccess()) {
            val detail = response.bodyAsText().take(300)
            "Pembaruan password gagal (${response.status.value}): $detail"
        }
    }

    suspend fun signOut() {
        requireConfigured()
        client.auth.signOut()
    }

    private fun requireConfigured() {
        check(configured) {
            "Supabase belum dikonfigurasi. Isi FLOWGEN_SUPABASE_URL dan FLOWGEN_SUPABASE_PUBLISHABLE_KEY di local.properties."
        }
    }
}
