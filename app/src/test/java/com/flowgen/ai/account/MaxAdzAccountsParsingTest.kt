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

    private fun balanceRow(id: Int = 1, points: Any? = 210, ok: Boolean = true, error: String? = null): JSONObject =
        JSONObject().put("id", id).put("points", points ?: JSONObject.NULL).put("ok", ok).apply {
            if (error != null) put("error", error)
        }
    private fun balanceResponse(vararg rows: JSONObject): JSONObject =
        JSONObject().put("accounts", JSONArray().apply { rows.forEach { put(it) } })

    @Test fun verifiedBalanceAcceptsNumericStringAndZero() {
        assertEquals(210L, parseMaxAdzBalances(balanceResponse(balanceRow(points = "210")), 1).single().points)
        assertEquals(0L, parseMaxAdzBalances(balanceResponse(balanceRow(points = 0)), 1).single().points)
    }

    @Test fun embeddedLegacyFailureIsNotSuccessEvenWithHttp200() {
        val failure = assertThrows(IllegalStateException::class.java) {
            parseMaxAdzBalances(balanceResponse(balanceRow(points = null, ok = false, error = "MaxAdz sedang membatasi permintaan")), 1)
        }
        assertEquals("MaxAdz sedang membatasi permintaan", failure.message)
    }

    @Test fun missingInvalidOrMismatchedBalanceCannotReplaceCachedPoints() {
        listOf(null, "", "210 credits", -1, 1.5, true).forEach { invalid ->
            assertThrows(IllegalStateException::class.java) { parseMaxAdzBalances(balanceResponse(balanceRow(points = invalid)), 1) }
        }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzBalances(balanceResponse(balanceRow(id = 2)), 1) }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzBalances(balanceResponse(), 1) }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzBalances(JSONObject(), 1) }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzBalances(balanceResponse(JSONObject().put("id", 1).put("points", 210)), 1) }
    }

    @Test fun topLevelErrorIsNotIgnoredEvenIfRowLooksSuccessful() {
        val failure = assertThrows(IllegalStateException::class.java) {
            parseMaxAdzBalances(balanceResponse(balanceRow()).put("error", "Gateway unavailable"), 1)
        }
        assertEquals("Gateway unavailable", failure.message)
    }

    @Test fun bulkReturnsExplicitPerAccountFailuresWithoutInventingZero() {
        val rows = parseMaxAdzBalances(balanceResponse(balanceRow(1, 255), balanceRow(2, null, false, "offline")))
        assertEquals(255L, rows[0].points)
        assertTrue(rows[0].ok)
        assertEquals(null, rows[1].points)
        assertEquals("offline", rows[1].error)
        assertTrue(!rows[1].ok)
    }
}
