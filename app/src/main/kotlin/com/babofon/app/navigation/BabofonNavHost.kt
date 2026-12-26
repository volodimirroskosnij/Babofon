package com.babofon.app.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.babofon.app.ExternalSmsLaunch
import com.babofon.app.R
import com.babofon.app.core.designsystem.ActiveCallBanner
import com.babofon.app.core.designsystem.AutoFitNavLabel
import com.babofon.app.core.designsystem.SimPickerDialog
import com.babofon.app.core.designsystem.SmsComposeWarningDialog
import com.babofon.app.core.designsystem.WhatsNewDialog
import com.babofon.app.feature.blocklist.BlocklistScreen
import com.babofon.app.feature.contacts.ContactDetailScreen
import com.babofon.app.feature.contacts.ContactEditScreen
import com.babofon.app.feature.contacts.ContactsScreen
import com.babofon.app.feature.messages.MessagesScreen
import com.babofon.app.feature.messages.NewMessageScreen
import com.babofon.app.feature.messages.SmsThreadScreen
import com.babofon.app.feature.onboarding.OnboardingScreen
import com.babofon.app.feature.phone.PhoneScreen
import com.babofon.app.feature.settings.BackupScreen
import com.babofon.app.feature.settings.CustomizationScreen
import com.babofon.app.feature.settings.IncomingCallEditorScreen
import com.babofon.app.feature.settings.InterfaceEditorHubScreen
import com.babofon.app.feature.settings.SettingsScreen
import kotlinx.coroutines.launch

