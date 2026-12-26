package com.babofon.app.data.backup

import org.json.JSONArray
import org.json.JSONObject

object BackupJsonCodec {

  fun encodeSettings(payload: BackupSettingsPayload): String {
    val root = JSONObject().apply {
      put("themeMode", payload.themeMode)
      put("defaultSim", payload.defaultSim)
      put("hasAccountPref", payload.hasAccountPref)
      put("enlargedContactPhoto", payload.enlargedContactPhoto)
      put("festiveBackgroundEnabled", payload.festiveBackgroundEnabled)
      put("snowfallEnabled", payload.snowfallEnabled)
      put("garlandEnabled", payload.garlandEnabled)
      put("smsComposeWarningEnabled", payload.smsComposeWarningEnabled)
      put("silentUnknownCallersEnabled", payload.silentUnknownCallersEnabled)
      put("cameraFlashBlockEnabled", payload.cameraFlashBlockEnabled)
      if (!payload.screenLayoutsJson.isNullOrBlank()) put("screenLayoutsJson", payload.screenLayoutsJson)
      if (!payload.contactAccountFilterMode.isNullOrBlank()) {
        put("contactAccountFilterMode", payload.contactAccountFilterMode)
      }
      if (payload.contactAccountFilterKeys.isNotEmpty()) {
        val keysArr = JSONArray()
        payload.contactAccountFilterKeys.forEach { k ->
          val clean = k.trim()
          if (clean.isNotEmpty()) keysArr.put(clean)
        }
        if (keysArr.length() > 0) put("contactAccountFilterKeys", keysArr)
      }
      if (payload.appLanguage != null) put("appLanguage", payload.appLanguage)
      if (payload.themePackId != null) put("themePackId", payload.themePackId)
      if (payload.preferredAccountName != null) put("preferredAccountName", payload.preferredAccountName)
      if (payload.preferredAccountType != null) put("preferredAccountType", payload.preferredAccountType)
      val metaArr = JSONArray()
      payload.threadMeta.forEach { m ->
        metaArr.put(
          JSONObject().apply {
            put("address", m.address)
            put("isPinned", m.isPinned)
            put("isArchived", m.isArchived)
            if (m.preferredSimSlot != null) put("preferredSimSlot", m.preferredSimSlot)
          },
        )
      }
      put("threadMeta", metaArr)
    }
    return root.toString(2)
  }

  fun decodeSettings(json: String, maxThreadMeta: Int = 5_000): BackupSettingsPayload {
    val root = JSONObject(json)
    val metaArr = root.optJSONArray("threadMeta") ?: JSONArray()
    val metaCount = minOf(metaArr.length(), maxThreadMeta.coerceAtLeast(0))
    val meta = ArrayList<BackupThreadMeta>(metaCount)
    for (i in 0 until metaCount) {
      val obj = metaArr.optJSONObject(i) ?: continue
      meta.add(
        BackupThreadMeta(
          address = obj.optString("address"),
          isPinned = obj.optBoolean("isPinned", false),
          isArchived = obj.optBoolean("isArchived", false),
          preferredSimSlot = if (!obj.isNull("preferredSimSlot")) obj.optInt("preferredSimSlot") else null,
        ),
      )
    }
    val preferredAccountName = if (!root.isNull("preferredAccountName")) root.optString("preferredAccountName") else null
    val preferredAccountType = if (!root.isNull("preferredAccountType")) root.optString("preferredAccountType") else null
    val hasAccountPref = if (!root.isNull("hasAccountPref")) {
      root.optBoolean("hasAccountPref", false)
    } else {
      preferredAccountName != null || preferredAccountType != null
    }
    val appLanguage = if (!root.isNull("appLanguage")) root.optString("appLanguage") else null
    val enlargedContactPhoto = root.optBoolean("enlargedContactPhoto", false)
    val themePackId = if (!root.isNull("themePackId")) root.optString("themePackId") else null
    val festiveBackgroundEnabled = root.optBoolean("festiveBackgroundEnabled", true)
    val snowfallEnabled = root.optBoolean("snowfallEnabled", true)
    val garlandEnabled = root.optBoolean("garlandEnabled", true)
    val smsComposeWarningEnabled = root.optBoolean("smsComposeWarningEnabled", true)
    val silentUnknownCallersEnabled = root.optBoolean("silentUnknownCallersEnabled", false)
    val cameraFlashBlockEnabled = root.optBoolean("cameraFlashBlockEnabled", false)
    val screenLayoutsJson = if (!root.isNull("screenLayoutsJson")) root.optString("screenLayoutsJson") else null
    val contactAccountFilterMode = if (!root.isNull("contactAccountFilterMode")) {
      root.optString("contactAccountFilterMode").trim().ifEmpty { null }
    } else {
      null
    }
    val keysArr = root.optJSONArray("contactAccountFilterKeys")
    val contactAccountFilterKeys = if (keysArr != null) {
      val maxKeys = minOf(keysArr.length(), 200)
      buildList(maxKeys) {
        for (i in 0 until maxKeys) {
          val k = keysArr.optString(i).trim()
          if (k.isNotEmpty()) add(k)
        }
      }.distinct()
    } else {
      emptyList()
    }
    return BackupSettingsPayload(
      themeMode = root.optString("themeMode", "SYSTEM"),
      defaultSim = root.optString("defaultSim", "ASK"),
      preferredAccountName = preferredAccountName,
      preferredAccountType = preferredAccountType,
      threadMeta = meta,
      hasAccountPref = hasAccountPref,
      appLanguage = appLanguage,
      enlargedContactPhoto = enlargedContactPhoto,
      themePackId = themePackId,
      festiveBackgroundEnabled = festiveBackgroundEnabled,
      snowfallEnabled = snowfallEnabled,
      garlandEnabled = garlandEnabled,
      smsComposeWarningEnabled = smsComposeWarningEnabled,
      silentUnknownCallersEnabled = silentUnknownCallersEnabled,
      cameraFlashBlockEnabled = cameraFlashBlockEnabled,
      screenLayoutsJson = screenLayoutsJson,
      contactAccountFilterMode = contactAccountFilterMode,
      contactAccountFilterKeys = contactAccountFilterKeys,
    )
  }

