package com.babofon.app.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactCacheDao {
  @Query("SELECT * FROM contacts_cache WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts) ORDER BY sort_key ASC, contact_id ASC")
  fun pagingAll(): PagingSource<Int, ContactCacheEntity>

  @Query(
    """
    SELECT * FROM contacts_cache
    WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts)
      AND (
        search_name LIKE :textLike ESCAPE '\'
        OR COALESCE(primary_email, '') LIKE :textLike ESCAPE '\'
        OR (:digitLike != '' AND (normalized_phones LIKE :digitLike ESCAPE '\' OR t9_digits LIKE :digitLike ESCAPE '\'))
      )
    ORDER BY sort_key ASC, contact_id ASC
    """,
  )
  fun pagingSearch(textLike: String, digitLike: String): PagingSource<Int, ContactCacheEntity>

  @Query("SELECT contact_id FROM contacts_cache WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts) ORDER BY sort_key ASC, contact_id ASC")
  suspend fun getVisibleContactIds(): List<Long>

  @Query(
    """
    SELECT contact_id FROM contacts_cache
    WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts)
      AND (
        search_name LIKE :textLike ESCAPE '\'
        OR COALESCE(primary_email, '') LIKE :textLike ESCAPE '\'
        OR (:digitLike != '' AND (normalized_phones LIKE :digitLike ESCAPE '\' OR t9_digits LIKE :digitLike ESCAPE '\'))
      )
    ORDER BY sort_key ASC, contact_id ASC
    """,
  )
  suspend fun searchVisibleContactIds(textLike: String, digitLike: String): List<Long>

  @Query(
    """
    SELECT * FROM contacts_cache
    WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts)
      AND primary_phone != ''
      AND (normalized_phones LIKE :digitLike ESCAPE '\' OR t9_digits LIKE :digitLike ESCAPE '\')
    ORDER BY is_favorite DESC, sort_key ASC
    LIMIT 25
    """,
  )
  suspend fun searchDialpadT9(digitLike: String): List<ContactCacheEntity>

  @Query("SELECT * FROM contacts_cache WHERE is_favorite = 1 AND contact_id NOT IN (SELECT contact_id FROM blocked_contacts) ORDER BY sort_key ASC, contact_id ASC")
  fun observeFavorites(): Flow<List<ContactCacheEntity>>

  @Query("SELECT * FROM contacts_cache")
  suspend fun getAllContacts(): List<ContactCacheEntity>

  @Query("SELECT contact_id FROM contacts_cache WHERE contact_id NOT IN (SELECT contact_id FROM blocked_contacts) AND search_name LIKE :textLike ESCAPE '\\' LIMIT 25")
  suspend fun findContactIdsByName(textLike: String): List<Long>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<ContactCacheEntity>)

  @Query("UPDATE contacts_cache SET is_favorite = :isFavorite WHERE contact_id = :contactId")
  suspend fun updateFavorite(contactId: Long, isFavorite: Boolean)

  @Query("UPDATE contacts_cache SET is_favorite = :isFavorite WHERE contact_id IN (:contactIds)")
  suspend fun updateFavorites(contactIds: List<Long>, isFavorite: Boolean)

  @Query("DELETE FROM contacts_cache WHERE contact_id = :contactId")
  suspend fun deleteById(contactId: Long)

  @Query("DELETE FROM contacts_cache WHERE contact_id IN (:ids)")
  suspend fun deleteByIds(ids: List<Long>)
}

data class ContactPhoneCountTuple(
  @androidx.room.ColumnInfo(name = "contact_id")
  val contactId: Long,
  @androidx.room.ColumnInfo(name = "phone_count")
  val phoneCount: Int,
)

@Dao
interface ContactPhoneDao {
  @Query("SELECT * FROM contact_phones WHERE comparison_key IN (:keys) ORDER BY contact_id ASC, id ASC")
  suspend fun findByComparisonKeys(keys: List<String>): List<ContactPhoneEntity>

  @Query("SELECT DISTINCT raw_number FROM contact_phones WHERE contact_id IN (:contactIds) LIMIT 40")
  suspend fun getRawNumbersForContacts(contactIds: List<Long>): List<String>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(items: List<ContactPhoneEntity>)

  @Query("SELECT contact_id, COUNT(*) AS phone_count FROM contact_phones GROUP BY contact_id")
  suspend fun getPhoneCountsByContact(): List<ContactPhoneCountTuple>

  @Query("DELETE FROM contact_phones WHERE contact_id = :contactId")
  suspend fun deleteByContactId(contactId: Long)