@Composable
fun BabofonNavHost(
  startAtOnboarding: Boolean,
  initialTab: MainTab = MainTab.PHONE,
  externalTab: MainTab? = null,
  onExternalTabConsumed: () -> Unit = {},
  externalDialNumber: String? = null,
  onExternalDialConsumed: () -> Unit = {},
  externalSmsLaunch: ExternalSmsLaunch? = null,
  onExternalSmsConsumed: () -> Unit = {},
  mainAppViewModel: MainAppViewModel = hiltViewModel(),
) {
  val navController = rememberNavController()
  val startDestination = if (startAtOnboarding) AppRoute.Onboarding.route else AppRoute.MainTabs.route
  var isOnboardingDone by rememberSaveable { mutableStateOf(!startAtOnboarding) }

  val callUiState by mainAppViewModel.callUiState.collectAsStateWithLifecycle()
  val pendingSimSelection by mainAppViewModel.pendingSimSelection.collectAsStateWithLifecycle()
  val smsComposeWarningEnabled by mainAppViewModel.smsComposeWarningEnabled.collectAsStateWithLifecycle()
  val whatsNew by mainAppViewModel.whatsNew.collectAsStateWithLifecycle()
  var showNewMessageWarning by rememberSaveable { mutableStateOf(false) }
  var pendingNewMessageBody by rememberSaveable { mutableStateOf("") }
  val fallbackWhatsNew = stringResource(R.string.app_whats_new_fallback)
  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  LaunchedEffect(startAtOnboarding) {
    if (startAtOnboarding) {
      isOnboardingDone = false
      if (navController.currentDestination?.route != AppRoute.Onboarding.route) {
        navController.navigate(AppRoute.Onboarding.route) {
          popUpTo(0) { inclusive = true }
          launchSingleTop = true
        }
      }
    }
  }

  LaunchedEffect(isOnboardingDone) {
    if (isOnboardingDone) {
      mainAppViewModel.checkAppUpdateChangelog(
        fallbackSummary = fallbackWhatsNew,
      )
    }
  }

  val safePopBackStack: () -> Unit = {
    if (navController.previousBackStackEntry != null) {
      navController.popBackStack()
    }
  }

  LaunchedEffect(mainAppViewModel) {
    mainAppViewModel.uiMessages.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  LaunchedEffect(externalTab, isOnboardingDone) {
    if (isOnboardingDone && externalTab != null) {
      navController.popBackStack(AppRoute.MainTabs.route, inclusive = false)
    }
  }

  LaunchedEffect(externalDialNumber, isOnboardingDone) {
    if (isOnboardingDone && externalDialNumber != null) {
      navController.popBackStack(AppRoute.MainTabs.route, inclusive = false)
    }
  }

  LaunchedEffect(externalSmsLaunch, isOnboardingDone) {
    val sms = externalSmsLaunch
    if (isOnboardingDone && sms != null) {
      if (sms.threadId <= 0L && sms.address.isBlank()) {
        if (smsComposeWarningEnabled) {
          pendingNewMessageBody = sms.body
          showNewMessageWarning = true
        } else {
          navController.navigate(AppRoute.NewMessage.createRoute(sms.body)) {
            launchSingleTop = true
          }
        }
      } else {
        navController.navigate(
          AppRoute.SmsThread.createRoute(
            threadId = sms.threadId,
            address = sms.address,
            body = sms.body,
          ),
        ) {
          launchSingleTop = true
        }
      }
      onExternalSmsConsumed()
    }
  }

  Column(modifier = Modifier.fillMaxSize()) {
    val activeCall = callUiState.primaryCall
    val showBanner = callUiState.hasActiveOrOngoingCall && activeCall != null
    if (showBanner) {
      ActiveCallBanner(
        callerTitle = activeCall!!.displayName,
        onClick = mainAppViewModel::returnToActiveCall,
      )
    }

    NavHost(
      navController = navController,
      startDestination = startDestination,
      modifier = Modifier
        .weight(1f)
        .fillMaxSize()
        .let { if (showBanner) it.consumeWindowInsets(WindowInsets.statusBars) else it },
    ) {
      composable(AppRoute.Onboarding.route) {
        OnboardingScreen(
          onPermissionsReady = {
            isOnboardingDone = true
            navController.navigate(AppRoute.MainTabs.route) {
              popUpTo(AppRoute.Onboarding.route) { inclusive = true }
            }
          },
        )
      }

      composable(AppRoute.MainTabs.route) {
        MainTabsShell(
          initialTab = initialTab,
          externalTab = externalTab,
          onExternalTabConsumed = onExternalTabConsumed,
          prefilledDialNumber = externalDialNumber,
          onPrefilledDialConsumed = onExternalDialConsumed,
          snackbarHostState = snackbarHostState,
          onDialNumber = { number, simSlot -> mainAppViewModel.placeCall(number, simSlot) },
          onSettingsClick = { navController.navigate(AppRoute.Settings.route) },
          onContactClick = { contactId -> navController.navigate(AppRoute.ContactDetail.createRoute(contactId)) },
          onAddContactClick = { prefillPhone ->
            navController.navigate(AppRoute.ContactCreate.createRoute(prefillPhone))
          },
          onOpenSmsThread = { threadId, address ->
            navController.navigate(AppRoute.SmsThread.createRoute(threadId = threadId, address = address))
          },
          onNewMessageClick = {
            if (smsComposeWarningEnabled) {
              pendingNewMessageBody = ""
              showNewMessageWarning = true
            } else {
              navController.navigate(AppRoute.NewMessage.createRoute())
            }
          },
        )
      }

      composable(
        route = AppRoute.ContactDetail.route,
        arguments = listOf(navArgument("contactId") { type = NavType.LongType }),
      ) {
        ContactDetailScreen(
          onBackClick = safePopBackStack,
          onEditClick = { contactId -> navController.navigate(AppRoute.ContactEdit.createRoute(contactId)) },
          onCallNumber = { number -> mainAppViewModel.placeCall(number, null) },
          onSmsNumber = { number ->
            navController.navigate(AppRoute.SmsThread.createRoute(threadId = -1L, address = number))
          },
          onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
          snackbarHostState = snackbarHostState,
        )
      }

      composable(
        route = AppRoute.ContactCreate.route,
        arguments = listOf(
          navArgument("phone") {
            type = NavType.StringType
            defaultValue = ""
            nullable = true
          },
        ),
      ) {
        ContactEditScreen(
          onBackClick = safePopBackStack,
          onSaved = safePopBackStack,
        )
      }

      composable(
        route = AppRoute.ContactEdit.route,
        arguments = listOf(navArgument("contactId") { type = NavType.LongType }),
      ) {
        ContactEditScreen(
          onBackClick = safePopBackStack,
          onSaved = safePopBackStack,
        )
      }

      composable(
        route = AppRoute.NewMessage.route,
        arguments = listOf(
          navArgument("body") {
            type = NavType.StringType
            defaultValue = ""
            nullable = true
          },
        ),
      ) { backStackEntry ->
        val prefillBody = backStackEntry.arguments?.getString("body").orEmpty()
        NewMessageScreen(
          onBackClick = safePopBackStack,
          onSelectAddress = { address ->
            navController.navigate(
              AppRoute.SmsThread.createRoute(
                threadId = -1L,
                address = address,
                body = prefillBody,
                confirmed = true,
              ),
            ) {
              popUpTo(AppRoute.NewMessage.route) { inclusive = true }
            }
          },
        )
      }

      composable(
        route = AppRoute.SmsThread.route,
        arguments = listOf(
          navArgument("threadId") {
            type = NavType.LongType
            defaultValue = -1L
          },
          navArgument("address") {
            type = NavType.StringType
            defaultValue = ""
            nullable = true
          },
          navArgument("body") {
            type = NavType.StringType
            defaultValue = ""
            nullable = true
          },
          navArgument("confirmed") {
            type = NavType.BoolType
            defaultValue = false
          },
        ),
      ) { backStackEntry ->
        val args = backStackEntry.arguments
        SmsThreadScreen(
          onBackClick = safePopBackStack,
          onDialNumber = { number -> mainAppViewModel.placeCall(number, null) },
          onOpenContact = { contactId -> navController.navigate(AppRoute.ContactDetail.createRoute(contactId)) },
          onSaveContact = { number -> navController.navigate(AppRoute.ContactCreate.createRoute(number)) },
          routeThreadId = args?.getLong("threadId") ?: -1L,
          routeAddress = args?.getString("address").orEmpty(),
          routeBody = args?.getString("body").orEmpty(),
          routeConfirmed = args?.getBoolean("confirmed") ?: false,
          onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
          snackbarHostState = snackbarHostState,
        )
      }

      composable(AppRoute.Settings.route) {
        SettingsScreen(
          onBackClick = safePopBackStack,
          onOpenCustomization = { navController.navigate(AppRoute.Customization.route) },
          onOpenInterfaceEditor = { navController.navigate(AppRoute.InterfaceEditor.route) },
          onOpenBlocklist = { navController.navigate(AppRoute.Blocklist.route) },
          onOpenBackup = { navController.navigate(AppRoute.Backup.route) },
        )
      }

      composable(AppRoute.Customization.route) {
        CustomizationScreen(onBackClick = safePopBackStack)
      }

      composable(AppRoute.InterfaceEditor.route) {
        InterfaceEditorHubScreen(
          onBackClick = safePopBackStack,
          onOpenIncomingCallEditor = { navController.navigate(AppRoute.IncomingCallEditor.route) },
        )
      }

      composable(AppRoute.IncomingCallEditor.route) {
        IncomingCallEditorScreen(onBackClick = safePopBackStack)
      }

      composable(AppRoute.Blocklist.route) {
        BlocklistScreen(onBackClick = safePopBackStack)
      }

      composable(AppRoute.Backup.route) {
        BackupScreen(onBackClick = safePopBackStack)
      }
    }
  }

  pendingSimSelection?.let { selection ->
    SimPickerDialog(
      sims = selection.sims,
      onSelect = mainAppViewModel::confirmSimSelection,
      onDismiss = mainAppViewModel::dismissSimSelection,
    )
  }

  if (showNewMessageWarning) {
    SmsComposeWarningDialog(
      onConfirm = {
        val bodyToForward = pendingNewMessageBody
        pendingNewMessageBody = ""
        showNewMessageWarning = false
        navController.navigate(AppRoute.NewMessage.createRoute(bodyToForward))
      },
      onDismiss = {
        pendingNewMessageBody = ""
        showNewMessageWarning = false
      },
    )
  }

  val appWhatsNew = whatsNew
  if (appWhatsNew != null && isOnboardingDone) {
    WhatsNewDialog(
      title = stringResource(R.string.app_whats_new_title, appWhatsNew.versionName),
      summary = appWhatsNew.summary,
      onDismiss = mainAppViewModel::dismissWhatsNew,
    )
  }
}

@Composable
private fun MainTabsShell(
  initialTab: MainTab,
  externalTab: MainTab?,
  onExternalTabConsumed: () -> Unit,
  prefilledDialNumber: String?,
  onPrefilledDialConsumed: () -> Unit,
  snackbarHostState: SnackbarHostState,
  onDialNumber: (String, Int?) -> Unit,
  onSettingsClick: () -> Unit,
  onContactClick: (Long) -> Unit,
  onAddContactClick: (String) -> Unit,
  onOpenSmsThread: (Long, String) -> Unit,
  onNewMessageClick: () -> Unit,
) {
  var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
  val saveableStateHolder = rememberSaveableStateHolder()
  val scope = rememberCoroutineScope()

  LaunchedEffect(externalTab) {
    if (externalTab != null) {
      selectedTab = externalTab
      onExternalTabConsumed()
    }
  }

  LaunchedEffect(prefilledDialNumber) {
    if (prefilledDialNumber != null) {
      selectedTab = MainTab.PHONE
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    bottomBar = {
      NavigationBar {
        NavigationBarItem(
          selected = selectedTab == MainTab.PHONE,
          onClick = { selectedTab = MainTab.PHONE },
          icon = {
            Icon(
              painter = painterResource(
                if (selectedTab == MainTab.PHONE) R.drawable.ic_call else R.drawable.ic_phone_outlined,
              ),
              contentDescription = null,
            )
          },
          label = { AutoFitNavLabel(stringResource(R.string.nav_phone)) },
        )
        NavigationBarItem(
          selected = selectedTab == MainTab.CONTACTS,
          onClick = { selectedTab = MainTab.CONTACTS },
          icon = {
            Icon(
              painter = painterResource(
                if (selectedTab == MainTab.CONTACTS) R.drawable.ic_people else R.drawable.ic_people_outlined,
              ),
              contentDescription = null,
            )
          },
          label = { AutoFitNavLabel(stringResource(R.string.nav_contacts)) },
        )
        NavigationBarItem(
          selected = selectedTab == MainTab.MESSAGES,
          onClick = { selectedTab = MainTab.MESSAGES },
          icon = {
            Icon(
              painter = painterResource(
                if (selectedTab == MainTab.MESSAGES) R.drawable.ic_chat_bubble else R.drawable.ic_chat_bubble_outline,
              ),
              contentDescription = null,
            )
          },
          label = { AutoFitNavLabel(stringResource(R.string.nav_messages)) },
        )
      }
    },
  ) { innerPadding ->
    val contentModifier = Modifier
      .fillMaxSize()
      .padding(innerPadding)

    saveableStateHolder.SaveableStateProvider(selectedTab) {
      when (selectedTab) {
        MainTab.PHONE -> PhoneScreen(
          onSettingsClick = onSettingsClick,
          onDialNumber = onDialNumber,
          onOpenSms = { number -> onOpenSmsThread(-1L, number) },
          onOpenContact = onContactClick,
          onSaveContact = { number -> onAddContactClick(number) },
          onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
          prefilledDialNumber = prefilledDialNumber,
          onPrefilledConsumed = onPrefilledDialConsumed,
          modifier = contentModifier,
        )
        MainTab.CONTACTS -> ContactsScreen(
          onSettingsClick = onSettingsClick,
          onContactClick = onContactClick,
          onCallNumber = { number -> onDialNumber(number, null) },
          onSmsNumber = { number -> onOpenSmsThread(-1L, number) },
          onAddContactClick = { onAddContactClick("") },
          onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
          modifier = contentModifier,
        )
        MainTab.MESSAGES -> MessagesScreen(
          onSettingsClick = onSettingsClick,
          onOpenThread = onOpenSmsThread,
          onDialNumber = { number -> onDialNumber(number, null) },
          onNewMessageClick = onNewMessageClick,
          onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
          modifier = contentModifier,
        )
      }
    }
  }
}