  fun encodeSms(items: List<BackupSmsEntry>): String {
    val arr = JSONArray()
    items.forEach { item ->
      arr.put(
        JSONObject().apply {
          put("address", item.address)
          put("body", item.body)
          put("date", item.date)
          put("type", item.type)
          put("read", item.read)
          put("status", item.status)
          if (item.simSlot != null) put("simSlot", item.simSlot)
        },
      )
    }
    return arr.toString()
  }

  fun decodeSms(json: String, maxItems: Int = 50_000): List<BackupSmsEntry> {
    val arr = JSONArray(json)
    val count = minOf(arr.length(), maxItems.coerceAtLeast(0))
    val result = ArrayList<BackupSmsEntry>(count)
    for (i in 0 until count) {
      val obj = arr.optJSONObject(i) ?: continue
      result.add(
        BackupSmsEntry(
          address = obj.optString("address"),
          body = obj.optString("body"),
          date = obj.optLong("date"),
          type = obj.optInt("type", 1),
          read = obj.optInt("read", 1),
          status = obj.optInt("status", -1),
          simSlot = if (!obj.isNull("simSlot")) obj.optInt("simSlot") else null,
        ),
      )
    }
    return result
  }

  fun encodeCalls(items: List<BackupCallEntry>): String {
    val arr = JSONArray()
    items.forEach { item ->
      arr.put(
        JSONObject().apply {
          put("number", item.number)
          put("presentation", item.presentation)
          put("date", item.date)
          put("duration", item.duration)
          put("type", item.type)
          if (item.cachedName != null) put("cachedName", item.cachedName)
          if (item.simSlot != null) put("simSlot", item.simSlot)
        },
      )
    }
    return arr.toString()
  }

  fun decodeCalls(json: String, maxItems: Int = 50_000): List<BackupCallEntry> {
    val arr = JSONArray(json)
    val count = minOf(arr.length(), maxItems.coerceAtLeast(0))
    val result = ArrayList<BackupCallEntry>(count)
    for (i in 0 until count) {
      val obj = arr.optJSONObject(i) ?: continue
      result.add(
        BackupCallEntry(
          number = obj.optString("number"),
          presentation = obj.optInt("presentation", 1),
          date = obj.optLong("date"),
          duration = obj.optLong("duration"),
          type = obj.optInt("type", 1),
          cachedName = if (!obj.isNull("cachedName")) obj.optString("cachedName") else null,
          simSlot = if (!obj.isNull("simSlot")) obj.optInt("simSlot") else null,
        ),
      )
    }
    return result
  }

  fun encodeBlocklist(numbers: List<String>): String = JSONArray(numbers).toString()

  fun decodeBlocklist(json: String, maxItems: Int = 5_000): List<String> {
    val arr = JSONArray(json)
    val count = minOf(arr.length(), maxItems.coerceAtLeast(0))
    val result = ArrayList<String>(count)
    for (i in 0 until count) {
      val item = arr.optString(i)
      if (item.isNotBlank()) result.add(item)
    }
    return result
  }
}
