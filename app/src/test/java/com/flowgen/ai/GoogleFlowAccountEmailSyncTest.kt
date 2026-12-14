package com.flowgen.ai

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class GoogleFlowAccountEmailSyncTest {
    private val context get() = RuntimeEnvironment.getApplication<Application>()
    private val accountsFile get() = File(context.filesDir, GoogleFlowAccountStore.FILE_NAME)

    @Before fun seedAccounts() {
        accountsFile.writeText("""[
            {"slot":0,"email":"Jane Smithjane@gmail.com","credit":"50 credits"},
            {"slot":1,"email":"other@gmail.com","credit":"100 credits"}
        ]""")
    }

    @After fun cleanUp() {
        accountsFile.delete()
        context.getSharedPreferences("flowgen_machine_accounts", 0).edit().clear().commit()
    }

    @Test fun syncRepairsPreviouslyJoinedNameWithoutChangingSlotOrCredit() {
        GoogleFlowAccountStore.updateFromSync(context, 0, "jane@gmail.com", "")
        val accounts = GoogleFlowAccountStore.load(context).associateBy { it.slot }
        assertEquals(2, accounts.size)
        assertEquals("jane@gmail.com", accounts.getValue(0).email)
        assertEquals(50, accounts.getValue(0).creditNumber)
        assertEquals("other@gmail.com", accounts.getValue(1).email)
        assertEquals(100, accounts.getValue(1).creditNumber)
    }

    @Test fun unreadableEmailDoesNotEraseSavedIdentity() {
        GoogleFlowAccountStore.updateFromSync(context, 1, "", "75 credits")
        val account = GoogleFlowAccountStore.load(context).first { it.slot == 1 }
        assertEquals("other@gmail.com", account.email)
        assertEquals(75, account.creditNumber)
    }
}
