package com.statustools.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

class SavedItem(
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val addedSec: Long,
    val durationMs: Long
)

/**
 * Everything the app keeps goes into the phone's gallery, in an album called
 * "Status Tools". The app needs no storage permission for this: Android lets
 * an app add media and manage the media it added.
 */
object Gallery {
    const val FOLDER = "Status Tools"

    private fun collection(video: Boolean): Uri =
        if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Creates a hidden, not-yet-finished gallery entry to write into. */
    fun createPending(ctx: Context, name: String, mime: String, video: Boolean): Uri {
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        val dir = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$FOLDER")
        values.put(MediaStore.MediaColumns.IS_PENDING, 1)
        return ctx.contentResolver.insert(collection(video), values)
            ?: throw java.io.IOException("Couldn't create a file in the gallery")
    }

    /** Makes a finished entry visible in the gallery. */
    fun publish(ctx: Context, uri: Uri) {
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        ctx.contentResolver.update(uri, values, null, null)
    }

    fun discard(ctx: Context, uri: Uri) {
        try {
            ctx.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            // Nothing more to do: the entry stays hidden and Android clears it later.
        }
    }

    fun exists(ctx: Context, uri: Uri): Boolean {
        return try {
            val c = ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
            val found = c != null && c.count > 0
            c?.close()
            found
        } catch (e: Exception) {
            false
        }
    }

    /** Everything this app has saved, newest first. */
    fun saved(ctx: Context): List<SavedItem> {
        val out = ArrayList<SavedItem>()
        for (video in listOf(true, false)) {
            val base = collection(video)
            val projection = if (video) {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.DURATION
                )
            } else {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_ADDED
                )
            }
            try {
                val c = ctx.contentResolver.query(
                    base,
                    projection,
                    MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    arrayOf("%$FOLDER%"),
                    null
                ) ?: continue
                while (c.moveToNext()) {
                    val uri = Uri.withAppendedPath(base, c.getLong(0).toString())
                    val name = c.getString(1) ?: "Untitled"
                    val duration = if (video && !c.isNull(3)) c.getLong(3) else 0L
                    out.add(SavedItem(uri, name, video, c.getLong(2), duration))
                }
                c.close()
            } catch (e: Exception) {
                // Leave this collection out; the other one may still load.
            }
        }
        out.sortByDescending { it.addedSec }
        return out
    }
}
