package com.babofon.app.navigation

import android.net.Uri

sealed class AppRoute(val route: String) {
  object Onboarding : AppRoute("onboarding")
  object MainTabs : AppRoute("main_tabs")
  object Settings : AppRoute("settings")
  object Customization : AppRoute("customization")
  object InterfaceEditor : AppRoute("interface_editor")
  object IncomingCallEditor : AppRoute("incoming_call_editor")
  object Blocklist : AppRoute("blocklist")
  object Backup : AppRoute("backup")

  object ContactDetail : AppRoute("contact_detail/{contactId}") {
    fun createRoute(contactId: Long): String = "contact_detail/$contactId"
  }

  object ContactCreate : AppRoute("contact_create?phone={phone}") {
    fun createRoute(phone: String = ""): String =
      if (phone.isBlank()) "contact_create" else "contact_create?phone=${Uri.encode(phone)}"
  }

  object ContactEdit : AppRoute("contact_edit/{contactId}") {
    fun createRoute(contactId: Long): String = "contact_edit/$contactId"
  }

  object NewMessage : AppRoute("new_message?body={body}") {
    fun createRoute(body: String = ""): String =
      if (body.isBlank()) "new_message" else "new_message?body=${Uri.encode(body)}"
  }

  object SmsThread : AppRoute("sms_thread?threadId={threadId}&address={address}&body={body}&confirmed={confirmed}") {
    fun createRoute(
      threadId: Long = -1L,
      address: String = "",
      body: String = "",
      confirmed: Boolean = false,
    ): String =
      "sms_thread?threadId=$threadId&address=${Uri.encode(address)}&body=${Uri.encode(body)}&confirmed=$confirmed"
  }
}

enum class MainTab {
  PHONE,
  CONTACTS,
  MESSAGES,
}
