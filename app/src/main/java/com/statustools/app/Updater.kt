package com.statustools.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class UpdateInfo(val build: Int, val url: String)

/**
 * Looks for a newer build on the project's GitHub releases page and installs
 * it. Android only accepts the download if it is signed with the same key as
 * the installed app, and it always asks the user to confirm.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/christian-codez/status-tools/releases/latest"
    const val ACTION_INSTALL_STATUS = "com.statustools.app.INSTALL_STATUS"

    fun currentBuild(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()

    fun versionName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0"

    /** Returns the newer build, or null when this one is the latest. Needs the network: call off the main thread. */
    fun check(ctx: Context): UpdateInfo? {
        val conn = URL(LATEST).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) throw IOException("GitHub answered " + conn.responseCode)
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(body)
            val build = release.optString("tag_name").substringAfter("build-", "").toIntOrNull() ?: return null
            if (build <= currentBuild(ctx)) return null
            val assets = release.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk")) {
                    return UpdateInfo(build, asset.getString("browser_download_url"))
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the build and hands it to Android's installer. The result comes
     * back to [MainActivity] as an intent with [ACTION_INSTALL_STATUS]. Call off
     * the main thread.
     */
    fun downloadAndInstall(activity: Activity, info: UpdateInfo, onProgress: (Int) -> Unit) {
        val conn = URL(info.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        val installer = activity.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(activity.packageName)
        val session = installer.openSession(installer.createSession(params))
        try {
            if (conn.responseCode != 200) throw IOException("The download answered " + conn.responseCode)
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                session.openWrite("update.apk", 0, if (total > 0) total else -1).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != shown) {
                                shown = percent
                                onProgress(percent)
                            }
                        }
                    }
                    session.fsync(out)
                }
            }
            val intent = Intent(activity, MainActivity::class.java).setAction(ACTION_INSTALL_STATUS)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
            val result = PendingIntent.getActivity(activity, 0, intent, flags)
            session.commit(result.intentSender)
        } catch (e: Exception) {
            session.abandon()
            throw e
        } finally {
            session.close()
            conn.disconnect()
        }
    }
}
