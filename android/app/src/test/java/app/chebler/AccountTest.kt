package app.chebler

import app.chebler.data.Account
import app.chebler.data.AccountApi
import app.chebler.data.AccountException
import app.chebler.data.AccountStore
import app.chebler.data.MemoryKeyValue
import app.chebler.data.emailError
import app.chebler.data.friendlyAuthError
import app.chebler.data.newPasswordError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AccountTest {
    @Test fun storeRoundTripsWithoutTokens() {
        val kv = MemoryKeyValue()
        val store = AccountStore(kv)
        assertNull(store.load())
        val a = Account("uid1", "a@example.com", null, "google.com")
        store.save(a)
        assertEquals(a, store.load())
        val saved = kv.get("account")!!
        assertTrue("no token persisted", !saved.contains("token", ignoreCase = true))
        store.clear()
        assertNull(store.load())
    }

    @Test fun corruptStoredAccountReadsAsSignedOut() {
        val kv = MemoryKeyValue().apply { put("account", "{not json") }
        assertNull(AccountStore(kv).load())
    }

    @Test fun firebaseErrorsBecomePlainMessages() {
        assertEquals("Email or password is incorrect.", friendlyAuthError("INVALID_LOGIN_CREDENTIALS"))
        assertEquals("An account with this email already exists. Sign in instead.", friendlyAuthError("EMAIL_EXISTS"))
        assertTrue(friendlyAuthError("WEAK_PASSWORD : Password should be at least 6 characters").startsWith("Choose a stronger password"))
        assertEquals("Too many attempts. Wait a few minutes and try again.", friendlyAuthError("TOO_MANY_ATTEMPTS_TRY_LATER"))
        assertEquals("Sign-in failed. Try again.", friendlyAuthError("SOMETHING_NEW"))
    }

    @Test fun validatesEmailAndNewPassword() {
        assertNull(emailError(" person@example.com "))
        assertNotNull(emailError("person@example"))
        assertNotNull(emailError("no at sign"))
        assertNotNull(newPasswordError("short1"))
        assertNotNull(newPasswordError("lettersonly"))
        assertNotNull(newPasswordError("123456789"))
        assertNull(newPasswordError("letters123"))
    }

    @Test fun unconfiguredBuildRefusesWithoutNetwork() = runTest {
        val api = AccountApi("")
        assertTrue(!api.configured)
        try {
            api.signIn("a@example.com", "x"); fail("expected refusal")
        } catch (e: AccountException) {
            assertEquals("Sign-in is not configured in this build.", e.message)
        }
    }
}
