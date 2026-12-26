package com.babofon.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.babofon.app.core.designsystem.SmsComposeWarningDialog
import com.babofon.app.core.designsystem.WhatsNewDialog
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountFilterCodec
import com.babofon.app.data.contacts.ContactAccountOption
import com.babofon.app.data.updates.GitHubReleaseInfo
import com.babofon.app.feature.incall.IncomingCallButtonsOverlay
import com.babofon.app.feature.onboarding.LanguageQuickSwitcher
import com.babofon.app.feature.settings.ContactAccountsPickerDialog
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
          title = "What's new in v0.5.3",
          summary = longNotes,
          onDismiss = { dismissed = true },
        )
      }
    }

    composeRule.onNodeWithText("What's new in v0.5.3").assertIsDisplayed()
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
  fun incomingCallButtonsOverlay_togglesActionLabelsVisibility() {
    var showLabels by mutableStateOf(true)
    composeRule.setContent {
      BabofonTheme {
        IncomingCallButtonsOverlay(
          layout = IncomingCallLayoutConfig.Default.copy(showLabels = showLabels),
          editable = false,
        )
      }
    }

    composeRule.onNodeWithText(ctx.getString(R.string.call_action_answer)).assertIsDisplayed()
    composeRule.onNodeWithText(ctx.getString(R.string.call_action_decline)).assertIsDisplayed()
    composeRule.onNodeWithText(ctx.getString(R.string.call_action_ignore)).assertIsDisplayed()

    showLabels = false
    composeRule.waitForIdle()
    composeRule.onNodeWithText(ctx.getString(R.string.call_action_answer)).assertDoesNotExist()
    composeRule.onNodeWithText(ctx.getString(R.string.call_action_decline)).assertDoesNotExist()
  }

  @Test
  fun githubReleaseUpdateDialog_showsScrollableChangelogBeforeDownload() {
    val release = GitHubReleaseInfo(
      versionName = "0.5.3",
      changelog = "• Added Interface Editor\n• Added Diagnostics report\n• Improved flashlight blocking",
      apkDownloadUrl = "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.3/babofon-v0.5.3.apk",
      apkSizeBytes = 2_500_000L,
      sha256DownloadUrl = "https://github.com/volodimirroskosnij/Babofon/releases/download/v0.5.3/babofon-v0.5.3.apk.sha256",
      apkAssetName = "babofon-v0.5.3.apk",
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

  @Test
  fun contactAccountsPickerDialog_startsAtNoneAllowsMultiSelectAndSaves() {
    val options = listOf(
      ContactAccountOption("main@gmail.com", "com.google", contactCount = 15),
      ContactAccountOption("test@gmail.com", "com.google", contactCount = 4),
      ContactAccountOption(null, null, contactCount = 2),
    )
    var savedFilter: ContactAccountFilter? = null
    var dismissed = false

    composeRule.setContent {
      BabofonTheme {
        ContactAccountsPickerDialog(
          initialFilter = ContactAccountFilter.None,
          options = options,
          onSave = { savedFilter = it },
          onDismiss = { dismissed = true },
        )
      }
    }

    composeRule.onNodeWithText("main@gmail.com").performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.contact_account_device)).performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.contact_save)).performClick()

    val expected = ContactAccountFilter.selected(
      setOf(
        ContactAccountFilterCodec.keyOf("main@gmail.com", "com.google"),
        ContactAccountFilterCodec.LOCAL_KEY,
      ),
    )
    assertEquals(expected, savedFilter)
    assertTrue(dismissed)
  }

  @Test
  fun contactAccountsPickerDialog_allToggleAndUncheckTransitionsBetweenAllSelectedAndNone() {
    val options = listOf(
      ContactAccountOption("one@gmail.com", "com.google", contactCount = 10),
      ContactAccountOption("two@gmail.com", "com.google", contactCount = 5),
    )
    var savedFilter: ContactAccountFilter? = null

    composeRule.setContent {
      BabofonTheme {
        ContactAccountsPickerDialog(
          initialFilter = ContactAccountFilter.None,
          options = options,
          onSave = { savedFilter = it },
          onDismiss = {},
        )
      }
    }

    // Select All, then uncheck "two@gmail.com" -> leaves only "one@gmail.com"
    composeRule.onNodeWithText(ctx.getString(R.string.settings_contact_accounts_all)).performClick()
    composeRule.onNodeWithText("two@gmail.com").performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.contact_save)).performClick()

    assertEquals(
      ContactAccountFilter.selected(setOf(ContactAccountFilterCodec.keyOf("one@gmail.com", "com.google"))),
      savedFilter,
    )
  }

  @Test
  fun contactAccountsPickerDialog_loadingStateDoesNotFlashEmptyText() {
    // Regression test for Bug A6
    composeRule.setContent {
      BabofonTheme {
        ContactAccountsPickerDialog(
          initialFilter = ContactAccountFilter.None,
          options = emptyList(),
          isLoadingOptions = true,
          onSave = {},
          onDismiss = {},
        )
      }
    }

    composeRule.onNodeWithText(ctx.getString(R.string.settings_contact_accounts_empty)).assertDoesNotExist()
  }

  @Test
  fun smsComposeWarningDialog_confirmsAndDismisses() {
    var confirmed = 0
    var dismissed = 0

    composeRule.setContent {
      BabofonTheme {
        SmsComposeWarningDialog(
          onConfirm = { confirmed++ },
          onDismiss = { dismissed++ },
        )
      }
    }

    composeRule.onNodeWithText(ctx.getString(R.string.sms_warning_title)).assertIsDisplayed()
    composeRule.onNodeWithText(ctx.getString(R.string.sms_warning_continue)).performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.contact_cancel)).performClick()
    assertEquals(1, confirmed)
    assertEquals(1, dismissed)
  }

  @Test
  fun languageQuickSwitcher_selectsSystemUkAndEn() {
    val selections = mutableListOf<AppLanguage>()
    var active by mutableStateOf(AppLanguage.SYSTEM)

    composeRule.setContent {
      BabofonTheme {
        LanguageQuickSwitcher(
          selected = active,
          onSelect = {
            active = it
            selections.add(it)
          },
        )
      }
    }

    composeRule.onNodeWithText(ctx.getString(R.string.lang_short_uk)).performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.lang_short_en)).performClick()
    composeRule.onNodeWithText(ctx.getString(R.string.lang_short_system)).performClick()
    assertEquals(listOf(AppLanguage.UKRAINIAN, AppLanguage.ENGLISH, AppLanguage.SYSTEM), selections)
  }
}
