package com.babofon.app.data.blocklist

import com.babofon.app.core.phone.PhoneNumberNormalizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlocklistMatchingPolicyTest {

  private val normalizer = PhoneNumberNormalizer()

  @Test
  fun isPrecomputedBlocked_handlesExactLocalInternationalAndCrossCountryIsolation() {
    val snapshot = BlockedNumbersSnapshot(
      keys = setOf("671234567", "125550199", "spambank"),
      e164ByKey = mapOf(
        "671234567" to setOf("+380671234567"),
        "125550199" to setOf("+12125550199"),
      ),
    )

    // Empty / non-matching
    assertFalse(BlocklistMatchingPolicy.isPrecomputedBlocked(BlockedNumbersSnapshot(), "671234567", "+380671234567", normalizer::hasConflictingE164))
    assertFalse(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "", "", normalizer::hasConflictingE164))
    assertFalse(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "501112233", "+380501112233", normalizer::hasConflictingE164))

    // Exact E.164 match & local (non-E.164) query against E.164 block entry
    assertTrue(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "671234567", "+380671234567", normalizer::hasConflictingE164))
    assertTrue(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "671234567", "0671234567", normalizer::hasConflictingE164))

    // Alphanumeric sender without E.164
    assertTrue(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "spambank", "SpamBank", normalizer::hasConflictingE164))

    // Cross-country collision protection (+380 vs +1 sharing last 9 digits)
    assertTrue(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "125550199", "+12125550199", normalizer::hasConflictingE164))
    assertFalse(BlocklistMatchingPolicy.isPrecomputedBlocked(snapshot, "125550199", "+380125550199", normalizer::hasConflictingE164))
  }

  @Test
  fun matchesEntryForUnblock_cleansDuplicateFormatEntriesWithoutTouchingOtherCountries() {
    // Regression test for Bug C3: unblocking +380671234567 cleans both +380 and local 067 rows
    assertTrue(
      BlocklistMatchingPolicy.matchesEntryForUnblock(
        targetKey = "671234567",
        targetE164 = "+380671234567",
        entryKey = "671234567",
        entryE164 = "0671234567",
        hasConflictingE164 = normalizer::hasConflictingE164,
      ),
    )
    assertTrue(
      BlocklistMatchingPolicy.matchesEntryForUnblock(
        targetKey = "671234567",
        targetE164 = "+380671234567",
        entryKey = "671234567",
        entryE164 = "+380671234567",
        hasConflictingE164 = normalizer::hasConflictingE164,
      ),
    )
    // Does NOT delete a different country's blocked entry sharing last 9 digits
    assertFalse(
      BlocklistMatchingPolicy.matchesEntryForUnblock(
        targetKey = "125550199",
        targetE164 = "+380125550199",
        entryKey = "125550199",
        entryE164 = "+12125550199",
        hasConflictingE164 = normalizer::hasConflictingE164,
      ),
    )
    // Rejects mismatched or empty key
    assertFalse(
      BlocklistMatchingPolicy.matchesEntryForUnblock(
        targetKey = "",
        targetE164 = "",
        entryKey = "",
        entryE164 = "",
        hasConflictingE164 = normalizer::hasConflictingE164,
      ),
    )
    assertFalse(
      BlocklistMatchingPolicy.matchesEntryForUnblock(
        targetKey = "spambank",
        targetE164 = "",
        entryKey = "otherbank",
        entryE164 = "",
        hasConflictingE164 = normalizer::hasConflictingE164,
      ),
    )
  }
}
