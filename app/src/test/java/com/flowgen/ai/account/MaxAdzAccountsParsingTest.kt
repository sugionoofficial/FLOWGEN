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
    @Test fun savedHistoryUsesProviderRecordIdNotDatabaseId() {
        val record = MaxAdzRepository.parseRecord(JSONObject()
            .put("id", "database-uuid").put("record_id", "provider-task")
            .put("account_id", 7).put("mode", 1).put("status", 1)
            .put("result_url", "https://result.test/image.png"))
        assertEquals("provider-task", record.id)
        assertEquals(7, record.accountId)
        assertTrue(record.isImage)
        assertTrue(record.success)
        assertEquals("https://result.test/image.png", record.resultUrl)
    }

    @Test fun providerHistoryStillParsesNormally() {
        val record = MaxAdzRepository.parseRecord(JSONObject()
            .put("id", "provider-task").put("type", 2).put("status", 2))
        assertEquals("provider-task", record.id)
        assertEquals(2, record.type)
        assertTrue(record.done)
    }
}
