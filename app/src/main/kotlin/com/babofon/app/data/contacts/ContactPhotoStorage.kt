package com.babofon.app.data.contacts

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.ContactsContract
import com.babofon.app.core.common.AppBitmapCompat
import com.babofon.app.feature.contacts.model.ContactDraft
import com.babofon.app.feature.contacts.model.PhotoAction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContactPhotoStorage @Inject constructor(
  @ApplicationContext private val context: Context,
) {
  private val resolver: ContentResolver = context.contentResolver

  fun getContactHighResPhotoUri(contactId: Long, hasReadContacts: Boolean): String? {
    if (!hasReadContacts || contactId <= 0L) return null
    val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
    val hasDisplayPhoto = runCatching {
      ContactsContract.Contacts.openContactPhotoInputStream(resolver, contactUri, true)?.use { true } ?: false
    }.getOrDefault(false)
    if (hasDisplayPhoto) {
      return Uri.withAppendedPath(contactUri, ContactsContract.Contacts.Photo.DISPLAY_PHOTO).toString()
    }
    return runCatching {
      resolver.query(
        ContactsContract.Contacts.CONTENT_URI,
        arrayOf(ContactsContract.Contacts.PHOTO_URI, ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
        "${ContactsContract.Contacts._ID} = ?",
        arrayOf(contactId.toString()),
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          cursor.getString(0)?.takeIf { it.isNotBlank() }
            ?: cursor.getString(1)?.takeIf { it.isNotBlank() }
        } else {
          null
        }
      }
    }.getOrNull()
  }

  fun resolveReplacementPhotoBytes(draft: ContactDraft): ByteArray? =
    if (draft.photoAction == PhotoAction.REPLACE && !draft.photoUri.isNullOrBlank()) {
      encodeScaledPhoto(Uri.parse(draft.photoUri))
    } else {
      null
    }

  fun cleanupTempCroppedPhoto(uriString: String?) {
    if (uriString.isNullOrBlank()) return
    runCatching {
      val parsed = Uri.parse(uriString)
      if (!parsed.scheme.equals("file", ignoreCase = true)) return
      val path = parsed.path ?: return
      val target = File(path).canonicalFile
      val cacheRoot = context.cacheDir.canonicalFile
      if (target.parentFile == cacheRoot && target.name.startsWith("cropped_contact_") && target.name.endsWith(".jpg")) {
        target.delete()
      }
    }
  }

  fun encodeScaledPhoto(uri: Uri): ByteArray? = runCatching {
    val bitmap = AppBitmapCompat.decodeSampledBitmap(resolver, uri, maxDimPx = 800) ?: return@runCatching null
    try {
      ByteArrayOutputStream().use { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) return@use null
        var bytes = out.toByteArray()
        if (bytes.size > 450_000) {
          out.reset()
          if (bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)) {
            bytes = out.toByteArray()
          }
        }
        bytes
      }
    } finally {
      bitmap.recycle()
    }
  }.getOrNull()
}
