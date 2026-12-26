package com.babofon.app.core.common

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.babofon.app.navigation.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidUriAndRouteTest {

  @Test
  fun smsIntentParser_parsesOpaqueHierarchicalQueryAndExtraPriorities() {
    assertNull(SmsIntentParser.parse(null))
    assertNull(SmsIntentParser.parse(Intent(Intent.ACTION_VIEW, Uri.parse("tel:+380671234567"))))
    assertNull(SmsIntentParser.parse(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))))

    // Standard opaque smsto URI with multiple recipients & encoded body
    val opaque = Intent(
      Intent.ACTION_SENDTO,
      Uri.parse("smsto:+380671234567,+380501112233?body=%D0%9F%D1%80%D0%B8%D0%B2%D1%96%D1%82%20%D1%81%D0%B2%D1%96%D1%82"),
    )
    val parsedOpaque = SmsIntentParser.parse(opaque)
    assertNotNull(parsedOpaque)
    assertEquals(listOf("+380671234567", "+380501112233"), parsedOpaque!!.recipients)
    assertEquals("Привіт світ", parsedOpaque.body)

    // Regression test for Bug C4: hierarchical sms:// URI must NOT leave "//" in recipient
    val hierarchical = Intent(Intent.ACTION_VIEW, Uri.parse("sms://+380671234567?body=Hello%20there"))
    val parsedHierarchical = SmsIntentParser.parse(hierarchical)
    assertNotNull(parsedHierarchical)
    assertEquals(listOf("+380671234567"), parsedHierarchical!!.recipients)
    assertEquals("Hello there", parsedHierarchical.body)

    // sms_body extra takes precedence over EXTRA_TEXT and URI query
    val withExtras = Intent(Intent.ACTION_SENDTO, Uri.parse("sms:+380671234567?body=FromUri")).apply {
      putExtra(Intent.EXTRA_TEXT, "FromExtraText")
      putExtra("sms_body", "  FromSmsBody  ")
    }
    assertEquals("FromSmsBody", SmsIntentParser.parse(withExtras)?.body)

    val withExtraTextOnly = Intent(Intent.ACTION_SENDTO, Uri.parse("mms:0671234567?body=FromUri")).apply {
      putExtra(Intent.EXTRA_TEXT, "FromExtraText")
    }
    assertEquals("FromExtraText", SmsIntentParser.parse(withExtraTextOnly)?.body)
  }

  @Test
  fun appRoutes_encodeSpecialCharactersCleanly() {
    assertEquals("contact_detail/42", AppRoute.ContactDetail.createRoute(42L))
    assertEquals("contact_edit/42", AppRoute.ContactEdit.createRoute(42L))
    assertEquals("contact_create", AppRoute.ContactCreate.createRoute(""))
    assertEquals("contact_create", AppRoute.ContactCreate.createRoute("   "))
    val createPhone = AppRoute.ContactCreate.createRoute("+380 67 123")
    assertTrue(createPhone.startsWith("contact_create?phone="))
    assertEquals("+380 67 123", Uri.decode(createPhone.substringAfter("phone=")))

    assertEquals("new_message", AppRoute.NewMessage.createRoute(""))
    val newMsg = AppRoute.NewMessage.createRoute("Привіт & тест?")
    assertEquals("Привіт & тест?", Uri.decode(newMsg.substringAfter("body=")))

    val threadRoute = AppRoute.SmsThread.createRoute(
      threadId = 7L,
      address = "+380671234567",
      body = "a=1&b=2",
      confirmed = true,
    )
    assertTrue(threadRoute.contains("threadId=7"))
    assertTrue(threadRoute.contains("confirmed=true"))
    val parsedUri = Uri.parse("app://babofon/$threadRoute")
    assertEquals("7", parsedUri.getQueryParameter("threadId"))
    assertEquals("+380671234567", parsedUri.getQueryParameter("address"))
    assertEquals("a=1&b=2", parsedUri.getQueryParameter("body"))
    assertEquals("true", parsedUri.getQueryParameter("confirmed"))
  }
}