  @Query("DELETE FROM contact_phones WHERE contact_id IN (:contactIds)")
  suspend fun deleteByContactIds(contactIds: List<Long>)

  @Query("DELETE FROM contact_phones WHERE contact_id NOT IN (SELECT contact_id FROM contacts_cache)")
  suspend fun deleteOrphaned()

  @Query("DELETE FROM contact_phones")
  suspend fun clearAll()
}

@Dao
interface SmsThreadMetaDao {
  @Query("SELECT * FROM sms_thread_meta")
  fun observeAll(): Flow<List<SmsThreadMetaEntity>>

  @Query("SELECT * FROM sms_thread_meta WHERE thread_id = :threadId LIMIT 1")
  fun observeByThreadId(threadId: Long): Flow<SmsThreadMetaEntity?>

  @Query("SELECT * FROM sms_thread_meta WHERE thread_id = :threadId LIMIT 1")
  suspend fun getByThreadId(threadId: Long): SmsThreadMetaEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(meta: SmsThreadMetaEntity)

  @Transaction
  suspend fun setPinned(threadId: Long, pinned: Boolean) {
    val existing = getByThreadId(threadId) ?: SmsThreadMetaEntity(threadId = threadId)
    upsert(existing.copy(isPinned = pinned))
  }

  @Transaction
  suspend fun setArchived(threadId: Long, archived: Boolean) {
    val existing = getByThreadId(threadId) ?: SmsThreadMetaEntity(threadId = threadId)
    upsert(existing.copy(isArchived = archived, isPinned = if (archived) false else existing.isPinned))
  }

  @Transaction
  suspend fun setPreferredSimSlot(threadId: Long, simSlot: Int?) {
    val existing = getByThreadId(threadId) ?: SmsThreadMetaEntity(threadId = threadId)
    upsert(existing.copy(preferredSimSlot = simSlot))
  }

  @Transaction
  suspend fun setDraftText(threadId: Long, draftText: String) {
    val existing = getByThreadId(threadId) ?: SmsThreadMetaEntity(threadId = threadId)
    upsert(existing.copy(draftText = draftText))
  }

  @Query("DELETE FROM sms_thread_meta WHERE thread_id IN (:threadIds)")
  suspend fun deleteByThreadIds(threadIds: List<Long>)
}

@Dao
interface SmsSendProgressDao {
  @Query("SELECT * FROM sms_send_progress WHERE message_id = :messageId LIMIT 1")
  suspend fun getByMessageId(messageId: Long): SmsSendProgressEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: SmsSendProgressEntity)

  @Query("DELETE FROM sms_send_progress WHERE message_id = :messageId")
  suspend fun deleteByMessageId(messageId: Long)

  @Query("DELETE FROM sms_send_progress WHERE created_at_millis < :cutoffMillis")
  suspend fun deleteOlderThan(cutoffMillis: Long)
}

@Dao
interface BlockedContactDao {
  @Query("SELECT contact_id FROM blocked_contacts")
  suspend fun getAllIds(): List<Long>

  @Query("DELETE FROM blocked_contacts")
  suspend fun clearAll()

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(items: List<BlockedContactEntity>)

  @Transaction
  suspend fun replaceAll(ids: Collection<Long>) {
    clearAll()
    if (ids.isNotEmpty()) {
      ids.distinct().map { BlockedContactEntity(it) }.chunked(500).forEach { insertAll(it) }
    }
  }
}

@Dao
interface IgnoredCallHistoryDao {
  @Query("SELECT call_log_id FROM ignored_call_history")
  fun observeAllIds(): Flow<List<Long>>

  @Query("SELECT call_log_id FROM ignored_call_history")
  suspend fun getAllIds(): List<Long>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(items: List<IgnoredCallHistoryEntity>)

  @Query("DELETE FROM ignored_call_history WHERE call_log_id IN (:ids)")
  suspend fun deleteByIds(ids: List<Long>)

  @Query("DELETE FROM ignored_call_history WHERE created_at_millis < :cutoffMillis")
  suspend fun deleteOlderThan(cutoffMillis: Long)
}

@Dao
interface ScreenLayoutDao {
  @Query("SELECT * FROM screen_layouts WHERE screen_id = :screenId LIMIT 1")
  fun observeById(screenId: String): Flow<ScreenLayoutEntity?>

  @Query("SELECT * FROM screen_layouts WHERE screen_id = :screenId LIMIT 1")
  suspend fun getById(screenId: String): ScreenLayoutEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: ScreenLayoutEntity)
}
