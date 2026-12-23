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

    // Probe DISPLAY_PHOTO directly via openInputStream — unlike openContactPhotoInputStream(..., true),
    // this does NOT silently fall back to the thumbnail and return a false positive for a missing display_photo.
    val displayPhotoUri = Uri.withAppendedPath(contactUri, ContactsContract.Contacts.Photo.DISPLAY_PHOTO)
    if (canOpenPhotoUri(displayPhotoUri)) {
      return displayPhotoUri.toString()
    }

    val queriedUris = runCatching {
      resolver.query(
        ContactsContract.Contacts.CONTENT_URI,
        arrayOf(ContactsContract.Contacts.PHOTO_URI, ContactsContract.Contacts.PHOTO_THUMBNAIL_URI),
        "${ContactsContract.Contacts._ID} = ?",
        arrayOf(contactId.toString()),
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          listOfNotNull(
            cursor.getString(0)?.takeIf { it.isNotBlank() },
            cursor.getString(1)?.takeIf { it.isNotBlank() },
          ).distinct()
        } else {
          emptyList()
        }
      }
    }.getOrNull().orEmpty()

    for (candidate in queriedUris) {
      val parsed = runCatching { Uri.parse(candidate) }.getOrNull() ?: continue
      if (canOpenPhotoUri(parsed)) {
        return candidate
      }
    }

    val fallbackPhotoUri = Uri.withAppendedPath(contactUri, ContactsContract.Contacts.Photo.CONTENT_DIRECTORY)
    if (canOpenPhotoUri(fallbackPhotoUri)) {
      return fallbackPhotoUri.toString()
    }
    return null
  }

  private fun canOpenPhotoUri(uri: Uri): Boolean = runCatching {
    resolver.openInputStream(uri)?.use { stream ->
      stream.read() != -1
    } ?: false
  }.getOrDefault(false)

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
