package com.statustools.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class StatusItem(val uri: Uri, val name: String, val mime: String, val modified: Long) {
    val isVideo: Boolean get() = mime.startsWith("video/")
}

/**
 * Reads the folder where WhatsApp keeps statuses you have viewed. The user
 * grants access to that one folder through Android's folder picker; the app
 * can read nothing else.
 */
object Statuses {
    private const val AUTHORITY = "com.android.externalstorage.documents"
    private const val STATUS_PATH = "primary:Android/media/com.whatsapp/WhatsApp/Media/.Statuses"

    /** Where the folder picker should open. */
    fun suggestedFolder(): Uri = DocumentsContract.buildDocumentUri(AUTHORITY, STATUS_PATH)

    fun list(ctx: Context, tree: Uri): List<StatusItem> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        var items = children(ctx, tree, rootId, null)
        if (items.none { it.mime.startsWith("video/") || it.mime.startsWith("image/") }) {
            // The user may have picked the folder above ".Statuses": look one level down.
            val inner = ArrayList<String>()
            children(ctx, tree, rootId, inner)
            if (inner.isNotEmpty()) items = children(ctx, tree, inner[0], null)
        }
        return items.filter { it.mime.startsWith("video/") || it.mime.startsWith("image/") }
            .sortedByDescending { it.modified }
    }

    /** Lists one folder. When [statusFolders] is given, it collects ".Statuses" subfolders instead. */
    private fun children(ctx: Context, tree: Uri, parentId: String, statusFolders: MutableList<String>?): List<StatusItem> {
        val out = ArrayList<StatusItem>()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val c = ctx.contentResolver.query(
            uri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null, null, null
        ) ?: return out
        try {
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: ""
                val mime = c.getString(2) ?: ""
                if (statusFolders != null) {
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR && name == ".Statuses") statusFolders.add(id)
                    continue
                }
                val modified = if (c.isNull(3)) 0L else c.getLong(3)
                out.add(StatusItem(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, mime, modified))
            }
        } finally {
            c.close()
        }
        return out
    }

    /** Copies one status into the gallery. */
    fun save(ctx: Context, item: StatusItem, index: Int) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = item.name.substringAfterLast('.', if (item.isVideo) "mp4" else "jpg")
        val name = "Status_" + stamp + "_" + (index + 1) + "." + ext
        val out = Gallery.createPending(ctx, name, item.mime, item.isVideo)
        try {
            val input = ctx.contentResolver.openInputStream(item.uri) ?: throw IOException("Couldn't read the status")
            input.use { src ->
                val output = ctx.contentResolver.openOutputStream(out) ?: throw IOException("Couldn't write to the gallery")
                output.use { dst -> src.copyTo(dst) }
            }
            Gallery.publish(ctx, out)
        } catch (e: Exception) {
            Gallery.discard(ctx, out)
            throw e
        }
    }
}

class Thumb(val bitmap: Bitmap?, val durationMs: Long)

/** Loads small preview pictures off the main thread and remembers recent ones. */
class Thumbs(private val ctx: Context) {
    private val cache = LruCache<String, Thumb>(60)
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /**
     * Puts a preview of [uri] into [into]. [fromGallery] is true for items the
     * app saved, false for files in the statuses folder.
     */
    fun load(uri: Uri, video: Boolean, fromGallery: Boolean, into: ImageView, onLoaded: (Thumb) -> Unit) {
        val key = uri.toString()
        into.tag = key
        val hit = cache.get(key)
        if (hit != null) {
            into.setImageBitmap(hit.bitmap)
            onLoaded(hit)
            return
        }
        into.setImageDrawable(null)
        pool.execute {
            val thumb = decode(uri, video, fromGallery)
            cache.put(key, thumb)
            main.post {
                if (into.tag == key) {
                    into.setImageBitmap(thumb.bitmap)
                    onLoaded(thumb)
                }
            }
        }
    }

    private fun decode(uri: Uri, video: Boolean, fromGallery: Boolean): Thumb {
        try {
            if (fromGallery) {
                return Thumb(ctx.contentResolver.loadThumbnail(uri, Size(320, 320), null), 0L)
            }
            if (video) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(ctx, uri)
                    val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val frame = r.getScaledFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320)
                    return Thumb(frame, duration)
                } finally {
                    r.release()
                }
            }
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val bitmap = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            return Thumb(bitmap, 0L)
        } catch (e: Exception) {
            return Thumb(null, 0L)
        }
    }
}
