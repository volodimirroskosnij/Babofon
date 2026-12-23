package com.babofon.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.babofon.app.core.di.DatabaseModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {

  private val testDbName = "babofon-migration-test.db"

  @get:Rule
  val helper: MigrationTestHelper = MigrationTestHelper(
    InstrumentationRegistry.getInstrumentation(),
    AppDatabase::class.java,
  )

  @Test
  fun migrate6To7To8_preservesDataAndCreatesNewTables() {
    helper.createDatabase(testDbName, 6).apply {
      execSQL("INSERT INTO blocked_contacts (contact_id) VALUES (42)")
      close()
    }

    helper.runMigrationsAndValidate(
      testDbName,
      7,
      true,
      DatabaseModule.MIGRATION_6_7,
    ).apply {
      execSQL("INSERT INTO ignored_call_history (call_log_id, created_at_millis) VALUES (777, 1700000000000)")
      close()
    }

    val dbV8 = helper.runMigrationsAndValidate(
      testDbName,
      8,
      true,
      DatabaseModule.MIGRATION_7_8,
    )
    dbV8.execSQL(
      "INSERT INTO screen_layouts (screen_id, config_json, updated_at_millis) VALUES ('incoming_call', '{\"showLabels\":false}', 1700000001000)",
    )

    dbV8.query("SELECT contact_id FROM blocked_contacts WHERE contact_id = 42").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(42L, c.getLong(0))
    }
    dbV8.query("SELECT call_log_id FROM ignored_call_history WHERE call_log_id = 777").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(777L, c.getLong(0))
    }
    dbV8.query("SELECT config_json FROM screen_layouts WHERE screen_id = 'incoming_call'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("{\"showLabels\":false}", c.getString(0))
    }
    dbV8.close()
  }
}
