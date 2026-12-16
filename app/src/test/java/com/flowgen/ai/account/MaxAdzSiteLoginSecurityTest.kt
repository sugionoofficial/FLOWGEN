package com.flowgen.ai.account

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaxAdzSiteLoginSecurityTest {
    @Test fun officialHttpsOriginsAreAllowed() {
        listOf(
            "https://maxadz.com/",
            "https://www.maxadz.com/login",
            "https://MAXADZ.com:443/api/auth/email/login",
            "https://maxadz.com/path?next=https://example.test"
        ).forEach { assertTrue(it, isMaxAdzOfficialUrl(it)) }
    }

    @Test fun spoofedHostsSchemesPortsAndUserInfoAreRejected() {
        listOf(
            null, "", "about:blank", "http://maxadz.com/", "javascript:alert(1)",
            "https://evil.test/?next=maxadz.com", "https://maxadz.com.evil.test/",
            "https://evilmaxadz.com/", "https://maxadz.com@evil.test/",
            "https://evil.test@maxadz.com/", "https://maxadz.com:444/",
            "https://other.maxadz.com/", "https://maxadz.com./", "https://%6daxadz.com/"
        ).forEach { assertFalse(it ?: "null", isMaxAdzOfficialUrl(it)) }
    }

    @Test fun parsesNestedProviderResponseAndOptionalRefreshToken() {
        val payload = """{"code":0,"data":{"accessToken":"fixture-access","refreshToken":"fixture-refresh"}}"""
        assertEquals("fixture-access" to "fixture-refresh", parseMaxAdzTokens(payload))
        assertEquals("fixture-access" to "", parseMaxAdzTokens("""{"accessToken":"fixture-access"}"""))
    }

    @Test fun parsesJsonEncodedStorageValue() {
        val payload = """{"data":{"accessToken":"fixture-access","refreshToken":"fixture-refresh"}}"""
        assertEquals("fixture-access" to "fixture-refresh", parseMaxAdzTokens(JSONObject.quote(payload)))
    }

    @Test fun doesNotTreatMentionsOfTokenOrEmptyValuesAsAValidSession() {
        listOf(
            "accessToken", "not-json accessToken", "{}", "null", "[]",
            """{"accessToken":""}""", """{"accessToken":"  "}""",
            """{"accessToken":123}""", """{"data":{"refreshToken":"fixture-refresh"}}"""
        ).forEach { assertNull(it, parseMaxAdzTokens(it)) }
    }

    @Test fun rejectsOversizedAccessToken() {
        val payload = JSONObject().put("accessToken", "x".repeat(8193)).toString()
        assertNull(parseMaxAdzTokens(payload))
    }
}
