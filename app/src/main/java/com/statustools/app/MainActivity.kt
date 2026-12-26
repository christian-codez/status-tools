package com.statustools.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private class NavItem(val pill: View, val icon: ImageView, val text: TextView)

    private lateinit var content: FrameLayout
    private lateinit var navBar: View
    private lateinit var prefs: SharedPreferences
    private lateinit var thumbs: Thumbs
    private val navItems = ArrayList<NavItem>()
    private val worker = Executors.newSingleThreadExecutor()
    private val net = Executors.newSingleThreadExecutor()

    private var tab = 0

    /** True on the preview, splitting and clips screens, where the tab bar is hidden. */
    private var inFlow = false
    private var busy = false

    // Statuses tab
    private val selected = LinkedHashSet<String>()
    private var showVideos = true

    // Saved tab
    private val savedSelected = LinkedHashSet<String>()
    private var savedSelecting = false

    // Updates
    private var update: UpdateInfo? = null
    private var updating = false
    private var updateStatus: String? = null
    private var updateLabel: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("app", MODE_PRIVATE)
        thumbs = Thumbs(applicationContext)
        Fonts.load(assets)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = DoodleDrawable(this)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        navBar = buildNav()
        root.addView(navBar, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        Splitter.clearClips(this) // clips left behind if the app was killed
        showTab(0)
        handleInstallStatus(intent)
        checkForUpdate(true)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) Splitter.clearClips(applicationContext)
        worker.shutdown()
        net.shutdown()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleInstallStatus(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) return
        if (inFlow || tab != 0) showTab(0) else super.onBackPressed()
    }

    // ---------------------------------------------------------------- navigation and shared pieces

    private fun buildNav(): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        val line = View(this)
        line.setBackgroundColor(C.LINE)
        wrap.addView(line, LinearLayout.LayoutParams(MATCH, dp(1)))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(C.NAV)
        val icons = intArrayOf(R.drawable.ic_split, R.drawable.ic_status, R.drawable.ic_saved)
        val names = arrayOf("Split", "Statuses", "Saved")
        for (i in names.indices) {
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            item.isClickable = true
            item.isFocusable = true
            item.contentDescription = names[i]
            item.setOnClickListener { if (!busy) showTab(i) }
            val pill = FrameLayout(this)
            val iv = icon(icons[i], C.MUTED)
            pill.addView(iv, FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER))
            val tv = label(names[i], 12f, C.MUTED)
            item.addView(pill, LinearLayout.LayoutParams(dp(56), dp(30)))
            item.addView(tv, lin(WRAP, WRAP, top = 5))
            bar.addView(item, LinearLayout.LayoutParams(0, MATCH, 1f))
            navItems.add(NavItem(pill, iv, tv))
        }
        wrap.addView(bar, LinearLayout.LayoutParams(MATCH, dp(76)))
        return wrap
    }

    private fun showTab(index: Int) {
        if (inFlow) Splitter.clearClips(this) // clips are temporary: leaving the flow removes them
        tab = index
        inFlow = false
        navBar.visibility = View.VISIBLE
        for (i in navItems.indices) {
            val on = i == index
            val item = navItems[i]
            item.pill.background = if (on) box(C.NAV_ON, 15) else null
            item.icon.setColorFilter(if (on) C.MINT else C.MUTED)
            item.text.setTextColor(if (on) C.TEXT else C.MUTED)
            item.text.typeface = Fonts.text(if (on) 600 else 500)
        }
        setContent(
            when (index) {
                0 -> homeScreen()
                1 -> statusScreen()
                else -> savedScreen()
            }
        )
    }

    private fun enterFlow() {
        inFlow = true
        navBar.visibility = View.GONE
    }

    private fun setContent(view: View) {
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(160L).start()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun alert(title: String, message: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun backButton(onClick: () -> Unit): View {
        val b = icon(R.drawable.ic_back, C.TEXT)
        b.setPadding(dp(11), dp(11), dp(11), dp(11))
        b.background = pressable(box(Color.TRANSPARENT, 22))
        b.isClickable = true
        b.isFocusable = true
        b.contentDescription = "Back"
        b.setOnClickListener { onClick() }
        return b
    }

    /** The 30 / 60 / 90 second control. Returns the view and a function that marks one option as chosen. */
    private fun segmented(onPick: (Int) -> Unit): Pair<View, (Int) -> Unit> {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.HORIZONTAL
        wrap.background = box(C.CARD, 26)
        wrap.setPadding(dp(4), dp(4), dp(4), dp(4))
        val options = intArrayOf(30, 60, 90)
        val views = ArrayList<TextView>()
        for (seconds in options) {
            val t = label("$seconds s", 15f, C.MUTED, true)
            t.gravity = Gravity.CENTER
            t.isClickable = true
            t.isFocusable = true
            t.setOnClickListener { onPick(seconds) }
            wrap.addView(t, LinearLayout.LayoutParams(0, dp(44), 1f))
            views.add(t)
        }
        val mark: (Int) -> Unit = { current ->
            for (i in options.indices) {
                val on = options[i] == current
                views[i].background = if (on) box(C.SURFACE, 22) else null
                views[i].setTextColor(if (on) C.TEXT else C.MUTED)
                views[i].contentDescription = "" + options[i] + " seconds" + if (on) ", selected" else ""
            }
        }
        return Pair(wrap, mark)
    }

    /** How a video of [totalSec] seconds divides into clips of at most [limit] seconds. */
    private fun slices(totalSec: Float, limit: Int): List<Float> {
        val out = ArrayList<Float>()
        var t = 0f
        while (t < totalSec - 0.5f && out.size < 600) {
            out.add(minOf(limit.toFloat(), totalSec - t))
            t += limit
        }
        if (out.isEmpty()) out.add(1f)
        return out
    }

    // ---------------------------------------------------------------- 1. split a video

    private fun homeScreen(): View {
        val col = column(24, 20, 24, 12)

        updateLabel = null
        val available = update
        if (available != null) {
            val banner = column(16, 14, 16, 14)
            banner.background = box(C.ACCENT_DIM, 20, C.ACCENT, 1)
            banner.addView(label("Update available", 15f, C.TEXT, true))
            val status = label(
                updateStatus ?: ("Build " + available.build + " is ready. You have build " + Updater.currentBuild(this) + "."),
                13f, C.TEXT
            )
            banner.addView(status, lin(MATCH, WRAP, top = 4))
            updateLabel = status
            if (!updating) {
                banner.addView(pill("Update now", 0) { startUpdate(available) }.view, lin(MATCH, WRAP, top = 12))
            }
            col.addView(banner, lin(MATCH, WRAP, bottom = 20))
        }

        val brand = LinearLayout(this)
        brand.orientation = LinearLayout.HORIZONTAL
        brand.gravity = Gravity.CENTER_VERTICAL
        brand.addView(icon(R.drawable.ic_status, C.MINT), LinearLayout.LayoutParams(dp(24), dp(24)))
        brand.addView(label("Status Tools", 15f, C.TEXT, true), lin(WRAP, WRAP, left = 10))
        col.addView(brand)

        col.addView(headline("Cut a long video into status-sized clips.", 34f), lin(MATCH, WRAP, top = 26))

        col.addView(label("Clip length", 15f, C.TEXT, true), lin(MATCH, WRAP, top = 28))
        var mark: (Int) -> Unit = { }
        val control = segmented { seconds ->
            prefs.edit().putInt("limit", seconds).apply()
            mark(seconds)
        }
        mark = control.second
        col.addView(control.first, lin(MATCH, WRAP, top = 10))
        col.addView(label("Match WhatsApp's current status limit.", 13f, C.MUTED), lin(MATCH, WRAP, top = 10))
        mark(prefs.getInt("limit", 60))

        col.addView(pill("Choose a video", R.drawable.ic_video) { pickVideo() }.view, lin(MATCH, WRAP, top = 26))
        val note = label("Clips stay on your phone and are deleted after you post.", 12f, C.MUTED)
        note.gravity = Gravity.CENTER
        note.maxLines = 1
        // Stays on one line: it shrinks a little on narrow phones instead of wrapping.
        note.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        col.addView(note, lin(MATCH, dp(20), top = 12, left = -16, right = -16))

        col.addView(View(this), lin(MATCH, 0, 1f))
        val foot = LinearLayout(this)
        foot.orientation = LinearLayout.HORIZONTAL
        foot.gravity = Gravity.CENTER
        foot.addView(label("Version " + Updater.versionName(this), 12f, C.MUTED))
        val check = label("Check for updates", 12f, C.MUTED)
        check.paintFlags = check.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        check.gravity = Gravity.CENTER
        check.isClickable = true
        check.isFocusable = true
        check.setOnClickListener { checkForUpdate(false) }
        foot.addView(check, lin(WRAP, dp(44), left = 12))
        col.addView(foot, lin(MATCH, WRAP, top = 12))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(col)
        return scroll
    }

    private fun pickVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "video/*"
        try {
            startActivityForResult(intent, REQ_VIDEO)
        } catch (e: ActivityNotFoundException) {
            toast("No file picker is available on this phone.")
        }
    }

    // ---------------------------------------------------------------- 2. preview the video

    private fun previewScreen(source: Uri) {
        enterFlow()
        val col = column(24, 12, 24, 20)
        col.addView(backButton { showTab(0) }, lin(dp(44), dp(44), left = -12))

        val poster = FrameLayout(this)
        poster.background = box(C.POSTER, 20)
        poster.clipToOutline = true
        val frame = ImageView(this)
        frame.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.addView(frame, FrameLayout.LayoutParams(MATCH, MATCH))
        val play = icon(R.drawable.ic_play, C.TEXT)
        play.background = pressable(oval(C.SCRIM))
        play.setPadding(dp(20), dp(20), dp(20), dp(20))
        play.isClickable = true
        play.isFocusable = true
        play.contentDescription = "Play the video"
        play.setOnClickListener { openItem(source, "video/*") }
        poster.addView(play, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        val length = label("", 13f, C.TEXT, true)
        length.background = box(C.SCRIM, 8)
        length.setPadding(dp(8), dp(3), dp(8), dp(3))
        length.visibility = View.GONE
        val lengthParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END)
        lengthParams.setMargins(0, 0, dp(12), dp(12))
        poster.addView(length, lengthParams)
        col.addView(poster, lin(MATCH, 0, 1f, top = 8))

        val title = headline("Reading the video", 26f)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        col.addView(title, lin(MATCH, WRAP, top = 16))
        val summary = label("", 14f, C.MUTED)
        col.addView(summary, lin(MATCH, WRAP, top = 4))

        val strip = StripView(this, true)
        col.addView(strip, lin(MATCH, dp(44), top = 16))

        var durationMs = 0L
        var mark: (Int) -> Unit = { }
        fun refresh() {
            val limit = prefs.getInt("limit", 60)
            mark(limit)
            if (durationMs <= 0L) {
                strip.setParts(listOf(1f))
                return
            }
            val parts = slices(durationMs / 1000f, limit)
            strip.setParts(parts)
            summary.text = fmtDuration(durationMs * 1000L) + ". It will be cut into about " + parts.size +
                (if (parts.size == 1) " clip" else " clips") + " of up to " + limit + " s."
        }
        val control = segmented { seconds ->
            prefs.edit().putInt("limit", seconds).apply()
            refresh()
        }
        mark = control.second
        col.addView(control.first, lin(MATCH, WRAP, top = 16))

        col.addView(pill("Split into clips", R.drawable.ic_split) { if (!busy) startSplit(source) }.view, lin(MATCH, WRAP, top = 24))
        col.addView(textButton("Choose a different video", C.TEXT) { pickVideo() }, lin(MATCH, WRAP, top = 8))
        refresh()
        setContent(col)

        val app = applicationContext
        worker.execute {
            val info = Splitter.describe(app, source)
            runOnUiThread {
                title.text = info.name
                durationMs = info.durationMs
                if (info.frame != null) frame.setImageBitmap(info.frame)
                if (info.durationMs > 0L) {
                    length.text = fmtClock(info.durationMs * 1000L)
                    length.visibility = View.VISIBLE
                } else {
                    summary.text = "Couldn't read this video's length. You can still try to split it."
                }
                refresh()
            }
        }
    }

    private fun startSplit(source: Uri) {
        busy = true
        enterFlow()
        val col = column(24, 24, 24, 24)
        col.gravity = Gravity.CENTER
        col.addView(ProgressBar(this), LinearLayout.LayoutParams(dp(48), dp(48)))
        col.addView(headline("Splitting your video", 24f), lin(WRAP, WRAP, top = 20))
        val progress = label("Reading the video", 14f, C.MUTED)
        col.addView(progress, lin(WRAP, WRAP, top = 6))
        setContent(col)

        val limit = prefs.getInt("limit", 60)
        val app = applicationContext
        worker.execute {
            try {
                val result = Splitter.split(app, source, limit) { part ->
                    runOnUiThread { progress.text = "Writing part $part" }
                }
                runOnUiThread {
                    busy = false
                    if (!isDestroyed) clipsScreen(result)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false
                    if (!isDestroyed) {
                        showTab(0)
                        alert("Couldn't split this video", e.message ?: "The video is in a format this phone can't cut.")
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- 3. clips ready

    private fun clipsScreen(r: SplitResult) {
        enterFlow()
        val col = column(24, 12, 24, 20)
        col.addView(backButton { showTab(0) }, lin(dp(44), dp(44), left = -12))

        val title = headline(r.title, 28f)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        col.addView(title, lin(MATCH, WRAP, top = 8))
        val count = r.clips.size
        val summary = (if (r.durationUs > 0) fmtDuration(r.durationUs) + ", cut into " else "Cut into ") +
            count + (if (count == 1) " clip" else " clips") + " of up to " + r.limitSec + " s"
        col.addView(label(summary, 14f, C.MUTED), lin(MATCH, WRAP, top = 6))
        if (r.overLimit) {
            col.addView(
                label("At least one clip is longer than " + r.limitSec + " s, because this video has too few points where it can be cut cleanly.", 13f, C.TEXT),
                lin(MATCH, WRAP, top = 8)
            )
        }

        val strip = StripView(this, false)
        val parts = ArrayList<Float>()
        for (c in r.clips) parts.add(maxOf(c.endUs - c.startUs, 500_000L) / 1_000_000f)
        strip.setParts(parts)
        col.addView(strip, lin(MATCH, dp(44), top = 20))

        // The clips as a three-across grid, like Statuses and Saved. Each tile shows a frame from its clip.
        val list = column(0, 0, 0, 0)
        var line: LinearLayout? = null
        for (i in r.clips.indices) {
            val clip = r.clips[i]
            if (i % 3 == 0) {
                val made = LinearLayout(this)
                made.orientation = LinearLayout.HORIZONTAL
                list.addView(made, lin(MATCH, dp(156), top = if (i == 0) 0 else 6))
                line = made
            }
            val tile = FrameLayout(this)
            tile.background = box(C.RAMP[i % C.RAMP.size], 10)
            tile.clipToOutline = true
            tile.isClickable = true
            tile.isFocusable = true
            tile.contentDescription = "Play part " + (i + 1) + ", " + fmtClock(clip.startUs) + " to " + fmtClock(clip.endUs)
            tile.setOnClickListener { openItem(clip.uri, "video/mp4") }

            val image = ImageView(this)
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            tile.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
            thumbs.load(clip.uri, true, false, image) { }

            val part = label("Part " + (i + 1), 13f, C.PALE, true)
            part.background = box(C.SCRIM, 6)
            part.setPadding(dp(6), dp(2), dp(6), dp(2))
            val partParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
            partParams.setMargins(dp(6), dp(6), 0, 0)
            tile.addView(part, partParams)

            val range = label(fmtClock(clip.startUs) + " to " + fmtClock(clip.endUs), 12f, C.TEXT, true)
            range.maxLines = 1
            range.background = box(C.SCRIM, 6)
            range.setPadding(dp(6), dp(2), dp(6), dp(2))
            val rangeParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
            rangeParams.setMargins(dp(6), 0, 0, dp(6))
            tile.addView(range, rangeParams)

            val play = icon(R.drawable.ic_play, C.TEXT)
            play.background = oval(C.SCRIM)
            play.setPadding(dp(14), dp(14), dp(14), dp(14))
            tile.addView(play, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))

            val p = LinearLayout.LayoutParams(0, MATCH, 1f)
            if (i % 3 != 0) p.leftMargin = dp(6)
            line?.addView(tile, p)
        }
        // Fill the last row so its tiles keep the same width as the others.
        val spare = (3 - r.clips.size % 3) % 3
        for (k in 0 until spare) {
            val p = LinearLayout.LayoutParams(0, MATCH, 1f)
            p.leftMargin = dp(6)
            line?.addView(View(this), p)
        }
        val scroll = ScrollView(this)
        scroll.addView(list)
        col.addView(scroll, lin(MATCH, 0, 1f, top = 12))

        val notice = LinearLayout(this)
        notice.orientation = LinearLayout.HORIZONTAL
        notice.addView(icon(R.drawable.ic_clock, C.MUTED), lin(dp(16), dp(16), top = 1))
        notice.addView(
            label("Temporary. Deleted as soon as you leave.", 13f, C.MUTED).also { it.maxLines = 1 },
            lin(0, WRAP, 1f, left = 10)
        )
        col.addView(notice, lin(MATCH, WRAP, top = 14))

        val uris = ArrayList<Uri>()
        for (c in r.clips) uris.add(c.uri)
        col.addView(pill("Post all to status", 0) { shareItems(uris, "video/*", true) }.view, lin(MATCH, WRAP, top = 16))
        col.addView(textButton("Share with another app", C.TEXT) { shareItems(uris, "video/*", false) }, lin(MATCH, WRAP, top = 8))
        setContent(col)
    }

    // ---------------------------------------------------------------- tiles shared by Statuses and Saved

    private class Tile(val root: FrameLayout, val image: ImageView, val badge: TextView, val mark: ImageView)

    private fun newTile(): Tile {
        val root = FrameLayout(this)
        root.background = box(C.SURFACE, 10)
        root.clipToOutline = true
        val image = ImageView(this)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        root.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
        val badge = label("", 12f, C.TEXT, true)
        badge.background = box(C.SCRIM, 6)
        badge.setPadding(dp(6), dp(2), dp(6), dp(2))
        val badgeParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
        badgeParams.setMargins(dp(6), 0, 0, dp(6))
        root.addView(badge, badgeParams)
        val mark = ImageView(this)
        mark.setImageResource(R.drawable.ic_check)
        mark.setPadding(dp(4), dp(4), dp(4), dp(4))
        val markParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END)
        markParams.setMargins(0, dp(8), dp(8), 0)
        root.addView(mark, markParams)
        return Tile(root, image, badge, mark)
    }

    private fun bindTile(t: Tile, on: Boolean, showMark: Boolean) {
        t.root.foreground = if (on) box(Color.TRANSPARENT, 10, C.MINT, 2) else null
        t.mark.visibility = if (showMark) View.VISIBLE else View.GONE
        if (on) {
            t.mark.background = oval(C.MINT)
            t.mark.setColorFilter(C.BG)
        } else {
            t.mark.background = oval(Color.argb(90, 11, 20, 26), Color.argb(191, 233, 237, 239), dp(2) * 3 / 4)
            t.mark.setColorFilter(Color.TRANSPARENT)
        }
    }

    private fun showDuration(t: Tile, ms: Long) {
        if (ms > 0) {
            t.badge.text = fmtClock(ms * 1000L)
            t.badge.visibility = View.VISIBLE
        } else {
            t.badge.visibility = View.GONE
        }
    }

    // ---------------------------------------------------------------- 4. save statuses

    private fun statusScreen(): View {
        val col = column(16, 20, 16, 0)

        val saved = prefs.getString("tree", null)
        val tree = if (saved == null) null else Uri.parse(saved)
        val allowed = tree != null && contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
        if (tree == null || !allowed) {
            col.setPadding(dp(24), dp(20), dp(24), dp(20))
            col.addView(headline("Statuses", 30f))
            col.addView(
                label("To show the statuses you've viewed, allow access to WhatsApp's statuses folder. The folder picker opens on it: tap \"Use this folder\", then \"Allow\".", 15f, C.TEXT),
                lin(MATCH, WRAP, top = 10)
            )
            col.addView(pill("Allow access", 0) { pickFolder() }.view, lin(MATCH, WRAP, top = 24))
            col.addView(
                label("If the picker opens somewhere else, go to Android, media, com.whatsapp, WhatsApp, Media, then .Statuses. You may need to turn on \"Show hidden files\" in the picker's menu.", 13f, C.MUTED),
                lin(MATCH, WRAP, top = 14)
            )
            return col
        }

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(headline("Statuses", 30f), lin(0, WRAP, 1f))
        head.addView(textButton("Folder", C.MINT) { pickFolder() })
        col.addView(head, lin(MATCH, WRAP, left = 8, right = 8))
        col.addView(
            label("Ones you have viewed in WhatsApp. Tap to select.", 14f, C.MUTED),
            lin(MATCH, WRAP, top = 2, left = 8, right = 8)
        )

        // Videos / Photos tabs with an underline on the active one.
        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        val tabLabels = ArrayList<TextView>()
        val tabLines = ArrayList<View>()
        for (i in 0..1) {
            val one = LinearLayout(this)
            one.orientation = LinearLayout.VERTICAL
            one.isClickable = true
            one.isFocusable = true
            val t = label("", 15f, C.MUTED, true)
            t.gravity = Gravity.CENTER_VERTICAL
            one.addView(t, LinearLayout.LayoutParams(WRAP, dp(42)))
            val underline = View(this)
            one.addView(underline, LinearLayout.LayoutParams(MATCH, dp(2)))
            tabs.addView(one, lin(WRAP, WRAP, left = if (i == 0) 0 else 24))
            tabLabels.add(t)
            tabLines.add(underline)
        }
        col.addView(tabs, lin(MATCH, WRAP, top = 12, left = 8, right = 8))
        val rule = View(this)
        rule.setBackgroundColor(C.LINE)
        col.addView(rule, lin(MATCH, dp(1), left = 8, right = 8))

        val empty = label("", 14f, C.MUTED)
        empty.gravity = Gravity.CENTER
        val grid = GridView(this)
        grid.numColumns = 3
        grid.horizontalSpacing = dp(6)
        grid.verticalSpacing = dp(6)
        grid.selector = ColorDrawable(Color.TRANSPARENT)
        grid.clipToPadding = false
        grid.setPadding(0, dp(14), 0, dp(84))
        val holder = FrameLayout(this)
        holder.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        val emptyParams = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER)
        emptyParams.setMargins(dp(24), 0, dp(24), 0)
        holder.addView(empty, emptyParams)

        var all: List<StatusItem> = emptyList()
        var loaded = false
        val save = pill("", R.drawable.ic_saved) {
            val chosen = all.filter { selected.contains(it.uri.toString()) }
            if (chosen.isNotEmpty() && !busy) saveStatuses(chosen)
        }
        save.view.elevation = dp(8).toFloat()
        save.view.minimumHeight = dp(52)
        val saveParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        saveParams.setMargins(0, 0, 0, dp(16))
        holder.addView(save.view, saveParams)
        col.addView(holder, lin(MATCH, 0, 1f))

        val adapter = StatusAdapter()
        grid.adapter = adapter

        fun refresh() {
            val videos = all.count { it.isVideo }
            val counts = intArrayOf(videos, all.size - videos)
            val names = arrayOf("Videos", "Photos")
            for (i in 0..1) {
                val on = (i == 0) == showVideos
                tabLabels[i].text = names[i] + (if (loaded) "  " + counts[i] else "")
                tabLabels[i].setTextColor(if (on) C.TEXT else C.MUTED)
                tabLines[i].setBackgroundColor(if (on) C.MINT else Color.TRANSPARENT)
            }
            adapter.items = all.filter { it.isVideo == showVideos }
            adapter.notifyDataSetChanged()
            empty.text = when {
                !loaded -> "Looking for statuses"
                adapter.items.isEmpty() -> "Nothing here yet. Open WhatsApp, view some statuses, then come back."
                else -> ""
            }
            val n = selected.size
            save.view.visibility = if (n == 0) View.GONE else View.VISIBLE
            save.text.text = "Save $n to gallery"
        }

        (tabLabels[0].parent as View).setOnClickListener { showVideos = true; refresh() }
        (tabLabels[1].parent as View).setOnClickListener { showVideos = false; refresh() }
        grid.setOnItemClickListener { _, _, position, _ ->
            val key = adapter.items[position].uri.toString()
            if (!selected.remove(key)) selected.add(key)
            refresh()
        }

        refresh()
        val app = applicationContext
        worker.execute {
            val found = try {
                Statuses.list(app, tree)
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread {
                all = found
                loaded = true
                val present = HashSet<String>()
                for (item in found) present.add(item.uri.toString())
                selected.retainAll(present)
                refresh()
            }
        }
        return col
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Statuses.suggestedFolder())
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            startActivityForResult(intent, REQ_FOLDER)
        } catch (e: ActivityNotFoundException) {
            toast("No folder picker is available on this phone.")
        }
    }

    private fun saveStatuses(items: List<StatusItem>) {
        busy = true
        val app = applicationContext
        worker.execute {
            var done = 0
            for (i in items.indices) {
                try {
                    Statuses.save(app, items[i], i)
                    done++
                } catch (e: Exception) {
                    // Counted as not saved; reported below.
                }
            }
            val saved = done
            runOnUiThread {
                busy = false
                selected.clear()
                val failed = items.size - saved
                toast(
                    "Saved " + saved + (if (saved == 1) " item" else " items") + " to your gallery" +
                        (if (failed > 0) ". $failed couldn't be saved." else ".")
                )
                if (!isDestroyed && tab == 1 && !inFlow) showTab(1)
            }
        }
    }

    private inner class StatusAdapter : BaseAdapter() {
        var items: List<StatusItem> = emptyList()

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val tile: Tile
            if (convertView != null) {
                tile = convertView.tag as Tile
            } else {
                tile = newTile()
                tile.root.layoutParams = AbsListView.LayoutParams(MATCH, dp(156))
                tile.root.tag = tile
            }
            val item = items[position]
            val on = selected.contains(item.uri.toString())
            bindTile(tile, on, true)
            tile.root.contentDescription = (if (item.isVideo) "Video " else "Photo ") + (position + 1) + if (on) ", selected" else ""
            tile.badge.visibility = View.GONE
            thumbs.load(item.uri, item.isVideo, false, tile.image) { thumb -> showDuration(tile, thumb.durationMs) }
            return tile.root
        }
    }

    // ---------------------------------------------------------------- 5. saved

    /** One line of the Saved list: a day heading, or up to three tiles. */
    private class SavedRow(val heading: String?, val items: List<SavedItem>)

    private class TileLine(val tiles: List<Tile>)

    private fun savedRows(items: List<SavedItem>): List<SavedRow> {
        val rows = ArrayList<SavedRow>()
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US)
        var lastDay = ""
        var pending = ArrayList<SavedItem>()
        fun flush() {
            if (pending.isNotEmpty()) rows.add(SavedRow(null, pending))
            pending = ArrayList()
        }
        for (item in items) {
            val ms = item.addedSec * 1000L
            val day = dayKey.format(Date(ms))
            if (day != lastDay) {
                flush()
                lastDay = day
                val name = when {
                    DateUtils.isToday(ms) -> "Today"
                    DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
                    else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))
                }
                rows.add(SavedRow(name, emptyList()))
            }
            pending.add(item)
            if (pending.size == 3) flush()
        }
        flush()
        return rows
    }

    private fun savedScreen(): View {
        val col = column(16, 20, 16, 0)
        val items = Gallery.saved(this)
        val present = HashSet<String>()
        for (item in items) present.add(item.uri.toString())
        savedSelected.retainAll(present)
        if (items.isEmpty()) savedSelecting = false

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(headline("Saved", 30f), lin(0, WRAP, 1f))
        val mode = textButton("", C.MINT) { }
        if (items.isNotEmpty()) head.addView(mode)
        col.addView(head, lin(MATCH, WRAP, left = 8, right = 8))
        col.addView(
            label("Statuses you have saved. Also in your gallery, in the " + Gallery.FOLDER + " album.", 14f, C.MUTED),
            lin(MATCH, WRAP, top = 2, left = 8, right = 8)
        )

        if (items.isEmpty()) {
            val empty = label("Nothing saved yet. Statuses you save appear here.", 14f, C.MUTED)
            empty.gravity = Gravity.CENTER
            col.addView(empty, lin(MATCH, 0, 1f, left = 24, right = 24))
            return col
        }

        fun chosen(): List<SavedItem> = items.filter { savedSelected.contains(it.uri.toString()) }

        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.clipToPadding = false
        list.setPadding(0, dp(8), 0, dp(96))
        val holder = FrameLayout(this)
        holder.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.background = box(C.CARD, 34)
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        bar.elevation = dp(8).toFloat()
        val share = label("", 15f, C.TEXT, true)
        val delete = label("", 15f, C.DANGER, true)
        share.background = pressable(box(C.SURFACE, 26))
        delete.background = pressable(box(C.DANGER_BG, 26))
        for (b in listOf(share, delete)) {
            b.gravity = Gravity.CENTER
            b.isClickable = true
            b.isFocusable = true
        }
        bar.addView(share, LinearLayout.LayoutParams(0, dp(52), 1f))
        val deleteParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        deleteParams.leftMargin = dp(8)
        bar.addView(delete, deleteParams)
        val barParams = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM)
        barParams.setMargins(0, 0, 0, dp(12))
        holder.addView(bar, barParams)
        col.addView(holder, lin(MATCH, 0, 1f))

        var adapter: SavedAdapter? = null
        fun refresh() {
            val n = savedSelected.size
            mode.text = if (savedSelecting) "Done" else "Select"
            bar.visibility = if (savedSelecting && n > 0) View.VISIBLE else View.GONE
            share.text = "Share $n"
            delete.text = "Delete $n"
            adapter?.notifyDataSetChanged()
        }
        mode.setOnClickListener {
            savedSelecting = !savedSelecting
            savedSelected.clear()
            refresh()
        }
        share.setOnClickListener {
            val picked = chosen()
            val uris = ArrayList<Uri>()
            for (item in picked) uris.add(item.uri)
            val mime = when {
                picked.all { it.isVideo } -> "video/*"
                picked.none { it.isVideo } -> "image/*"
                else -> "*/*"
            }
            shareItems(uris, mime, false)
        }
        delete.setOnClickListener { confirmDelete(chosen()) }

        val made = SavedAdapter(savedRows(items)) { refresh() }
        adapter = made
        list.adapter = made
        refresh()
        return col
    }

    private inner class SavedAdapter(val rows: List<SavedRow>, val onChanged: () -> Unit) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (rows[position].heading != null) 0 else 1
        override fun areAllItemsEnabled(): Boolean = false
        override fun isEnabled(position: Int): Boolean = false

        private fun toggle(key: String) {
            if (!savedSelected.remove(key)) savedSelected.add(key)
            onChanged()
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            val heading = row.heading
            if (heading != null) {
                val t = (convertView as? TextView) ?: label("", 13f, C.MUTED, true).also {
                    it.setPadding(dp(8), dp(14), dp(8), dp(8))
                }
                t.text = heading
                return t
            }

            val line: LinearLayout
            val tiles: List<Tile>
            if (convertView is LinearLayout) {
                line = convertView
                tiles = (line.tag as TileLine).tiles
            } else {
                line = LinearLayout(this@MainActivity)
                line.orientation = LinearLayout.HORIZONTAL
                line.layoutParams = AbsListView.LayoutParams(MATCH, dp(162))
                line.setPadding(0, 0, 0, dp(6))
                val made = ArrayList<Tile>()
                for (i in 0..2) {
                    val tile = newTile()
                    val p = LinearLayout.LayoutParams(0, MATCH, 1f)
                    if (i > 0) p.leftMargin = dp(6)
                    line.addView(tile.root, p)
                    made.add(tile)
                }
                tiles = made
                line.tag = TileLine(made)
            }

            for (i in 0..2) {
                val tile = tiles[i]
                if (i >= row.items.size) {
                    tile.root.visibility = View.INVISIBLE
                    continue
                }
                val item = row.items[i]
                val key = item.uri.toString()
                val on = savedSelecting && savedSelected.contains(key)
                val mime = if (item.isVideo) "video/*" else "image/*"
                tile.root.visibility = View.VISIBLE
                bindTile(tile, on, savedSelecting)
                showDuration(tile, item.durationMs)
                tile.root.contentDescription = (if (item.isVideo) "Video" else "Photo") + ", " + item.name + if (on) ", selected" else ""
                tile.root.setOnClickListener { if (savedSelecting) toggle(key) else openItem(item.uri, mime) }
                tile.root.setOnLongClickListener {
                    savedSelecting = true
                    toggle(key)
                    true
                }
                thumbs.load(item.uri, item.isVideo, true, tile.image) { }
            }
            return line
        }
    }

    private fun confirmDelete(items: List<SavedItem>) {
        if (items.isEmpty()) return
        val one = items.size == 1
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (one) "Delete this item?" else "Delete " + items.size + " items?")
            .setMessage((if (one) "It" else "They") + " will be removed from your gallery. This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> deleteItems(items) }
            .show()
    }

    private fun deleteItems(items: List<SavedItem>) {
        // Items saved by an earlier install of the app can't be deleted directly; Android asks the user itself.
        val blocked = ArrayList<Uri>()
        for (item in items) {
            try {
                contentResolver.delete(item.uri, null, null)
            } catch (e: SecurityException) {
                blocked.add(item.uri)
            }
        }
        savedSelected.clear()
        savedSelecting = false
        showTab(2)
        if (blocked.isEmpty()) return
        var asked = false
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val request = MediaStore.createDeleteRequest(contentResolver, blocked)
                startIntentSenderForResult(request.intentSender, REQ_DELETE, null, 0, 0, 0)
                asked = true
            } catch (e: Exception) {
                // Reported below.
            }
        }
        if (!asked) toast("Some items couldn't be deleted. You can delete them from your gallery app.")
    }

    // ---------------------------------------------------------------- updates

    private fun refreshHome() {
        if (!isDestroyed && tab == 0 && !inFlow && !busy) showTab(0)
    }

    private fun checkForUpdate(silent: Boolean) {
        if (!silent) toast("Checking for updates")
        val app = applicationContext
        net.execute {
            var found: UpdateInfo? = null
            var failed = false
            try {
                found = Updater.check(app)
            } catch (e: Exception) {
                failed = true
            }
            val result = found
            val error = failed
            runOnUiThread {
                if (error) {
                    if (!silent) toast("Couldn't check for updates. Check your internet connection.")
                } else {
                    if (!updating) update = result
                    if (result == null && !silent) toast("You have the latest version.")
                    if (result != null) refreshHome()
                }
            }
        }
    }

    private fun startUpdate(info: UpdateInfo) {
        if (updating) return
        updating = true
        updateStatus = "Downloading the update"
        refreshHome()
        val activity = this
        net.execute {
            try {
                Updater.downloadAndInstall(activity, info) { percent ->
                    runOnUiThread {
                        updateStatus = "Downloading the update, $percent%"
                        updateLabel?.text = updateStatus
                    }
                }
                runOnUiThread {
                    updateStatus = "Downloaded. Confirm the install when Android asks."
                    updateLabel?.text = updateStatus
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updating = false
                    updateStatus = null
                    refreshHome()
                    toast("Couldn't install from inside the app, so the download is opening in your browser.")
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url)))
                    } catch (e2: Exception) {
                        toast("No browser is available on this phone.")
                    }
                }
            }
        }
    }

    /** Android reports each step of an install here (see Updater.downloadAndInstall). */
    private fun handleInstallStatus(intent: Intent?) {
        if (intent == null || intent.action != Updater.ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null) {
                try {
                    startActivity(confirm)
                } catch (e: Exception) {
                    toast("Android couldn't open the install prompt.")
                }
            }
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) return
        updating = false
        updateStatus = null
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        toast("The update wasn't installed" + (if (message.isNullOrEmpty()) "." else ": $message"))
        refreshHome()
    }

    // ---------------------------------------------------------------- sharing and results

    private fun openItem(uri: Uri, mime: String) {
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(uri, mime)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("No app on this phone can open this.")
        }
    }

    /** Hands files to WhatsApp, or to any app the user picks. Nothing is posted until they confirm there. */
    private fun shareItems(uris: ArrayList<Uri>, mime: String, toWhatsApp: Boolean) {
        if (uris.isEmpty()) return
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
        intent.type = mime
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        val clip = ClipData.newRawUri("media", uris[0])
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        if (toWhatsApp) {
            for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
                try {
                    intent.setPackage(pkg)
                    startActivity(intent)
                    return
                } catch (e: ActivityNotFoundException) {
                    // Try the next one.
                }
            }
            intent.setPackage(null)
            toast("WhatsApp isn't installed, so choose another app.")
        }
        try {
            startActivity(Intent.createChooser(intent, "Share"))
        } catch (e: ActivityNotFoundException) {
            toast("No app on this phone can share this.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DELETE) {
            if (tab == 2 && !inFlow) showTab(2)
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_VIDEO -> if (!busy) previewScreen(uri)
            REQ_FOLDER -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    prefs.edit().putString("tree", uri.toString()).apply()
                    selected.clear()
                } catch (e: Exception) {
                    toast("Android didn't grant access to that folder.")
                }
                showTab(1)
            }
        }
    }

    companion object {
        private const val REQ_VIDEO = 1
        private const val REQ_FOLDER = 2
        private const val REQ_DELETE = 3
    }
}
