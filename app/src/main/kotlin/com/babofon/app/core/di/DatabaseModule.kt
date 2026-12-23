package com.babofon.app.core.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.babofon.app.data.local.AppDatabase
import com.babofon.app.data.local.BlockedContactDao
import com.babofon.app.data.local.ContactCacheDao
import com.babofon.app.data.local.ContactPhoneDao
import com.babofon.app.data.local.IgnoredCallHistoryDao
import com.babofon.app.data.local.ScreenLayoutDao
import com.babofon.app.data.local.SmsSendProgressDao
import com.babofon.app.data.local.SmsThreadMetaDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

  val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
      database.execSQL("ALTER TABLE `sms_thread_meta` ADD COLUMN `draft_text` TEXT NOT NULL DEFAULT ''")
      database.execSQL(
        "CREATE TABLE IF NOT EXISTS `sms_send_progress` (`message_id` INTEGER NOT NULL, `total_parts` INTEGER NOT NULL, `sent_parts_csv` TEXT NOT NULL, `delivered_parts_csv` TEXT NOT NULL, `has_failed` INTEGER NOT NULL, `created_at_millis` INTEGER NOT NULL, PRIMARY KEY(`message_id`))",
      )
    }
  }

  val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
      database.execSQL(
        "CREATE TABLE IF NOT EXISTS `blocked_contacts` (`contact_id` INTEGER NOT NULL, PRIMARY KEY(`contact_id`))",
      )
    }
  }

  val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `ignored_call_history` (`call_log_id` INTEGER NOT NULL, `created_at_millis` INTEGER NOT NULL, PRIMARY KEY(`call_log_id`))",
      )
    }
  }

  val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `screen_layouts` (`screen_id` TEXT NOT NULL, `config_json` TEXT NOT NULL, `updated_at_millis` INTEGER NOT NULL, PRIMARY KEY(`screen_id`))",
      )
    }
  }

  @Provides
  @Singleton
  fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
    Room.databaseBuilder(context, AppDatabase::class.java, "android_fon.db")
      .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
      .build()

  @Provides
  fun provideContactCacheDao(db: AppDatabase): ContactCacheDao = db.contactCacheDao()

  @Provides
  fun provideContactPhoneDao(db: AppDatabase): ContactPhoneDao = db.contactPhoneDao()

  @Provides
  fun provideSmsThreadMetaDao(db: AppDatabase): SmsThreadMetaDao = db.smsThreadMetaDao()

  @Provides
  fun provideSmsSendProgressDao(db: AppDatabase): SmsSendProgressDao = db.smsSendProgressDao()

  @Provides
  fun provideBlockedContactDao(db: AppDatabase): BlockedContactDao = db.blockedContactDao()

  @Provides
  fun provideIgnoredCallHistoryDao(db: AppDatabase): IgnoredCallHistoryDao = db.ignoredCallHistoryDao()

  @Provides
  fun provideScreenLayoutDao(db: AppDatabase): ScreenLayoutDao = db.screenLayoutDao()
}
