package com.flowgen.ai

import com.flowgen.ai.auth.AuthRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Konfirmasi email: deteksi error belum-terkonfirmasi + password minimum 8. */
class AuthConfirmationTest {

    @Test
    fun minPasswordIsEight() {
        assertEquals(8, AuthRepository.MIN_PASSWORD_LENGTH)
    }

    @Test
    fun detectsEmailNotConfirmed() {
        assertTrue(AuthRepository.isEmailNotConfirmed(RuntimeException("Email not confirmed")))
        assertTrue(AuthRepository.isEmailNotConfirmed(RuntimeException("email_not_confirmed")))
        assertTrue(
            AuthRepository.isEmailNotConfirmed(
                RuntimeException("login gagal", IllegalStateException("Email not confirmed"))
            )
        )
    }

    @Test
    fun otherErrorsAreNotEmailNotConfirmed() {
        assertFalse(AuthRepository.isEmailNotConfirmed(RuntimeException("Invalid login credentials")))
        assertFalse(AuthRepository.isEmailNotConfirmed(RuntimeException("network timeout")))
    }
}
