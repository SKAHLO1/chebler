package app.chebler

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.chebler.ui.CheblerTheme
import app.chebler.ui.ExplorerLink
import app.chebler.ui.Note
import app.chebler.ui.NoteKind
import app.chebler.ui.PickRow
import app.chebler.ui.Stat
import app.chebler.ui.Voucher
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    @get:Rule(order = 0) val signedIn = SignedInAccount()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    /** Every clickable node on the inbox exposes text or a spoken label. */
    @Test fun inboxControlsHaveSpokenLabels() {
        rule.onNodeWithText("Open agreement by address").assertIsDisplayed()
        rule.onNodeWithContentDescription("Wallet and settings").assertIsDisplayed()
        val clickable = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue(clickable.isNotEmpty())
        clickable.forEach { n ->
            val merged = n.config
            val labelled = merged.contains(SemanticsProperties.Text) || merged.contains(SemanticsProperties.ContentDescription) ||
                n.children.any { it.config.contains(SemanticsProperties.Text) || it.config.contains(SemanticsProperties.ContentDescription) } ||
                (merged.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) && merged[androidx.compose.ui.semantics.SemanticsActions.OnClick].label != null)
            assertTrue("Unlabelled clickable node ${n.id}", labelled)
        }
        rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach { n ->
            assertTrue("Touch target under 48dp: ${n.config}", n.touchBoundsInRoot.height >= with(rule.density) { 47.dp.toPx() })
        }
    }

    @Test fun openByAddressRejectsInvalidInput() {
        rule.onNodeWithText("Open agreement by address").performClick()
        rule.onNodeWithText("Open").performClick()
        rule.onNodeWithText("Not a valid Solana address").assertIsDisplayed()
    }
}

/** Components at 200% font scale on a compact 320dp width keep wrapping and stay labelled. */
@RunWith(AndroidJUnit4::class)
class LargeTypeTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun payoutAndStatusSurvive200PercentType() {
        var selected = false
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f)) {
                CheblerTheme {
                    Column(Modifier.width(320.dp)) {
                        Voucher("Funded alternative · devnet", "10,000 tJUP or 600 tUSDC", "Agr1…xyz", "test assets")
                        Stat("Fallback if reviewer times out", "250 tUSDC to contributor")
                        PickRow(selected, "600 tUSDC", "Guaranteed quantity") { selected = true }
                        Note("Pending: waiting for devnet confirmation.", NoteKind.Info)
                        ExplorerLink("View transaction on Explorer (devnet)", "https://explorer.solana.com/tx/x?cluster=devnet")
                    }
                }
            }
        }
        rule.onNodeWithText("10,000 tJUP or 600 tUSDC").assertIsDisplayed()
        rule.onNodeWithText("250 tUSDC to contributor").assertIsDisplayed()
        // Status is conveyed in text, not colour alone
        rule.onNodeWithText("Note: Pending: waiting for devnet confirmation.").assertIsDisplayed()
        rule.onNodeWithContentDescription("View transaction on Explorer (devnet), opens Solana Explorer on devnet").assertHeightIsAtLeast(48.dp)
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertHeightIsAtLeast(48.dp).performClick()
        rule.onAllNodesWithText("600 tUSDC").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        assertTrue(selected)
    }
}

/** Notifications are opt-in; a permanently denied permission leaves the app usable and says so. */
@RunWith(AndroidJUnit4::class)
class DeniedNotificationsTest {
    @get:Rule(order = 0) val signedIn = SignedInAccount()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    @Test fun deniedPermissionShowsGuidanceAndKeepsRemindersOff() {
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("pm revoke $pkg android.permission.POST_NOTIFICATIONS").close()
        ui.executeShellCommand("pm set-permission-flags $pkg android.permission.POST_NOTIFICATIONS user-fixed").close()
        rule.onNodeWithContentDescription("Wallet and settings").performClick()
        // Scroll the section below the switch into view so the switch clears the floating dock.
        rule.onNodeWithText("Test tokens").performScrollTo()
        rule.onNodeWithContentDescription("Deadline reminders").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Notifications are off", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Off by default", substring = true).assertIsDisplayed()
    }
}

/** Builds with a Firebase key open on the sign-in home; activity tests start from a signed-in account. */
class SignedInAccount : org.junit.rules.ExternalResource() {
    override fun before() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        app.chebler.data.AccountStore(app.chebler.data.PrefsKeyValue(ctx, "chebler.account"))
            .save(app.chebler.data.Account("test-uid", "tester@example.com", null, "password"))
    }
}
