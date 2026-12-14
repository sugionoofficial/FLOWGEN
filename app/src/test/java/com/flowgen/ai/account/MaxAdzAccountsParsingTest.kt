package com.flowgen.ai.account

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaxAdzAccountsParsingTest {
    @Test fun explicitEmptyArrayIsAValidEmptyResult() {
        assertTrue(parseMaxAdzAccounts(JSONObject().put("accounts", JSONArray())).isEmpty())
    }

    @Test fun errorObjectIsNotSilentlyParsedAsAnEmptyList() {
        val failure = assertThrows(IllegalStateException::class.java) {
            parseMaxAdzAccounts(JSONObject().put("error", "Too many requests at database gateway."))
        }
        assertEquals("Too many requests at database gateway.", failure.message)
    }

    @Test fun missingAccountsFieldIsAnInvalidResponseNotAnEmptyList() {
        val failure = assertThrows(IllegalStateException::class.java) {
            parseMaxAdzAccounts(JSONObject())
        }
        assertEquals("Respons daftar akun MaxAdz tidak valid.", failure.message)
    }
}
