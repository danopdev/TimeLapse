package com.dan.timelapse.utils

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.IOException
import java.io.OutputStream

/**
 * Output file stored in the shared media collections through MediaStore (no storage permission needed).
 * The file stays hidden (pending) until [publish] is called.
 */
class MediaStoreOutput private constructor(
    private val context: Context,
    val uri: Uri
) {
    companion object {
        fun create(context: Context, isVideo: Boolean, name: String): MediaStoreOutput? {
            val ext = if (isVideo) Settings.EXT_VIDEO else Settings.EXT_PHOTO
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.$ext")
                put(MediaStore.MediaColumns.MIME_TYPE, if (isVideo) "video/mp4" else "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (isVideo) Settings.VIDEO_SAVE_FOLDER else Settings.PHOTO_SAVE_FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val collection = if (isVideo)
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

            val uri = try {
                context.contentResolver.insert(collection, values)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            } ?: return null

            return MediaStoreOutput(context, uri)
        }
    }

    fun openStream(): OutputStream? = context.contentResolver.openOutputStream(uri)

    // The system may rename the file to avoid overwriting an existing one
    fun displayName(): String {
        try {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return uri.lastPathSegment ?: ""
    }

    fun publish() {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (context.contentResolver.update(uri, values, null, null) != 1) {
            throw IOException("Could not publish output: $uri")
        }
    }

    fun discard() {
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
