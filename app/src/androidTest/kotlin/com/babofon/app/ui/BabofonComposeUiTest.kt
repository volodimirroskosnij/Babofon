package com.babofon.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.babofon.app.R
import com.babofon.app.core.designsystem.WhatsNewDialog
import com.babofon.app.data.updates.GitHubReleaseInfo
import com.babofon.app.feature.incall.IncomingCallButtonsOverlay
import com.babofon.app.feature.settings.GitHubReleaseUpdateDialog
import com.babofon.app.feature.settings.SettingsUpdateUiState
import com.babofon.app.ui.editor.IncomingCallButtonId
import com.babofon.app.ui.editor.IncomingCallLayoutConfig
import com.babofon.app.ui.editor.IncomingCallLayoutPreset
import com.babofon.app.ui.theme.BabofonTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BabofonComposeUiTest {

  @get:Rule
  val composeRule = createComposeRule()

  private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

  @Test
  fun whatsNewDialog_scrollsLongNotesAndDismisses() {
    var dismissed = false
    val longNotes = (1..18).joinToString("\n") { "• Update point number $it with concise summary" }

    composeRule.setContent {
      BabofonTheme {
        WhatsNewDialog(
          title = "What's new in v0.5.0",
          summary = longNotes,
          onDismiss = { dismissed = true },
        )
      }
    }

    composeRule.onNodeWithText("What's new in v0.5.0").assertIsDisplayed()
    composeRule.onNodeWithText("• Update point number 18 with concise summary")
      .performScrollTo()
      .assertIsDisplayed()
    composeRule.onNodeWithText(ctx.getString(R.string.whats_new_ok)).performClick()
    assertTrue(dismissed)
  }

  @Test
  fun incomingCallButtonsOverlay_defaultHasDeclineLeftAndAnswerRightAndTriggersActions() {
    var answered = 0
    var ignored = 0
    var declined = 0

    composeRule.setContent {
      BabofonTheme {
        IncomingCallButtonsOverlay(
          layout = IncomingCallLayoutConfig.Default,
          editable = false,
          onAnswer = { answered++ },
          onIgnore = { ignored++ },
          onDecline = { declined++ },
        )
      }
    }

    val declineNode = composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_decline))
    val ignoreNode = composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_ignore))
    val answerNode = composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_answer))

    val decX = declineNode.getUnclippedBoundsInRoot().left.value
    val ignX = ignoreNode.getUnclippedBoundsInRoot().left.value
    val ansX = answerNode.getUnclippedBoundsInRoot().left.value
    assertTrue("Expected Decline ($decX) < Ignore ($ignX) < Answer ($ansX)", decX < ignX && ignX < ansX)

    declineNode.performClick()
    ignoreNode.performClick()
    answerNode.performClick()
    assertEquals(1, declined)
    assertEquals(1, ignored)
    assertEquals(1, answered)
  }

  @Test
  fun incomingCallButtonsOverlay_answerLeftPresetAndHiddenIgnoreWork() {
    val custom = IncomingCallLayoutConfig.fromPreset(IncomingCallLayoutPreset.ANSWER_LEFT)
      .updateButton(IncomingCallButtonId.IGNORE) { it.copy(visible = false) }

    composeRule.setContent {
      BabofonTheme {
        IncomingCallButtonsOverlay(
          layout = custom,
          editable = false,
        )
      }
    }

    val answerX = composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_answer))
      .getUnclippedBoundsInRoot().left.value
    val declineX = composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_decline))
      .getUnclippedBoundsInRoot().left.value
    assertTrue("Expected Answer ($answerX) < Decline ($declineX)", answerX < declineX)
    composeRule.onNodeWithContentDescription(ctx.getString(R.string.call_action_ignore)).assertDoesNotExist()
  }

  @Test
  fun githubReleaseUpdateDialog_showsScrollableChangelogBeforeDownload() {
    val release = GitHubReleaseInfo(
      versionName = "0.5.0",
      changelog = "• Added Interface Editor\n• Added Diagnostics report\n• Improved flashlight blocking",
      apkDownloadUrl = "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.0/babofon-v0.5.0.apk",
      apkSizeBytes = 2_500_000L,
      sha256DownloadUrl = "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.0/babofon-v0.5.0.apk.sha256",
      apkAssetName = "babofon-v0.5.0.apk",
    )

    composeRule.setContent {
      BabofonTheme {
        GitHubReleaseUpdateDialog(
          release = release,
          updateState = SettingsUpdateUiState(availableRelease = release),
          pendingInstallPromptNote = false,
          onDownload = {},
          onInstall = {},
          onDismiss = {},
        )
      }
    }

    composeRule.onNodeWithText("• Added Interface Editor").assertIsDisplayed()
    composeRule.onNodeWithText("• Improved flashlight blocking").assertIsDisplayed()
  }
}
