package com.babofon.app.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.babofon.app.core.common.escapeSqlLike
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseDaoTest {

  private lateinit var db: AppDatabase

  @Before
  fun setUp() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  private fun sampleContact(
    id: Long,
    name: String,
    phone: String = "+38067000000$id",
    email: String? = null,
    normalizedPhones: String = "067000000$id +38067000000$id",
    t9: String = "65362",
    favorite: Boolean = false,
    sortKey: String = "a_${name.lowercase()}",
  ) = ContactCacheEntity(
    contactId = id,
    lookupKey = "lk_$id",
    displayName = name,
    searchName = name.lowercase(),
    primaryPhone = phone,
    primaryEmail = email,
    normalizedPhones = normalizedPhones,
    t9Digits = t9,
    photoUri = null,
    isFavorite = favorite,
    sectionLetter = name.firstOrNull()?.uppercase() ?: "#",
    sortKey = sortKey,
    updatedAtMillis = 1_700_000_000_000L,
  )

  @Test
  fun contactCacheAndBlockedDao_filterBlockedSearchT9EscapesWildcardsAndOrdersFavorites() = runBlocking {
    val contactDao = db.contactCacheDao()
    val blockedDao = db.blockedContactDao()

    contactDao.upsertAll(
      listOf(
        sampleContact(1L, "Олена 100%", phone = "+380671111111", email = "olena@work.ua", normalizedPhones = "0671111111 +380671111111", t9 = "65362", favorite = false, sortKey = "a_01"),
        sampleContact(2L, "Іван Коваленко", phone = "+380502222222", email = "ivan@gmail.com", normalizedPhones = "0502222222 +380502222222", t9 = "4826", favorite = true, sortKey = "a_02"),
        sampleContact(3L, "Без Телефону", phone = "", email = "nophone@example.com", normalizedPhones = "", t9 = "239", favorite = false, sortKey = "a_03"),
        sampleContact(4L, "Спам Номер", phone = "+380993333333", normalizedPhones = "0993333333 +380993333333", t9 = "7726", favorite = true, sortKey = "a_04"),
      ),
    )

    // Initially all 4 visible
    assertEquals(listOf(1L, 2L, 3L, 4L), contactDao.getVisibleContactIds())

    // Block contact #4 -> excluded from visible list, search, T9, and favorites!
    blockedDao.replaceAll(listOf(4L))
    assertEquals(listOf(1L, 2L, 3L), contactDao.getVisibleContactIds())
    assertEquals(listOf(2L), contactDao.observeFavorites().first().map { it.contactId })

    // Escaped SQL LIKE wildcard search for "100%" matches ONLY contact #1, NOT all rows
    val percentLike = "%${escapeSqlLike("100%")}%"
    assertEquals(listOf(1L), contactDao.searchVisibleContactIds(textLike = percentLike, digitLike = ""))

    // Email search works
    assertEquals(listOf(3L), contactDao.searchVisibleContactIds(textLike = "%nophone@%", digitLike = ""))

    // T9 dialpad search excludes phoneless contact #3 and blocked contact #4, orders favorites first
    val t9All = contactDao.searchDialpadT9("%6%")
    assertTrue(t9All.none { it.contactId == 3L || it.contactId == 4L })
    assertEquals(2L, t9All.first().contactId) // favorite #2 comes before non-favorite #1

    // Bulk favorite toggle + delete
    contactDao.updateFavorites(listOf(1L, 3L), isFavorite = true)
    assertEquals(setOf(1L, 2L, 3L), contactDao.observeFavorites().first().map { it.contactId }.toSet())

    contactDao.deleteById(3L)
    assertEquals(listOf(1L, 2L), contactDao.getVisibleContactIds())

    // Unblock #4 -> becomes visible again
    blockedDao.replaceAll(emptyList())
    assertEquals(listOf(1L, 2L, 4L), contactDao.getVisibleContactIds())
  }

  @Test
  fun contactPhoneDao_lookupCountsAndDeleteOrphanedWorkCorrectly() = runBlocking {
    val contactDao = db.contactCacheDao()
    val phoneDao = db.contactPhoneDao()

    contactDao.upsertAll(listOf(sampleContact(10L, "Мама")))
    phoneDao.insertAll(
      listOf(
        ContactPhoneEntity(contactId = 10L, rawNumber = "0671234567", e164 = "+380671234567", comparisonKey = "671234567", displayName = "Мама", photoUri = null),
        ContactPhoneEntity(contactId = 10L, rawNumber = "0501234567", e164 = "+380501234567", comparisonKey = "501234567", displayName = "Мама", photoUri = null),
        // Orphan phone pointing to non-existent contact #99
        ContactPhoneEntity(contactId = 99L, rawNumber = "0991234567", e164 = "+380991234567", comparisonKey = "991234567", displayName = "Ghost", photoUri = null),
      ),
    )

    assertEquals(1, phoneDao.findByComparisonKeys(listOf("671234567")).size)
    assertEquals(setOf("0671234567", "0501234567"), phoneDao.getRawNumbersForContacts(listOf(10L)).toSet())

    val countsBefore = phoneDao.getPhoneCountsByContact().associate { it.contactId to it.phoneCount }
    assertEquals(2, countsBefore[10L])
    assertEquals(1, countsBefore[99L])

    phoneDao.deleteOrphaned()
    assertTrue(phoneDao.findByComparisonKeys(listOf("991234567")).isEmpty())
    assertEquals(1, phoneDao.findByComparisonKeys(listOf("671234567")).size)

    phoneDao.clearAll()
    assertTrue(phoneDao.findByComparisonKeys(listOf("671234567")).isEmpty())
  }

  @Test
  fun smsThreadMetaAndSendProgressDaos_persistPinArchiveDraftSimAndProgress() = runBlocking {
    val metaDao = db.smsThreadMetaDao()
    val progressDao = db.smsSendProgressDao()

    metaDao.setPinned(100L, true)
    metaDao.setDraftText(100L, "Привіт")
    metaDao.setPreferredSimSlot(100L, 2)

    val pinned = metaDao.getByThreadId(100L)
    assertNotNull(pinned)
    assertTrue(pinned!!.isPinned)
    assertFalse(pinned.isArchived)
    assertEquals("Привіт", pinned.draftText)
    assertEquals(2, pinned.preferredSimSlot)

    // Archiving a pinned thread automatically unpins it while preserving draft & SIM pref
    metaDao.setArchived(100L, true)
    val archived = metaDao.observeByThreadId(100L).first()!!
    assertTrue(archived.isArchived)
    assertFalse(archived.isPinned)
    assertEquals("Привіт", archived.draftText)
    assertEquals(2, archived.preferredSimSlot)

    metaDao.deleteByThreadIds(listOf(100L))
    assertNull(metaDao.getByThreadId(100L))

    // SMS send progress CRUD + pruning
    progressDao.upsert(SmsSendProgressEntity(messageId = 1L, totalParts = 3, sentPartsCsv = "0,1", createdAtMillis = 1_000L))
    progressDao.upsert(SmsSendProgressEntity(messageId = 2L, totalParts = 1, sentPartsCsv = "0", createdAtMillis = 9_000L))
    assertEquals("0,1", progressDao.getByMessageId(1L)?.sentPartsCsv)
    progressDao.deleteOlderThan(cutoffMillis = 5_000L)
    assertNull(progressDao.getByMessageId(1L))
    assertNotNull(progressDao.getByMessageId(2L))
    progressDao.deleteByMessageId(2L)
    assertNull(progressDao.getByMessageId(2L))
  }

  @Test
  fun ignoredCallHistoryAndScreenLayoutDaos_storePruneAndObserveCorrectly() = runBlocking {
    val ignoredDao = db.ignoredCallHistoryDao()
    val layoutDao = db.screenLayoutDao()

    ignoredDao.insertAll(
      listOf(
        IgnoredCallHistoryEntity(callLogId = 10L, createdAtMillis = 1_000L),
        IgnoredCallHistoryEntity(callLogId = 20L, createdAtMillis = 5_000L),
        IgnoredCallHistoryEntity(callLogId = 30L, createdAtMillis = 9_000L),
      ),
    )
    assertEquals(setOf(10L, 20L, 30L), ignoredDao.observeAllIds().first().toSet())

    ignoredDao.deleteOlderThan(cutoffMillis = 3_000L)
    assertEquals(setOf(20L, 30L), ignoredDao.getAllIds().toSet())

    ignoredDao.deleteByIds(listOf(20L))
    assertEquals(listOf(30L), ignoredDao.getAllIds())

    // ScreenLayoutDao upsert + replace + observe
    assertNull(layoutDao.getById("incoming_call"))
    layoutDao.upsert(ScreenLayoutEntity("incoming_call", """{"showLabels":true}""", 1_000L))
    assertEquals("""{"showLabels":true}""", layoutDao.observeById("incoming_call").first()?.configJson)

    layoutDao.upsert(ScreenLayoutEntity("incoming_call", """{"showLabels":false}""", 2_000L))
    assertEquals("""{"showLabels":false}""", layoutDao.getById("incoming_call")?.configJson)
  }
}
