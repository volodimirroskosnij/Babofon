package com.babofon.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryAndSmsIntentTest {

  @Test
  fun escapeSqlLike_escapesBackslashPercentAndUnderscore() {
    assertEquals("", escapeSqlLike(""))
    assertEquals("Олена", escapeSqlLike("Олена"))
    assertEquals("100\\%", escapeSqlLike("100%"))
    assertEquals("user\\_name", escapeSqlLike("user_name"))
    assertEquals("C:\\\\dir", escapeSqlLike("C:\\dir"))
    assertEquals("a\\\\\\%\\_b", escapeSqlLike("a\\%_b"))
  }

  @Test
  fun smsIntentParser_isSmsSchemeHandlesAllCasesAndRejectsOtherSchemes() {
    assertTrue(SmsIntentParser.isSmsScheme("sms"))
    assertTrue(SmsIntentParser.isSmsScheme("SMS"))
    assertTrue(SmsIntentParser.isSmsScheme("smsto"))
    assertTrue(SmsIntentParser.isSmsScheme("SMSTO"))
    assertTrue(SmsIntentParser.isSmsScheme("mms"))
    assertTrue(SmsIntentParser.isSmsScheme("MMS"))
    assertTrue(SmsIntentParser.isSmsScheme("mmsto"))
    assertTrue(SmsIntentParser.isSmsScheme("MmStO"))

    assertFalse(SmsIntentParser.isSmsScheme("tel"))
    assertFalse(SmsIntentParser.isSmsScheme("http"))
    assertFalse(SmsIntentParser.isSmsScheme("https"))
    assertFalse(SmsIntentParser.isSmsScheme("mailto"))
    assertFalse(SmsIntentParser.isSmsScheme(""))
    assertFalse(SmsIntentParser.isSmsScheme(null))
  }

  @Test
  fun smsIntentParser_parseRecipientsHandlesOpaqueHierarchicalMultiAndBlankInputs() {
    assertEquals(listOf("+380671234567"), SmsIntentParser.parseRecipientsFromSchemeSpecificPart("+380671234567"))
    assertEquals(
      listOf("+380671234567"),
      SmsIntentParser.parseRecipientsFromSchemeSpecificPart("+380671234567?body=Hello"),
    )
    // Regression test for Bug C4: hierarchical sms://+380... strips leading "//"
    assertEquals(
      listOf("+380671234567"),
      SmsIntentParser.parseRecipientsFromSchemeSpecificPart("//+380671234567?body=Hi"),
    )
    assertEquals(
      listOf("+380671234567", "+380501112233", "0991234567"),
      SmsIntentParser.parseRecipientsFromSchemeSpecificPart(" +380671234567 , +380501112233 ; 0991234567 ?body=test"),
    )
    assertEquals(emptyList<String>(), SmsIntentParser.parseRecipientsFromSchemeSpecificPart(null))
    assertEquals(emptyList<String>(), SmsIntentParser.parseRecipientsFromSchemeSpecificPart("   "))
    assertEquals(emptyList<String>(), SmsIntentParser.parseRecipientsFromSchemeSpecificPart("//?body=onlyBody"))
  }
}
