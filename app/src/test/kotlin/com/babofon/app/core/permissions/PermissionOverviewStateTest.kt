package com.babofon.app.core.permissions

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionOverviewStateTest {

  @Test
  fun defaultState_hasAllFlagsFalse() {
    val def = PermissionOverviewState()
    assertFalse(def.coreGranted)
    assertFalse(def.allRuntimeGranted)
    assertFalse(def.isDefaultDialer)
    assertFalse(def.isDefaultSms)
  }

  @Test
  fun coreGranted_requiresContactsPhoneAndSmsRegardlessOfOptionalPermsOrRoles() {
    val onlyCore = PermissionOverviewState(
      contactsGranted = true,
      phoneAndCallLogGranted = true,
      smsGranted = true,
      notificationsGranted = false,
      bluetoothGranted = false,
      isDefaultDialer = false,
      isDefaultSms = false,
    )
    assertTrue(onlyCore.coreGranted)
    assertFalse(onlyCore.allRuntimeGranted)

    assertFalse(onlyCore.copy(contactsGranted = false).coreGranted)
    assertFalse(onlyCore.copy(phoneAndCallLogGranted = false).coreGranted)
    assertFalse(onlyCore.copy(smsGranted = false).coreGranted)
  }

  @Test
  fun allRuntimeGranted_requiresCorePlusNotificationsAndBluetooth() {
    val all = PermissionOverviewState(
      contactsGranted = true,
      phoneAndCallLogGranted = true,
      smsGranted = true,
      notificationsGranted = true,
      bluetoothGranted = true,
    )
    assertTrue(all.coreGranted)
    assertTrue(all.allRuntimeGranted)

    assertFalse(all.copy(notificationsGranted = false).allRuntimeGranted)
    assertTrue(all.copy(notificationsGranted = false).coreGranted)

    assertFalse(all.copy(bluetoothGranted = false).allRuntimeGranted)
    assertTrue(all.copy(bluetoothGranted = false).coreGranted)

    // Holding default roles alone does not satisfy runtime permissions
    val rolesOnly = PermissionOverviewState(isDefaultDialer = true, isDefaultSms = true)
    assertFalse(rolesOnly.coreGranted)
    assertFalse(rolesOnly.allRuntimeGranted)
  }
}
