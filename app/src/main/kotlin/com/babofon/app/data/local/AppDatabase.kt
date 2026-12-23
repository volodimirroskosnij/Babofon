package com.babofon.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
  entities = [
    ContactCacheEntity::class,
    ContactPhoneEntity::class,
    SmsThreadMetaEntity::class,
    SmsSendProgressEntity::class,
    BlockedContactEntity::class,
    IgnoredCallHistoryEntity::class,
    ScreenLayoutEntity::class,
  ],
  version = 8,
  exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun contactCacheDao(): ContactCacheDao
  abstract fun contactPhoneDao(): ContactPhoneDao
  abstract fun smsThreadMetaDao(): SmsThreadMetaDao
  abstract fun smsSendProgressDao(): SmsSendProgressDao
  abstract fun blockedContactDao(): BlockedContactDao
  abstract fun ignoredCallHistoryDao(): IgnoredCallHistoryDao
  abstract fun screenLayoutDao(): ScreenLayoutDao
}
