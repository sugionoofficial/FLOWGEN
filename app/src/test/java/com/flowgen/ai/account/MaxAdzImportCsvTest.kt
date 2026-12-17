package com.flowgen.ai.account

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaxAdzImportCsvTest {
    @Test fun canonicalCsvNormalizesEmailAndPreservesPlusAliases() {
        val rows = parseMaxAdzImportCsv("\uFEFFemail,reported_credits\r\n Owner+One@Example.test ,300\r\nowner+two@example.test,0\r\n")
        assertEquals(listOf(MaxAdzImportRow("owner+one@example.test", 300), MaxAdzImportRow("owner+two@example.test", 0)), rows)
    }

    @Test fun quotedFieldsSemicolonAndCreditAliasesAreSupported() {
        val rows = parseMaxAdzImportCsv("\n\nEmail;Poin;Catatan\r\n\"owner@example.test\";\"415\";\"nama, \"\"uji\"\"\"\r\n")
        assertEquals(listOf(MaxAdzImportRow("owner@example.test", 415)), rows)
    }

    @Test fun emailOnlyAndHeaderlessFilesAreSupported() {
        assertEquals(listOf(MaxAdzImportRow("owner@example.test", 0)), parseMaxAdzImportCsv("email\nowner@example.test"))
        assertEquals(listOf(MaxAdzImportRow("owner@example.test", 17)), parseMaxAdzImportCsv("owner@example.test,17"))
    }

    @Test fun duplicateEmailIsRejectedCaseInsensitively() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            parseMaxAdzImportCsv("email,credits\nOwner@example.test,1\nowner@EXAMPLE.test,2")
        }
        assertTrue(error.message.orEmpty().contains("duplikat"))
    }

    @Test fun invalidEmailCreditAndHeadersAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,credits\nbad address,2") }
        for (credit in listOf("-1", "1.5", "", "1000000001", "99999999999999999999")) {
            assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,credits\nowner@example.test,$credit") }
        }
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("name,credits\nowner,2") }
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,email\nowner@example.test,other@example.test") }
    }

    @Test fun secretColumnsAreRejectedBeforeAnyUpload() {
        for (secret in listOf("password", "sandi", "access_token", "refresh_token", "token")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                parseMaxAdzImportCsv("email,$secret\nowner@example.test,synthetic-secret")
            }
            assertTrue(error.message.orEmpty().contains("Jangan unggah"))
        }
    }

    @Test fun emptyMalformedAndOversizedManifestsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("") }
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,credits") }
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,credits\n\"owner@example.test,3") }
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("email,credits\n\"owner@example.test\"x,3") }
        val valid = (1..200).joinToString("\n", prefix = "email,credits\n") { "owner+$it@example.test,300" }
        assertEquals(200, parseMaxAdzImportCsv(valid).size)
        assertThrows(IllegalArgumentException::class.java) { parseMaxAdzImportCsv("$valid\nowner+201@example.test,300") }
    }

    @Test fun sourceMustBeInManifestAndSelectionIsCaseInsensitive() {
        val rows = parseMaxAdzImportCsv("email,credits\nowner@example.test,1\nnew@example.test,2")
        val sources = listOf(MaxAdzImportSource(5, "Lain", "other@example.test"), MaxAdzImportSource(8, "Sumber", "OWNER@example.test"))
        assertEquals(listOf(sources[1]), matchingMaxAdzImportSources(rows, sources))
        assertEquals(8L, autoMaxAdzImportSource(rows, sources) ?: -1L)
        assertEquals(null, autoMaxAdzImportSource(rows, listOf(sources[0])))
        assertEquals(null, autoMaxAdzImportSource(rows, sources + MaxAdzImportSource(9, "Kedua", "new@example.test")))
    }

    @Test fun requestRowsContainOnlyEmailAndReportedCredits() {
        val json = maxAdzImportRowsJson(listOf(MaxAdzImportRow("owner@example.test", 300)))
        val row = json.getJSONObject(0)
        assertEquals(setOf("email", "reported_credits"), row.keys().asSequence().toSet())
        assertEquals(300L, row.getLong("reported_credits"))
    }

    @Test fun sourceAndStatusParsersRejectInvalidResponsesAndDoNotExposeSecrets() {
        assertTrue(parseMaxAdzImportSources(JSONArray()).isEmpty())
        assertThrows(IllegalStateException::class.java) { parseMaxAdzImportSources(JSONObject()) }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzImportSources(JSONArray().put(JSONObject().put("id", 0).put("email", "invalid"))) }
        assertThrows(IllegalStateException::class.java) { parseMaxAdzImportStatus(JSONObject()) }
        val sources = parseMaxAdzImportSources(JSONArray().put(JSONObject().put("id", 8).put("email", "owner@example.test").put("label", "Sumber").put("password", "synthetic-secret")))
        assertEquals(MaxAdzImportSource(8, "Sumber", "owner@example.test"), sources.single())
        assertFalse(sources.single().toString().contains("synthetic-secret"))
        val status = parseMaxAdzImportStatus(JSONObject().put("job_id", "fixture-job").put("state", "running").put("total", 2).put("imported", 1).put("verified_credits", 300).put("already_staged", true))
        assertTrue(status.running)
        assertTrue(status.alreadyStaged)
        assertEquals(300L, status.verifiedCredits)
    }

    @Test fun importErrorsAndHaltCodesAreActionableWithoutRetry() {
        assertTrue(maxAdzImportError("consent_required").contains("Centang"))
        assertTrue(maxAdzImportError("source_password_not_consistent").contains("sandi"))
        assertTrue(maxAdzImportLastCode("rate_limited").contains("tidak diulang"))
        assertTrue(maxAdzImportLastCode("challenge_required").contains("verifikasi"))
    }

    @Test fun fileReaderAcceptsUtf8AndRejectsOversizedFiles() {
        val file = File.createTempFile("maxadz-import-", ".csv")
        try {
            file.writeText("email,reported_credits\nowner@example.test,300", Charsets.UTF_8)
            val parsed = readMaxAdzImportFile(RuntimeEnvironment.getApplication(), Uri.fromFile(file))
            assertEquals(file.name, parsed.name)
            assertEquals(listOf(MaxAdzImportRow("owner@example.test", 300)), parsed.rows)
            file.writeBytes(ByteArray(MAXADZ_IMPORT_MAX_BYTES + 1))
            assertThrows(IllegalArgumentException::class.java) { readMaxAdzImportFile(RuntimeEnvironment.getApplication(), Uri.fromFile(file)) }
        } finally { file.delete() }
    }
}
