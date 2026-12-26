package com.statustools.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

class VideoInfo(val name: String, val durationMs: Long, val frame: android.graphics.Bitmap?)

class Clip(val uri: Uri, val name: String, val startUs: Long, val endUs: Long)

class SplitResult(
    val title: String,
    val durationUs: Long,
    val limitSec: Int,
    /** True when a clip had to run longer than the limit (see [Splitter]). */
    val overLimit: Boolean,
    val dateMs: Long,
    val clips: List<Clip>
)

/**
 * Cuts a video into clips without re-encoding it, so it is fast and loses no
 * quality. A clip can only start on one of the video's key frames, so each
 * clip ends at the last key frame that keeps it within the limit. Clips are
 * therefore the chosen length or a little shorter. If a video has no key frame
 * inside the limit, that one clip runs to the next key frame and is longer.
 *
 * Clips are temporary. They are written to the app's private cache, shared
 * with other apps through a FileProvider, and removed by [clearClips].
 */
object Splitter {
    private const val AUTHORITY = "com.statustools.app.clips"

    private fun clipsDir(ctx: Context): File = File(ctx.cacheDir, "clips")

    /** Deletes every clip the app has made. */
    fun clearClips(ctx: Context) {
        val files = clipsDir(ctx).listFiles() ?: return
        for (f in files) f.delete()
    }

    fun split(ctx: Context, source: Uri, limitSec: Int, onProgress: (Int) -> Unit): SplitResult {
        val title = displayName(ctx, source) ?: "Video.mp4"
        val base = title.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).ifEmpty { "Video" }
        val dir = clipsDir(ctx)
        dir.mkdirs()
        clearClips(ctx)
        val limitUs = limitSec * 1_000_000L

        val video = MediaExtractor()
        var audio: MediaExtractor? = null
        val made = ArrayList<File>()
        try {
            video.setDataSource(ctx, source, null)
            val videoTrack = findTrack(video, "video/")
            if (videoTrack < 0) throw IOException("This file has no video in it.")
            video.selectTrack(videoTrack)
            val videoFormat = video.getTrackFormat(videoTrack)

            var audioFormat: MediaFormat? = null
            val a = MediaExtractor()
            a.setDataSource(ctx, source, null)
            val audioTrack = findTrack(a, "audio/")
            if (audioTrack >= 0) {
                a.selectTrack(audioTrack)
                audioFormat = a.getTrackFormat(audioTrack)
                audio = a
            } else {
                a.release()
            }

            val durationUs =
                if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) videoFormat.getLong(MediaFormat.KEY_DURATION)
                else 0L
            val rotation =
                if (videoFormat.containsKey("rotation-degrees")) videoFormat.getInteger("rotation-degrees")
                else 0

            // Work out where each clip starts.
            val starts = ArrayList<Long>()
            var overLimit = false
            video.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            var start = maxOf(video.sampleTime, 0L)
            starts.add(start)
            while (durationUs - start > limitUs) {
                video.seekTo(start + limitUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var next = video.sampleTime
                if (next <= start) {
                    // No key frame inside the limit: run on to the next one.
                    overLimit = true
                    video.seekTo(start + limitUs, MediaExtractor.SEEK_TO_NEXT_SYNC)
                    next = video.sampleTime
                    if (next <= start) break
                }
                starts.add(next)
                start = next
            }

            var bufferSize = 2 * 1024 * 1024
            if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                bufferSize = maxOf(bufferSize, videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            var buffer = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            val clips = ArrayList<Clip>()

            for (i in starts.indices) {
                onProgress(i + 1)
                val from = starts[i]
                val last = i == starts.size - 1
                val to = if (last) Long.MAX_VALUE else starts[i + 1]
                val name = base + " part " + (i + 1) + ".mp4"
                val file = File(dir, name)
                made.add(file)
                run {
                    val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    var started = false
                    try {
                        val videoOut = muxer.addTrack(videoFormat)
                        var audioOut = -1
                        val af = audioFormat
                        if (audio != null && af != null) {
                            audioOut = try {
                                muxer.addTrack(af)
                            } catch (e: Exception) {
                                -1 // a sound format MP4 can't hold: keep the picture, drop the sound
                            }
                        }
                        muxer.setOrientationHint(rotation)
                        muxer.start()
                        started = true

                        video.seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        audio?.seekTo(from, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        var videoDone = false
                        var audioDone = audioOut < 0 || audio == null
                        var wroteVideo = false

                        while (!videoDone || !audioDone) {
                            val vt = if (videoDone) Long.MAX_VALUE else video.sampleTime
                            if (!videoDone && vt < 0) {
                                videoDone = true
                                continue
                            }
                            val at = if (audioDone) Long.MAX_VALUE else audio!!.sampleTime
                            if (!audioDone && at < 0) {
                                audioDone = true
                                continue
                            }
                            val useVideo = !videoDone && (audioDone || vt <= at)
                            val ex = if (useVideo) video else audio!!
                            val t = if (useVideo) vt else at
                            val key = (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0

                            if (useVideo && key && t >= to) {
                                videoDone = true
                                continue
                            }
                            if (!useVideo && t >= to) {
                                audioDone = true
                                continue
                            }
                            if (t < from) {
                                ex.advance()
                                continue
                            }

                            val needed = ex.sampleSize
                            if (needed > buffer.capacity()) {
                                buffer = ByteBuffer.allocateDirect((needed + 1024 * 1024).toInt())
                            }
                            buffer.clear()
                            val size = ex.readSampleData(buffer, 0)
                            if (size < 0) {
                                if (useVideo) videoDone = true else audioDone = true
                                continue
                            }
                            info.set(0, size, t - from, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                            muxer.writeSampleData(if (useVideo) videoOut else audioOut, buffer, info)
                            if (useVideo) wroteVideo = true
                            ex.advance()
                        }

                        if (!wroteVideo) throw IOException("A clip came out empty.")
                        muxer.stop()
                        started = false
                    } finally {
                        if (started) {
                            try {
                                muxer.stop()
                            } catch (e: Exception) {
                                // The clip is incomplete; it is discarded below.
                            }
                        }
                        muxer.release()
                    }
                }

                clips.add(Clip(FileProvider.getUriForFile(ctx, AUTHORITY, file), name, from, if (last) maxOf(durationUs, from) else to))
            }

            return SplitResult(title, durationUs, limitSec, overLimit, System.currentTimeMillis(), clips)
        } catch (e: Exception) {
            for (f in made) f.delete()
            throw e
        } finally {
            video.release()
            audio?.release()
        }
    }

    /** Reads what the preview screen shows: the name, the length and one frame. Call off the main thread. */
    fun describe(ctx: Context, source: Uri): VideoInfo {
        val name = displayName(ctx, source) ?: "Video.mp4"
        var duration = 0L
        var frame: android.graphics.Bitmap? = null
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, source)
            duration = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            frame = r.getScaledFrameAtTime(-1L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1080, 1080)
        } catch (e: Exception) {
            // The preview shows what could be read; splitting reports its own errors.
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
        return VideoInfo(name, duration, frame)
    }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun displayName(ctx: Context, uri: Uri): String? {
        return try {
            val c = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            var name: String? = null
            if (c != null) {
                if (c.moveToFirst()) name = c.getString(0)
                c.close()
            }
            name
        } catch (e: Exception) {
            null
        }
    }
}
