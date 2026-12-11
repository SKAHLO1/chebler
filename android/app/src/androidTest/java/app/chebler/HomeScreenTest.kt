package app.chebler

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.chebler.ui.CheblerTheme
import app.chebler.ui.HomeActions
import app.chebler.ui.HomeContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule val rule = createComposeRule()

    private var signedIn: Pair<String, String>? = null
    private var created: Pair<String, String>? = null
    private var google = 0
    private var playing: Boolean? = null

    private fun show(googleAvailable: Boolean = true, error: String? = null) = rule.setContent {
        CheblerTheme {
            HomeContent("devnet", busy = false, error = error, actions = HomeActions(
                googleAvailable = googleAvailable,
                onGoogle = { google++ },
                onSignIn = { e, p -> signedIn = e to p },
                onCreate = { e, p -> created = e to p },
                onReset = { true },
            ), background = { p -> playing = p; Box(Modifier.fillMaxSize().background(Color.DarkGray)) })
        }
    }

    private fun openEmail() = rule.onNodeWithText("Continue with email").performScrollTo().performClick()

    @Test fun offersGoogleAndEmail() {
        show()
        rule.onNodeWithText("Continue with Google").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, google)
        openEmail()
        rule.onNodeWithText("Email").assertIsDisplayed()
        rule.onNodeWithContentDescription("Show password").assertIsDisplayed()
    }

    @Test fun hidesGoogleWhenNotConfigured() {
        show(googleAvailable = false)
        assertEquals(0, rule.onAllNodesWithText("Continue with Google").fetchSemanticsNodes().size)
    }

    @Test fun validatesBeforeSigningIn() {
        show()
        openEmail()
        rule.onNodeWithText("Email").performTextInput("not-an-email")
        clickSubmit("Sign in")
        rule.onNodeWithText("Enter a valid email address.").assertIsDisplayed()
        assertNull(signedIn)
    }

    @Test fun createAccountChecksPasswordStrength() {
        show()
        openEmail()
        rule.onAllNodesWithText("Create account").onFirst().performClick()
        rule.onNodeWithText("Email").performTextInput("person@example.com")
        rule.onNodeWithText("Password").performTextInput("short")
        clickSubmit("Create account")
        rule.onNodeWithText("Use at least 8 characters.").assertIsDisplayed()
        assertNull(created)
    }

    @Test fun showsServerErrorsAsText() {
        show(error = "Email or password is incorrect.")
        rule.onNodeWithText("Error: Email or password is incorrect.").performScrollTo().assertIsDisplayed()
    }

    /** Moving background has a labelled pause control (WCAG 2.2.2). */
    @Test fun backgroundAnimationCanBePaused() {
        show()
        assertEquals(true, playing)
        rule.onNodeWithContentDescription("Pause background animation").performClick()
        rule.waitForIdle()
        assertEquals(false, playing)
        rule.onNodeWithContentDescription("Play background animation").assertIsDisplayed()
    }

    /** The submit button is the last "Sign in"/"Create account" node, after the mode switch. */
    private fun clickSubmit(text: String) {
        val nodes = rule.onAllNodesWithText(text)
        val count = nodes.fetchSemanticsNodes().size
        nodes[count - 1].performScrollTo().performClick()
    }
}
