package com.babofon.app.data.backup

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CallLog
import android.provider.Telephony
import androidx.room.withTransaction
import com.babofon.app.core.common.AppLocaleManager
import com.babofon.app.core.datastore.AppPreferences
import com.babofon.app.core.di.IoDispatcher
import com.babofon.app.core.model.AppLanguage
import com.babofon.app.core.model.DefaultSimPreference
import com.babofon.app.core.model.ThemeMode
import com.babofon.app.core.permissions.PermissionsManager
import com.babofon.app.core.phone.PhoneNumberNormalizer
import com.babofon.app.core.telecom.SimManager
import com.babofon.app.data.blocklist.BlockActionResult
import com.babofon.app.data.blocklist.BlocklistRepository
import com.babofon.app.data.contacts.ContactAccountFilter
import com.babofon.app.data.contacts.ContactAccountFilterMode
import com.babofon.app.data.contacts.ContactsRepository
import com.babofon.app.data.editor.ScreenLayoutRepository
import com.babofon.app.data.local.AppDatabase
import com.babofon.app.data.local.SmsThreadMetaDao
import com.babofon.app.data.local.SmsThreadMetaEntity
import com.babofon.app.data.sms.SmsRepository
import com.babofon.app.feature.contacts.model.ContactAccount
import com.babofon.app.feature.contacts.model.ContactDetail
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val appDatabase: AppDatabase,
  private val contactsRepository: ContactsRepository,
  private val smsRepository: SmsRepository,
  private val smsThreadMetaDao: SmsThreadMetaDao,
  private val blocklistRepository: BlocklistRepository,
  private val appPreferences: AppPreferences,
  private val screenLayoutRepository: ScreenLayoutRepository,
  private val appLocaleManager: AppLocaleManager,
  private val permissionsManager: PermissionsManager,
  private val normalizer: PhoneNumberNormalizer,
  private val simManager: SimManager,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
  companion object {
    private val ALLOWED_ENTRIES = setOf(
      "manifest.json",
      "settings.json",
      "blocklist.json",
      "sms.json",
      "calllog.json",
      "contacts.vcf",
    )
    private const val MAX_ENTRY_BYTES = 12 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 24 * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 16
    private const val MAX_RESTORE_BLOCKED = 5_000
    private const val MAX_RESTORE_CALLS = 50_000
    private const val MAX_RESTORE_SMS = 50_000
    private const val MAX_RESTORE_THREAD_META = 5_000
    private val THEME_PACK_ID_REGEX = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private val ALLOWED_RESTORE_SMS_TYPES = setOf(
      Telephony.Sms.MESSAGE_TYPE_INBOX,
      Telephony.Sms.MESSAGE_TYPE_SENT,
      Telephony.Sms.MESSAGE_TYPE_FAILED,
    )
    private val ALLOWED_RESTORE_CALL_TYPES = setOf(
      CallLog.Calls.INCOMING_TYPE,
      CallLog.Calls.OUTGOING_TYPE,
      CallLog.Calls.MISSED_TYPE,
      CallLog.Calls.REJECTED_TYPE,
      CallLog.Calls.BLOCKED_TYPE,
      CallLog.Calls.ANSWERED_EXTERNALLY_TYPE,
    )
    private val ALLOWED_RESTORE_PRESENTATIONS = setOf(
      CallLog.Calls.PRESENTATION_ALLOWED,
      CallLog.Calls.PRESENTATION_RESTRICTED,
      CallLog.Calls.PRESENTATION_UNKNOWN,
      CallLog.Calls.PRESENTATION_PAYPHONE,
    )
  }

  suspend fun exportToZip(outputUri: Uri, password: CharArray? = null): BackupExportSummary = withContext(ioDispatcher) {
    contactsRepository.syncFromSystem()
    val contacts = contactsRepository.getAllContactDetails()
    val smsList = loadAllSmsForBackup()
    val callList = loadAllCallsForBackup()
    val blockedList = blocklistRepository.loadAllBlocked().map { it.originalNumber.ifBlank { it.e164Number } }
    val settings = appPreferences.settingsFlow.first()
    val appLanguage = appLocaleManager.readCurrentLanguage()
    val metaList = smsThreadMetaDao.observeAll().first().mapNotNull { meta ->
      val addr = smsRepository.findThreadAddress(meta.threadId) ?: return@mapNotNull null
      BackupThreadMeta(
        address = addr,
        isPinned = meta.isPinned,
        isArchived = meta.isArchived,
        preferredSimSlot = meta.preferredSimSlot,
      )
    }

    val settingsPayload = BackupSettingsPayload(
      themeMode = settings.themeMode.name,
      defaultSim = settings.defaultSim.name,
      preferredAccountName = settings.preferredAccountName,
      preferredAccountType = settings.preferredAccountType,
      threadMeta = metaList,
      hasAccountPref = settings.hasAccountPref,
      appLanguage = appLanguage.name,
      enlargedContactPhoto = settings.enlargedContactPhoto,
      themePackId = settings.themePackId,
      festiveBackgroundEnabled = settings.festiveBackgroundEnabled,
      snowfallEnabled = settings.snowfallEnabled,
      garlandEnabled = settings.garlandEnabled,
      smsComposeWarningEnabled = settings.smsComposeWarningEnabled,
      silentUnknownCallersEnabled = settings.silentUnknownCallersEnabled,
      cameraFlashBlockEnabled = settings.cameraFlashBlockEnabled,
      screenLayoutsJson = screenLayoutRepository.exportAllAsJson(),
      contactAccountFilterMode = settings.contactAccountFilter.mode.name,
      contactAccountFilterKeys = settings.contactAccountFilter.selectedKeys.sorted(),
    )

    val manifest = JSONObject().apply {
      put("version", 1)
      put("createdAt", System.currentTimeMillis())
      put("contacts", contacts.size)
      put("sms", smsList.size)
      put("calls", callList.size)
      put("blocked", blockedList.size)
    }.toString(2)

    val outStream = context.contentResolver.openOutputStream(outputUri)
      ?: error("Cannot open output stream")

    val writeZipTo: (OutputStream) -> Unit = { targetStream ->
      ZipOutputStream(targetStream).use { zip ->
        fun writeEntry(name: String, content: String) {
          zip.putNextEntry(ZipEntry(name))
          zip.write(content.toByteArray(Charsets.UTF_8))
          zip.closeEntry()
        }

        writeEntry("manifest.json", manifest)
        writeEntry("settings.json", BackupJsonCodec.encodeSettings(settingsPayload))
        writeEntry("blocklist.json", BackupJsonCodec.encodeBlocklist(blockedList))
        writeEntry("sms.json", BackupJsonCodec.encodeSms(smsList))
        writeEntry("calllog.json", BackupJsonCodec.encodeCalls(callList))
        writeEntry("contacts.vcf", VCardCodec.encodeAll(contacts))
      }
    }

    val encrypt = password != null && password.isNotEmpty()
    BufferedOutputStream(outStream).use { bufferedOut ->
      if (encrypt) {
        val pwdCopy = password!!.copyOf()
        try {
          BackupCrypto.encryptToStream(bufferedOut, pwdCopy, writePlaintext = writeZipTo)
        } finally {
          pwdCopy.fill('\u0000')
        }
      } else {
        writeZipTo(bufferedOut)
      }
    }

    BackupExportSummary(
      contactsCount = contacts.size,
      smsCount = smsList.size,
      callsCount = callList.size,
      blockedCount = blockedList.size,
      isEncrypted = encrypt,
    )
  }

  suspend fun restoreFromZip(inputUri: Uri, password: CharArray? = null): BackupRestoreSummary = withContext(ioDispatcher) {
    val entries = HashMap<String, String>()
    val inStream = context.contentResolver.openInputStream(inputUri)
      ?: error("Cannot open backup file")

    BufferedInputStream(inStream).use { bufferedIn ->
      bufferedIn.mark(BackupCrypto.MAGIC_LENGTH + 4)
      val prefix = ByteArray(BackupCrypto.MAGIC_LENGTH)
      var prefixRead = 0
      while (prefixRead < prefix.size) {
        val r = bufferedIn.read(prefix, prefixRead, prefix.size - prefixRead)
        if (r == -1) break
        prefixRead += r
      }
      bufferedIn.reset()

      var decryptedBytes: ByteArray? = null
      val zipSource = if (BackupCrypto.isEncryptedHeader(prefix, prefixRead)) {
        if (password == null || password.isEmpty()) {
          throw BackupPasswordRequiredException()
        }
        val pwdCopy = password.copyOf()
        decryptedBytes = try {
          BackupCrypto.decryptToBytes(bufferedIn, pwdCopy)
        } finally {
          pwdCopy.fill('\u0000')
        }
        ByteArrayInputStream(decryptedBytes)
      } else {
        bufferedIn
      }

      try {
        ZipInputStream(zipSource).use { zip ->
          var totalBytesRead = 0
          var entryCount = 0
          var entry = zip.nextEntry
          while (entry != null) {
            coroutineContext.ensureActive()
            entryCount++
            if (entryCount > MAX_ZIP_ENTRIES) {
              throw IllegalArgumentException("Backup archive has too many entries")
            }
            val entryName = entry.name
            if (entry.isDirectory || entryName !in ALLOWED_ENTRIES) {
              throw IllegalArgumentException("Unexpected entry in backup archive")
            }
            if (entries.containsKey(entryName)) {
              throw IllegalArgumentException("Duplicate entry in backup archive")
            }
            val bytes = readBoundedBytes(zip, MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - totalBytesRead)
            totalBytesRead += bytes.size
            entries[entryName] = bytes.toString(Charsets.UTF_8)
            zip.closeEntry()
            entry = zip.nextEntry
          }
        }
      } finally {
        decryptedBytes?.fill(0)
      }
    }

    val manifestRaw = entries["manifest.json"]
      ?: throw IllegalArgumentException("Invalid backup archive: missing manifest.json")
    val manifestVersion = runCatching { JSONObject(manifestRaw).optInt("version", -1) }.getOrDefault(-1)
    if (manifestVersion != 1) {
      throw IllegalArgumentException("Unsupported backup version: $manifestVersion")
    }

    var duplicatesSkipped = 0
    var contactsAdded = 0
    var smsAdded = 0
    var callsAdded = 0
    var blockedAdded = 0
    var localeNeedsRecreate = false

    // 1. Settings
    val settingsPayload = entries.remove("settings.json")
      ?.let { runCatching { BackupJsonCodec.decodeSettings(it, maxThreadMeta = MAX_RESTORE_THREAD_META) }.getOrNull() }
    if (settingsPayload != null) {
      runCatching { appPreferences.setThemeMode(ThemeMode.valueOf(settingsPayload.themeMode)) }
      runCatching { appPreferences.setDefaultSim(DefaultSimPreference.valueOf(settingsPayload.defaultSim)) }
      appPreferences.setEnlargedContactPhoto(settingsPayload.enlargedContactPhoto)
      settingsPayload.themePackId
        ?.trim()
        ?.takeIf { THEME_PACK_ID_REGEX.matches(it) }
        ?.let { appPreferences.setThemePackId(it) }
      appPreferences.setFestiveBackgroundEnabled(settingsPayload.festiveBackgroundEnabled)
      appPreferences.setSnowfallEnabled(settingsPayload.snowfallEnabled)
      appPreferences.setGarlandEnabled(settingsPayload.garlandEnabled)
      appPreferences.setSmsComposeWarningEnabled(settingsPayload.smsComposeWarningEnabled)
      appPreferences.setSilentUnknownCallersEnabled(settingsPayload.silentUnknownCallersEnabled)
      appPreferences.setCameraFlashBlockEnabled(settingsPayload.cameraFlashBlockEnabled)
      screenLayoutRepository.importFromJson(settingsPayload.screenLayoutsJson)
      if (settingsPayload.hasAccountPref) {
        appPreferences.setPreferredAccount(settingsPayload.preferredAccountName, settingsPayload.preferredAccountType)
      }
      settingsPayload.contactAccountFilterMode?.let { modeName ->
        runCatching { ContactAccountFilterMode.valueOf(modeName) }.getOrNull()?.let { mode ->
          val restoredFilter = when (mode) {
            ContactAccountFilterMode.NONE -> ContactAccountFilter.None
            ContactAccountFilterMode.ALL -> ContactAccountFilter.All
            ContactAccountFilterMode.SELECTED -> ContactAccountFilter.selected(
              settingsPayload.contactAccountFilterKeys.toSet(),
            )
          }
          appPreferences.setContactAccountFilter(restoredFilter)
        }
      }
      settingsPayload.appLanguage?.let { langName ->
        runCatching { AppLanguage.valueOf(langName) }.getOrNull()?.let { lang ->
          if (appLocaleManager.setLanguage(lang)) {
            localeNeedsRecreate = true
          }
        }
      }
    }

    // 2. Blocklist
    val blockedNumbers = entries.remove("blocklist.json")
      ?.let { runCatching { BackupJsonCodec.decodeBlocklist(it, maxItems = MAX_RESTORE_BLOCKED) }.getOrNull() }
      .orEmpty()
    if (blockedNumbers.isNotEmpty() && blocklistRepository.canManageBlocklist()) {
      val distinctClean = blockedNumbers.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
      val intraFileDuplicates = blockedNumbers.size - distinctClean.size
      val alreadyBlockedCount = distinctClean.count { blocklistRepository.isBlocked(it) }
      when (val res = blocklistRepository.blockNumbers(distinctClean)) {
        is BlockActionResult.Success -> {
          blockedAdded = res.count
          duplicatesSkipped += alreadyBlockedCount + intraFileDuplicates
        }
        else -> Unit
      }
    }

    // 3. Contacts (.vcf) with deduplication
    val vcfContent = entries.remove("contacts.vcf")
    if (!vcfContent.isNullOrBlank()) {
      contactsRepository.syncFromSystem()
      val drafts = VCardCodec.parseAll(vcfContent)
      val prefs = appPreferences.settingsFlow.first()
      val accounts = contactsRepository.getWritableAccounts()
      val targetAccount = if (prefs.hasAccountPref) {
        accounts.firstOrNull {
          it.accountName == prefs.preferredAccountName && it.accountType == prefs.preferredAccountType
        }
      } else {
        null
      } ?: accounts.firstOrNull { it.accountType == "com.google" } ?: ContactAccount(null, null)

      val region = normalizer.defaultRegion()
      val fingerprints = buildExistingContactFingerprints(contactsRepository.getAllContactDetails())

      for (draft in drafts) {
        val analyzedPhones = draft.phones.mapNotNull { p ->
          val analyzed = normalizer.analyze(p.number, region)
          analyzed.takeIf { it.comparisonKey.isNotEmpty() }
        }
        val nameKey = listOf(draft.firstName, draft.lastName).filter { it.isNotBlank() }.joinToString(" ").trim().lowercase()
        val emailKeys = draft.emails.map { it.address.trim().lowercase() }.filter { it.isNotEmpty() }

        val phoneDup = analyzedPhones.isNotEmpty() && analyzedPhones.any { ap ->
          val existingE164s = fingerprints.e164ByPhoneKey[ap.comparisonKey]
          if (ap.comparisonKey !in fingerprints.phones) {
            false
          } else if (existingE164s.isNullOrEmpty() || !ap.e164.startsWith("+")) {
            true
          } else {
            existingE164s.any { !normalizer.hasConflictingE164(ap.e164, it) }
          }
        }
        val nameEmailDup = nameKey.isNotEmpty() && when {
          emailKeys.isNotEmpty() -> emailKeys.any { (nameKey to it) in fingerprints.nameEmailPairs }
          analyzedPhones.isEmpty() -> nameKey in fingerprints.phonelessNames
          else -> false
        }

        if (phoneDup || nameEmailDup) {
          duplicatesSkipped++
        } else {
          val created = contactsRepository.createContact(draft.copy(account = targetAccount), syncAfter = false)
          if (created != null) {
            contactsAdded++
            analyzedPhones.forEach { ap ->
              fingerprints.phones.add(ap.comparisonKey)
              if (ap.e164.startsWith("+")) {
                fingerprints.e164ByPhoneKey.getOrPut(ap.comparisonKey) { HashSet() }.add(ap.e164)
              }
            }
            if (nameKey.isNotEmpty()) {
              if (emailKeys.isEmpty() && analyzedPhones.isEmpty()) {
                fingerprints.phonelessNames.add(nameKey)
              }
              emailKeys.forEach { fingerprints.nameEmailPairs.add(nameKey to it) }
            }
          }
        }
      }
      if (contactsAdded > 0) {
        contactsRepository.ensureAccountIncludedInFilter(targetAccount)
        contactsRepository.syncFromSystem()
      } else if (settingsPayload?.contactAccountFilterMode != null) {
        contactsRepository.syncFromSystem()
      }
    } else if (settingsPayload?.contactAccountFilterMode != null) {
      contactsRepository.syncFromSystem()
    }

    // 4. Call Log with deduplication
    val callsJson = entries.remove("calllog.json")
    if (!callsJson.isNullOrBlank() && permissionsManager.hasPermission(Manifest.permission.WRITE_CALL_LOG)) {
      val callsToRestore = runCatching { BackupJsonCodec.decodeCalls(callsJson, maxItems = MAX_RESTORE_CALLS) }
        .getOrDefault(emptyList())
      val existingKeys = loadAllCallsForBackup()
        .map { callKey(it.number, it.date, it.type, it.duration) }
        .toHashSet()
      val activeSims = simManager.getActiveSims()

      val pendingValues = mutableListOf<ContentValues>()
      for (entry in callsToRestore) {
        if (entry.type !in ALLOWED_RESTORE_CALL_TYPES) continue
        val safePresentation = if (entry.presentation in ALLOWED_RESTORE_PRESENTATIONS) {
          entry.presentation
        } else {
          CallLog.Calls.PRESENTATION_ALLOWED
        }
        val safeDate = entry.date.coerceAtLeast(0L)
        val safeDuration = entry.duration.coerceAtLeast(0L)
        val key = callKey(entry.number, safeDate, entry.type, safeDuration)
        if (!existingKeys.add(key)) {
          duplicatesSkipped++
          continue
        }
        val handle = entry.simSlot?.let { slot ->
          activeSims.firstOrNull { it.slotNumber == slot }?.phoneAccountHandle
        }
        pendingValues.add(
          ContentValues().apply {
            put(CallLog.Calls.NUMBER, entry.number)
            put(CallLog.Calls.NUMBER_PRESENTATION, safePresentation)
            put(CallLog.Calls.DATE, safeDate)
            put(CallLog.Calls.DURATION, safeDuration)
            put(CallLog.Calls.TYPE, entry.type)
            put(CallLog.Calls.NEW, 0)
            put(CallLog.Calls.IS_READ, 1)
            if (entry.cachedName != null) put(CallLog.Calls.CACHED_NAME, entry.cachedName)
            if (handle != null) {
              put(CallLog.Calls.PHONE_ACCOUNT_ID, handle.id)
              put(CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME, handle.componentName.flattenToString())
            }
          },
        )
      }
      pendingValues.chunked(100).forEach { chunk ->
        callsAdded += runCatching {
          context.contentResolver.bulkInsert(CallLog.Calls.CONTENT_URI, chunk.toTypedArray())
        }.getOrDefault(0)
      }
    }

    // 5. SMS (requires ROLE_SMS)
    val smsJson = entries.remove("sms.json")
    if (!smsJson.isNullOrBlank() && permissionsManager.snapshot().isDefaultSms) {
      val sha256 = MessageDigest.getInstance("SHA-256")
      val smsToRestore = runCatching { BackupJsonCodec.decodeSms(smsJson, maxItems = MAX_RESTORE_SMS) }
        .getOrDefault(emptyList())
      val existingKeys = loadAllSmsForBackup()
        .map { smsKey(sha256, it.address, it.date, it.type, it.body) }
        .toHashSet()
      val activeSims = simManager.getActiveSims()

      val pendingValues = mutableListOf<ContentValues>()
      for (entry in smsToRestore) {
        val cleanAddress = entry.address.trim()
        if (cleanAddress.isEmpty() || entry.type !in ALLOWED_RESTORE_SMS_TYPES) continue
        val safeDate = entry.date.coerceAtLeast(0L)
        val safeRead = if (entry.read == 0) 0 else 1
        val safeStatus = when (entry.status) {
          Telephony.Sms.STATUS_COMPLETE -> Telephony.Sms.STATUS_COMPLETE
          Telephony.Sms.STATUS_FAILED -> Telephony.Sms.STATUS_FAILED
          else -> Telephony.Sms.STATUS_NONE
        }
        val key = smsKey(sha256, cleanAddress, safeDate, entry.type, entry.body)
        if (!existingKeys.add(key)) {
          duplicatesSkipped++
          continue
        }
        val subId = entry.simSlot?.let { slot ->
          activeSims.firstOrNull { it.slotNumber == slot }?.subscriptionId
        }
        pendingValues.add(
          ContentValues().apply {
            put(Telephony.Sms.ADDRESS, cleanAddress)
            put(Telephony.Sms.BODY, entry.body)
            put(Telephony.Sms.DATE, safeDate)
            put(Telephony.Sms.TYPE, entry.type)
            put(Telephony.Sms.READ, safeRead)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.STATUS, safeStatus)
            if (subId != null && subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
          },
        )
      }
      pendingValues.chunked(100).forEach { chunk ->
        smsAdded += runCatching {
          context.contentResolver.bulkInsert(Telephony.Sms.CONTENT_URI, chunk.toTypedArray())
        }.getOrDefault(0)
      }
    }

    // 6. Thread metadata (PIN / Archive / SIM pref)
    if (settingsPayload?.threadMeta?.isNotEmpty() == true && permissionsManager.isRoleHeld(PermissionsManager.ROLE_SMS)) {
      val boundedMeta = settingsPayload.threadMeta
        .asSequence()
        .filter { it.address.isNotBlank() }
        .distinctBy { it.address.trim() }
        .take(MAX_RESTORE_THREAD_META)
        .toList()
      val resolvedMeta = boundedMeta.mapNotNull { meta ->
        val tid = smsRepository.getOrCreateThreadId(meta.address)
        if (tid > 0L) {
          val existingDraft = smsThreadMetaDao.getByThreadId(tid)?.draftText.orEmpty()
          SmsThreadMetaEntity(
            threadId = tid,
            isPinned = meta.isPinned,
            isArchived = meta.isArchived,
            preferredSimSlot = meta.preferredSimSlot?.takeIf { it in 1..4 },
            draftText = existingDraft,
          )
        } else {
          null
        }
      }
      if (resolvedMeta.isNotEmpty()) {
        appDatabase.withTransaction {
          resolvedMeta.forEach { smsThreadMetaDao.upsert(it) }
        }
      }
    }

    BackupRestoreSummary(
      contactsAdded = contactsAdded,
      smsAdded = smsAdded,
      callsAdded = callsAdded,
      blockedAdded = blockedAdded,
      duplicatesSkipped = duplicatesSkipped,
      localeNeedsRecreate = localeNeedsRecreate,
    )
  }

  private fun readBoundedBytes(zip: ZipInputStream, maxEntryBytes: Int, maxRemainingBytes: Int): ByteArray {
    val limit = minOf(maxEntryBytes, maxRemainingBytes).coerceAtLeast(0)
    val buffer = ByteArray(8192)
    val out = ByteArrayOutputStream()
    var total = 0
    while (true) {
      val read = zip.read(buffer)
      if (read == -1) break
      if (read == 0) continue
      total += read
      if (total > limit) {
        throw IllegalArgumentException("Backup archive exceeds safe size limit")
      }
      out.write(buffer, 0, read)
    }
    return out.toByteArray()
  }

  private fun loadAllSmsForBackup(): List<BackupSmsEntry> {
    if (!permissionsManager.hasPermission(Manifest.permission.READ_SMS)) return emptyList()
    val result = mutableListOf<BackupSmsEntry>()
    runCatching {
      context.contentResolver.query(
        Telephony.Sms.CONTENT_URI,
        arrayOf(
          Telephony.Sms.ADDRESS,
          Telephony.Sms.BODY,
          Telephony.Sms.DATE,
          Telephony.Sms.TYPE,
          Telephony.Sms.READ,
          Telephony.Sms.STATUS,
          Telephony.Sms.SUBSCRIPTION_ID,
        ),
        null,
        null,
        "${Telephony.Sms.DATE} ASC",
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val subId = if (cursor.isNull(6)) -1 else cursor.getInt(6)
          result.add(
            BackupSmsEntry(
              address = cursor.getString(0).orEmpty(),
              body = cursor.getString(1).orEmpty(),
              date = cursor.getLong(2),
              type = cursor.getInt(3),
              read = cursor.getInt(4),
              status = cursor.getInt(5),
              simSlot = if (subId >= 0) simManager.resolveSimSlot(subId.toString()) else null,
            ),
          )
        }
      }
    }
    return result
  }

  private fun loadAllCallsForBackup(): List<BackupCallEntry> {
    if (!permissionsManager.hasPermission(Manifest.permission.READ_CALL_LOG)) return emptyList()
    val result = mutableListOf<BackupCallEntry>()
    runCatching {
      context.contentResolver.query(
        CallLog.Calls.CONTENT_URI,
        arrayOf(
          CallLog.Calls.NUMBER,
          CallLog.Calls.NUMBER_PRESENTATION,
          CallLog.Calls.DATE,
          CallLog.Calls.DURATION,
          CallLog.Calls.TYPE,
          CallLog.Calls.CACHED_NAME,
          CallLog.Calls.PHONE_ACCOUNT_ID,
        ),
        null,
        null,
        "${CallLog.Calls.DATE} ASC",
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          result.add(
            BackupCallEntry(
              number = cursor.getString(0).orEmpty(),
              presentation = cursor.getInt(1),
              date = cursor.getLong(2),
              duration = cursor.getLong(3),
              type = cursor.getInt(4),
              cachedName = cursor.getString(5),
              simSlot = simManager.resolveSimSlot(cursor.getString(6)),
            ),
          )
        }
      }
    }
    return result
  }

  private class ContactFingerprints(
    val phones: HashSet<String> = HashSet(),
    val e164ByPhoneKey: HashMap<String, MutableSet<String>> = HashMap(),
    val phonelessNames: HashSet<String> = HashSet(),
    val nameEmailPairs: HashSet<Pair<String, String>> = HashSet(),
  )

  private fun buildExistingContactFingerprints(details: List<ContactDetail>): ContactFingerprints {
    val fp = ContactFingerprints()
    val region = normalizer.defaultRegion()
    details.forEach { d ->
      val hasPhones = d.phones.isNotEmpty()
      d.phones.forEach { p ->
        val analyzed = normalizer.analyze(p.number, region)
        if (analyzed.comparisonKey.isNotEmpty()) {
          fp.phones.add(analyzed.comparisonKey)
          if (analyzed.e164.startsWith("+")) {
            fp.e164ByPhoneKey.getOrPut(analyzed.comparisonKey) { HashSet() }.add(analyzed.e164)
          }
        }
      }
      val nameKeys = listOf(
        d.displayName,
        listOf(d.firstName, d.lastName).filter { it.isNotBlank() }.joinToString(" "),
      ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
      nameKeys.forEach { nameKey ->
        if (!hasPhones && d.emails.isEmpty()) {
          fp.phonelessNames.add(nameKey)
        }
        d.emails.forEach { e ->
          val addr = e.address.trim().lowercase()
          if (addr.isNotEmpty()) fp.nameEmailPairs.add(nameKey to addr)
        }
      }
    }
    return fp
  }

  private fun smsKey(digest: MessageDigest, address: String, date: Long, type: Int, body: String): String {
    val addrKey = normalizer.comparisonKey(address).ifEmpty { address.trim().lowercase() }
    digest.reset()
    val hash = digest.digest(body.toByteArray(Charsets.UTF_8))
    val bodyHash = buildString(hash.size * 2) {
      for (b in hash) {
        val v = b.toInt() and 0xFF
        append("0123456789abcdef"[v ushr 4])
        append("0123456789abcdef"[v and 0x0F])
      }
    }
    return "$addrKey|$date|$type|$bodyHash"
  }

  private fun callKey(number: String, date: Long, type: Int, duration: Long): String {
    val numKey = normalizer.comparisonKey(number).ifEmpty { number.trim() }
    return "$numKey|$date|$type|$duration"
  }
}
