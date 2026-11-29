package com.flowgen.ai.auth

import com.flowgen.ai.BuildConfig
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.first

/**
 * Supabase Auth client. Only the public/publishable key belongs in the Android app.
 * Never place the service_role key in this project.
 */
object AuthRepository {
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

    suspend fun signUp(email: String, password: String) {
        requireConfigured()
        client.auth.signUpWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    suspend fun sendRecoveryEmail(email: String) {
        requireConfigured()
        require(email.isNotBlank()) { "Alamat email wajib diisi." }
        client.auth.sendRecoveryEmail(email = email.trim())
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
