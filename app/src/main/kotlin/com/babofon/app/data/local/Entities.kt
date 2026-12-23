package com.babofon.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "contacts_cache",
  indices = [
    Index(value = ["sort_key"]),
    Index(value = ["is_favorite"]),
    Index(value = ["search_name"]),
  ],
)
data class ContactCacheEntity(
  @PrimaryKey
  @ColumnInfo(name = "contact_id")
  val contactId: Long,
  @ColumnInfo(name = "lookup_key")
  val lookupKey: String,
  @ColumnInfo(name = "display_name")
  val displayName: String,
  @ColumnInfo(name = "search_name")
  val searchName: String,
  @ColumnInfo(name = "primary_phone")
  val primaryPhone: String,
  @ColumnInfo(name = "primary_email")
  val primaryEmail: String?,
  @ColumnInfo(name = "normalized_phones")
  val normalizedPhones: String,
  @ColumnInfo(name = "t9_digits")
  val t9Digits: String,
  @ColumnInfo(name = "photo_uri")
  val photoUri: String?,
  @ColumnInfo(name = "is_favorite")
  val isFavorite: Boolean,
  @ColumnInfo(name = "section_letter")
  val sectionLetter: String,
  @ColumnInfo(name = "sort_key")
  val sortKey: String,
  @ColumnInfo(name = "updated_at_millis")
  val updatedAtMillis: Long,
)

@Entity(
  tableName = "contact_phones",
  indices = [
    Index(value = ["comparison_key"]),
    Index(value = ["contact_id"]),
  ],
)
data class ContactPhoneEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  @ColumnInfo(name = "contact_id")
  val contactId: Long,
  @ColumnInfo(name = "raw_number")
  val rawNumber: String,
  @ColumnInfo(name = "e164")
  val e164: String,
  @ColumnInfo(name = "comparison_key")
  val comparisonKey: String,
  @ColumnInfo(name = "display_name")
  val displayName: String,
  @ColumnInfo(name = "photo_uri")
  val photoUri: String?,
)

@Entity(tableName = "sms_thread_meta")
data class SmsThreadMetaEntity(
  @PrimaryKey
  @ColumnInfo(name = "thread_id")
  val threadId: Long,
  @ColumnInfo(name = "is_pinned")
  val isPinned: Boolean = false,
  @ColumnInfo(name = "is_archived")
  val isArchived: Boolean = false,
  @ColumnInfo(name = "preferred_sim_slot")
  val preferredSimSlot: Int? = null,
  @ColumnInfo(name = "draft_text", defaultValue = "")
  val draftText: String = "",
)

@Entity(tableName = "sms_send_progress")
data class SmsSendProgressEntity(
  @PrimaryKey
  @ColumnInfo(name = "message_id")
  val messageId: Long,
  @ColumnInfo(name = "total_parts")
  val totalParts: Int,
  @ColumnInfo(name = "sent_parts_csv")
  val sentPartsCsv: String = "",
  @ColumnInfo(name = "delivered_parts_csv")
  val deliveredPartsCsv: String = "",
  @ColumnInfo(name = "has_failed")
  val hasFailed: Boolean = false,
  @ColumnInfo(name = "created_at_millis")
  val createdAtMillis: Long,
)

@Entity(tableName = "blocked_contacts")
data class BlockedContactEntity(
  @PrimaryKey
  @ColumnInfo(name = "contact_id")
  val contactId: Long,
)

@Entity(tableName = "ignored_call_history")
data class IgnoredCallHistoryEntity(
  @PrimaryKey
  @ColumnInfo(name = "call_log_id")
  val callLogId: Long,
  @ColumnInfo(name = "created_at_millis")
  val createdAtMillis: Long,
)

@Entity(tableName = "screen_layouts")
data class ScreenLayoutEntity(
  @PrimaryKey
  @ColumnInfo(name = "screen_id")
  val screenId: String,
  @ColumnInfo(name = "config_json")
  val configJson: String,
  @ColumnInfo(name = "updated_at_millis")
  val updatedAtMillis: Long,
)
