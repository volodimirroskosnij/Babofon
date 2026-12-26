package com.babofon.app.core.common

import android.content.Intent
import android.net.Uri

data class ParsedSmsIntent(
  val recipients: List<String>,
  val body: String,
)

object SmsIntentParser {

  fun isSmsScheme(scheme: String?): Boolean =
    scheme.equals("sms", ignoreCase = true) ||
      scheme.equals("smsto", ignoreCase = true) ||
      scheme.equals("mms", ignoreCase = true) ||
      scheme.equals("mmsto", ignoreCase = true)

  fun parseRecipientsFromSchemeSpecificPart(schemeSpecificPart: String?): List<String> {
    val rawRecipients = schemeSpecificPart
      ?.substringBefore('?')
      ?.trim()
      ?.removePrefix("//")
      ?.trim()
      .orEmpty()
    return rawRecipients.split(',', ';')
      .map { it.trim() }
      .filter { it.isNotEmpty() }
  }

  fun parse(intent: Intent?): ParsedSmsIntent? {
    if (intent == null) return null
    val uri = intent.data
    if (uri == null || !isSmsScheme(uri.scheme)) return null

    val recipients = parseRecipientsFromSchemeSpecificPart(uri.schemeSpecificPart)

    val uriBody = extractQueryBody(uri)
    val body = intent.getStringExtra("sms_body")
      ?: intent.getStringExtra(Intent.EXTRA_TEXT)
      ?: uriBody
      ?: ""

    return ParsedSmsIntent(
      recipients = recipients,
      body = body.trim(),
    )
  }

  private fun extractQueryBody(uri: Uri): String? = runCatching {
    if (uri.isHierarchical) {
      uri.getQueryParameter("body")
    } else {
      val rawQuery = uri.encodedSchemeSpecificPart?.substringAfter('?', "").orEmpty()
      if (rawQuery.isNotEmpty()) {
        Uri.parse("https://dummy.local?$rawQuery").getQueryParameter("body")
      } else {
        null
      }
    }
  }.getOrNull()
}
