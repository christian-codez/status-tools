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
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var content: FrameLayout
    private lateinit var navBar: View
    private lateinit var prefs: SharedPreferences
    private lateinit var thumbs: Thumbs
    private val navItems = ArrayList<Pair<ImageView, TextView>>()
    private val worker = Executors.newSingleThreadExecutor()

    private var tab = 0
    private var inClips = false
    private var busy = false

    // Statuses tab
    private val selected = LinkedHashSet<String>()

    // Updates
    private val net = Executors.newSingleThreadExecutor()
    private var update: UpdateInfo? = null
    private var updating = false
    private var updateStatus: String? = null
    private var updateLabel: TextView? = null

    // Saved tab
    private val savedSelected = LinkedHashSet<String>()
    private var showVideos = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("app", MODE_PRIVATE)
        thumbs = Thumbs(applicationContext)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        navBar = buildNav()
        root.addView(navBar, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        showTab(0)
        handleInstallStatus(intent)
        checkForUpdate(true)
    }

    override fun onDestroy() {
        super.onDestroy()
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
        if (inClips || tab != 0) showTab(0) else super.onBackPressed()
    }

    // ---------------------------------------------------------------- navigation

    private fun buildNav(): View {
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        val line = View(this)
        line.setBackgroundColor(C.LINE)
        wrap.addView(line, LinearLayout.LayoutParams(MATCH, dp(1)))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(C.SURFACE)
        val icons = intArrayOf(R.drawable.ic_split, R.drawable.ic_status, R.drawable.ic_saved)
        val names = arrayOf("Split", "Statuses", "Saved")
        for (i in names.indices) {
            val item = LinearLayout(this)
            item.orientation = LinearLayout.VERTICAL
            item.gravity = Gravity.CENTER
            item.background = pressable(ColorDrawable(C.SURFACE))
            item.isClickable = true
            item.isFocusable = true
            item.contentDescription = names[i]
            item.setOnClickListener { if (!busy) showTab(i) }
            val iv = icon(icons[i], C.MUTED)
            val tv = label(names[i], 12f, C.MUTED, true)
            item.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
            item.addView(tv, lin(WRAP, WRAP, top = 4))
            bar.addView(item, LinearLayout.LayoutParams(0, MATCH, 1f))
            navItems.add(Pair(iv, tv))
        }
        wrap.addView(bar, LinearLayout.LayoutParams(MATCH, dp(64)))
        return wrap
    }

    private fun showTab(index: Int) {
        tab = index
        inClips = false
        navBar.visibility = View.VISIBLE
        for (i in navItems.indices) {
            val color = if (i == index) C.ACCENT else C.MUTED
            navItems[i].first.setColorFilter(color)
            navItems[i].second.setTextColor(color)
        }
        setContent(
            when (index) {
                0 -> homeScreen()
                1 -> statusScreen()
                else -> savedScreen()
            }
        )
    }

    private fun setContent(view: View) {
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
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

    // ---------------------------------------------------------------- 1. split a video

    private fun homeScreen(): View {
        val col = column(24, 24, 24, 24)

        updateLabel = null
        val available = update
        if (available != null) {
            val banner = column(16, 14, 16, 14)
            banner.background = box(C.ACCENT_DIM, 12, C.ACCENT, 1)
            banner.addView(label("Update available", 15f, C.TEXT, true))
            val status = label(
                updateStatus ?: ("Build " + available.build + " is ready. You have build " + Updater.currentBuild(this) + "."),
                13f, C.TEXT
            )
            banner.addView(status, lin(MATCH, WRAP, top = 4))
            updateLabel = status
            if (!updating) {
                banner.addView(button("Update now", true) { startUpdate(available) }, lin(MATCH, WRAP, top = 12))
            }
            col.addView(banner, lin(MATCH, WRAP, bottom = 20))
        }

        val brand = label("STATUS TOOLS", 13f, C.MUTED, true)
        brand.letterSpacing = 0.04f
        col.addView(brand)
        col.addView(label("Split a long video", 28f, C.TEXT, true), lin(MATCH, WRAP, top = 6))

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.background = box(C.CARD, 16, C.OUTLINE, 1, dashed = true)
        card.setPadding(dp(20), dp(28), dp(20), dp(28))
        card.addView(icon(R.drawable.ic_video, C.ACCENT), LinearLayout.LayoutParams(dp(40), dp(40)))
        card.addView(button("Choose a video", true) { pickVideo() }, lin(MATCH, WRAP, top = 14))
        card.addView(label("From your gallery or files", 14f, C.MUTED), lin(WRAP, WRAP, top = 14))
        col.addView(card, lin(MATCH, WRAP, top = 20))

        col.addView(label("Clip length", 15f, C.TEXT, true), lin(MATCH, WRAP, top = 20))
        val pills = LinearLayout(this)
        pills.orientation = LinearLayout.HORIZONTAL
        val current = prefs.getInt("limit", 60)
        val options = intArrayOf(30, 60, 90)
        for (i in options.indices) {
            val seconds = options[i]
            val on = seconds == current
            val pill = label("$seconds s", 15f, if (on) C.ACCENT else C.TEXT, true)
            pill.gravity = Gravity.CENTER
            pill.background = pressable(
                box(if (on) C.ACCENT_DIM else Color.TRANSPARENT, 12, if (on) C.ACCENT else C.OUTLINE, 1)
            )
            pill.isClickable = true
            pill.isFocusable = true
            pill.contentDescription = "$seconds seconds" + if (on) ", selected" else ""
            pill.setOnClickListener {
                prefs.edit().putInt("limit", seconds).apply()
                showTab(0)
            }
            val p = LinearLayout.LayoutParams(0, dp(48), 1f)
            if (i > 0) p.leftMargin = dp(8)
            pills.addView(pill, p)
        }
        col.addView(pills, lin(MATCH, WRAP, top = 10))
        col.addView(
            label("Set this to WhatsApp's current status limit. Each clip is cut to this length or a little shorter.", 13f, C.MUTED),
            lin(MATCH, WRAP, top = 10)
        )

        val recents = Recents.load(prefs)
        if (recents.isNotEmpty()) {
            col.addView(label("Recent splits", 15f, C.TEXT, true), lin(MATCH, WRAP, top = 20))
            for (r in recents) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.background = pressable(box(C.SURFACE, 12))
                row.setPadding(dp(14), 0, dp(14), 0)
                row.isClickable = true
                row.isFocusable = true
                row.setOnClickListener { openRecent(r) }

                val thumb = FrameLayout(this)
                thumb.background = box(C.LINE, 8)
                thumb.addView(icon(R.drawable.ic_video, C.MUTED), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
                row.addView(thumb, LinearLayout.LayoutParams(dp(40), dp(40)))

                val texts = LinearLayout(this)
                texts.orientation = LinearLayout.VERTICAL
                val name = label(r.title, 15f, C.TEXT, true)
                name.maxLines = 1
                name.ellipsize = TextUtils.TruncateAt.END
                texts.addView(name)
                val count = r.clips.size
                val whenText = DateUtils.getRelativeTimeSpanString(r.dateMs, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
                texts.addView(label("" + count + (if (count == 1) " clip" else " clips") + " · " + whenText, 13f, C.MUTED))
                row.addView(texts, lin(0, WRAP, 1f, left = 12, right = 8))

                row.addView(icon(R.drawable.ic_chevron, C.MUTED), LinearLayout.LayoutParams(dp(18), dp(18)))
                col.addView(row, lin(MATCH, dp(64), top = 10))
            }
        }

        val version = label("Version " + Updater.versionName(this) + " · Check for updates", 13f, C.MUTED, true)
        version.gravity = Gravity.CENTER
        version.isClickable = true
        version.isFocusable = true
        version.setOnClickListener { checkForUpdate(false) }
        col.addView(version, lin(MATCH, dp(44), top = 16))

        val scroll = ScrollView(this)
        scroll.addView(col)
        return scroll
    }

    // ---------------------------------------------------------------- updates

    private fun refreshHome() {
        if (!isDestroyed && tab == 0 && !inClips && !busy) showTab(0)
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

    private fun openRecent(r: SplitResult) {
        val remaining = r.clips.filter { Gallery.exists(this, it.uri) }
        if (remaining.isEmpty()) {
            toast("These clips have been deleted from your gallery.")
            return
        }
        clipsScreen(SplitResult(r.title, r.durationUs, r.limitSec, r.overLimit, r.dateMs, remaining))
    }

    private fun startSplit(source: Uri) {
        busy = true
        inClips = true
        navBar.visibility = View.GONE
        val col = column(24, 24, 24, 24)
        col.gravity = Gravity.CENTER
        col.addView(ProgressBar(this), LinearLayout.LayoutParams(dp(48), dp(48)))
        col.addView(label("Splitting your video", 18f, C.TEXT, true), lin(WRAP, WRAP, top = 20))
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
                    Recents.add(prefs, result)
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

    // ---------------------------------------------------------------- 2. clips ready

    private fun clipsScreen(r: SplitResult) {
        inClips = true
        navBar.visibility = View.GONE
        val col = column(24, 12, 24, 24)

        val back = LinearLayout(this)
        back.orientation = LinearLayout.HORIZONTAL
        back.gravity = Gravity.CENTER_VERTICAL
        back.isClickable = true
        back.isFocusable = true
        back.contentDescription = "Back"
        back.setOnClickListener { showTab(0) }
        back.addView(icon(R.drawable.ic_back, C.MUTED), LinearLayout.LayoutParams(dp(18), dp(18)))
        back.addView(label("Back", 15f, C.MUTED, true), lin(WRAP, WRAP, left = 6))
        col.addView(back, LinearLayout.LayoutParams(WRAP, dp(44)))

        val title = label(r.title, 24f, C.TEXT, true)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        col.addView(title, lin(MATCH, WRAP, top = 8))
        val count = r.clips.size
        val summary = (if (r.durationUs > 0) fmtDuration(r.durationUs) + " · " else "") +
            count + (if (count == 1) " clip" else " clips of up to " + r.limitSec + " s")
        col.addView(label(summary, 14f, C.MUTED), lin(MATCH, WRAP, top = 6))
        if (r.overLimit) {
            col.addView(
                label("At least one clip is longer than " + r.limitSec + " s, because this video has too few points where it can be cut cleanly.", 13f, C.TEXT),
                lin(MATCH, WRAP, top = 8)
            )
        }

        val list = column(0, 0, 0, 0)
        for (i in r.clips.indices) {
            val clip = r.clips[i]
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = pressable(box(C.SURFACE, 12))
            row.setPadding(dp(14), 0, dp(14), 0)
            row.isClickable = true
            row.isFocusable = true
            row.setOnClickListener { openItem(clip.uri, "video/mp4") }

            val number = label("" + (i + 1), 13f, C.TEXT, true)
            number.gravity = Gravity.CENTER
            number.background = box(C.LINE, 8)
            row.addView(number, LinearLayout.LayoutParams(dp(32), dp(32)))
            row.addView(label("Part " + (i + 1), 15f, C.TEXT, true), lin(0, WRAP, 1f, left = 12))
            row.addView(label(fmtClock(clip.startUs) + " – " + fmtClock(clip.endUs), 13f, C.MUTED))
            list.addView(row, lin(MATCH, dp(56), top = if (i == 0) 0 else 8))
        }
        val scroll = ScrollView(this)
        scroll.addView(list)
        col.addView(scroll, lin(MATCH, 0, 1f, top = 14))

        col.addView(
            label("The clips are saved in your gallery, in Movies › " + Gallery.FOLDER + ". WhatsApp opens with all of them attached, in order, and you confirm the post there.", 13f, C.MUTED),
            lin(MATCH, WRAP, top = 12)
        )
        val uris = ArrayList<Uri>()
        for (c in r.clips) uris.add(c.uri)
        col.addView(button("Post all to status", true) { shareItems(uris, "video/*", true) }, lin(MATCH, WRAP, top = 14))
        col.addView(button("Share with another app", false) { shareItems(uris, "video/*", false) }, lin(MATCH, WRAP, top = 10))
        setContent(col)
    }

    // ---------------------------------------------------------------- 3. save statuses

    private fun statusScreen(): View {
        val col = column(24, 24, 24, 16)
        col.addView(label("Recent statuses", 28f, C.TEXT, true))

        val saved = prefs.getString("tree", null)
        val tree = if (saved == null) null else Uri.parse(saved)
        val allowed = tree != null && contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }
        if (tree == null || !allowed) {
            col.addView(
                label("To show the statuses you've viewed, allow access to WhatsApp's statuses folder. The folder picker opens on it: tap \"Use this folder\", then \"Allow\".", 14f, C.MUTED),
                lin(MATCH, WRAP, top = 6)
            )
            col.addView(button("Allow access", true) { pickFolder() }, lin(MATCH, WRAP, top = 20))
            col.addView(
                label("If the picker opens somewhere else, go to Android › media › com.whatsapp › WhatsApp › Media › .Statuses. You may need to turn on \"Show hidden files\" in the picker's menu.", 13f, C.MUTED),
                lin(MATCH, WRAP, top = 14)
            )
            return col
        }

        col.addView(label("Statuses you have already viewed in WhatsApp. Tap to select.", 14f, C.MUTED), lin(MATCH, WRAP, top = 6))

        val segment = LinearLayout(this)
        segment.orientation = LinearLayout.HORIZONTAL
        segment.background = box(C.SURFACE, 12)
        segment.setPadding(dp(4), dp(4), dp(4), dp(4))
        val videosTab = label("Videos", 15f, C.TEXT, true)
        val photosTab = label("Photos", 15f, C.TEXT, true)
        for (t in listOf(videosTab, photosTab)) {
            t.gravity = Gravity.CENTER
            t.isClickable = true
            t.isFocusable = true
            segment.addView(t, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        col.addView(segment, lin(MATCH, WRAP, top = 16))

        val empty = label("", 14f, C.MUTED)
        empty.gravity = Gravity.CENTER
        val grid = GridView(this)
        grid.numColumns = 3
        grid.horizontalSpacing = dp(8)
        grid.verticalSpacing = dp(8)
        grid.selector = ColorDrawable(Color.TRANSPARENT)
        grid.clipToPadding = false
        val holder = FrameLayout(this)
        holder.addView(grid, FrameLayout.LayoutParams(MATCH, MATCH))
        holder.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
        col.addView(holder, lin(MATCH, 0, 1f, top = 16))

        var saveButton: TextView? = null
        var all: List<StatusItem> = emptyList()
        var loaded = false
        val adapter = StatusAdapter()
        grid.adapter = adapter

        fun refresh() {
            videosTab.background = if (showVideos) box(C.LINE, 9) else null
            videosTab.setTextColor(if (showVideos) C.TEXT else C.MUTED)
            photosTab.background = if (!showVideos) box(C.LINE, 9) else null
            photosTab.setTextColor(if (!showVideos) C.TEXT else C.MUTED)
            adapter.items = all.filter { it.isVideo == showVideos }
            adapter.notifyDataSetChanged()
            empty.text = when {
                !loaded -> "Looking for statuses"
                adapter.items.isEmpty() -> "Nothing here yet. Open WhatsApp, view some statuses, then come back."
                else -> ""
            }
            val n = selected.size
            saveButton?.text = if (n == 0) "Select statuses to save" else "Save $n selected"
            saveButton?.alpha = if (n == 0) 0.45f else 1f
        }

        videosTab.setOnClickListener { showVideos = true; refresh() }
        photosTab.setOnClickListener { showVideos = false; refresh() }
        grid.setOnItemClickListener { _, _, position, _ ->
            val key = adapter.items[position].uri.toString()
            if (!selected.remove(key)) selected.add(key)
            refresh()
        }

        val save = button("", true) {
            val chosen = all.filter { selected.contains(it.uri.toString()) }
            if (chosen.isNotEmpty() && !busy) saveStatuses(chosen)
        }
        saveButton = save
        col.addView(save, lin(MATCH, WRAP, top = 12))

        val change = label("Change folder", 13f, C.MUTED, true)
        change.gravity = Gravity.CENTER
        change.isClickable = true
        change.isFocusable = true
        change.setOnClickListener { pickFolder() }
        col.addView(change, lin(MATCH, dp(44), top = 4))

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
                if (!isDestroyed && tab == 1 && !inClips) showTab(1)
            }
        }
    }

    private class Cell(val image: ImageView, val badge: TextView, val check: ImageView)

    private inner class StatusAdapter : BaseAdapter() {
        var items: List<StatusItem> = emptyList()

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = this@MainActivity
            val view: FrameLayout
            val cell: Cell
            if (convertView is FrameLayout) {
                view = convertView
                cell = view.tag as Cell
            } else {
                view = FrameLayout(ctx)
                view.layoutParams = AbsListView.LayoutParams(MATCH, dp(144))
                view.background = box(C.SURFACE, 10)
                view.clipToOutline = true
                val image = ImageView(ctx)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                view.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
                val badge = label("", 12f, C.TEXT, true)
                badge.background = box(C.BG, 6)
                badge.setPadding(dp(6), dp(2), dp(6), dp(2))
                val badgeParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
                badgeParams.setMargins(dp(8), 0, 0, dp(8))
                view.addView(badge, badgeParams)
                val check = icon(R.drawable.ic_check, C.BG)
                check.background = box(C.ACCENT, 12)
                check.setPadding(dp(5), dp(5), dp(5), dp(5))
                val checkParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END)
                checkParams.setMargins(0, dp(8), dp(8), 0)
                view.addView(check, checkParams)
                cell = Cell(image, badge, check)
                view.tag = cell
            }

            val item = items[position]
            val on = selected.contains(item.uri.toString())
            cell.check.visibility = if (on) View.VISIBLE else View.GONE
            view.foreground = if (on) box(Color.TRANSPARENT, 10, C.ACCENT, 2) else null
            view.contentDescription = (if (item.isVideo) "Video " else "Photo ") + (position + 1) + if (on) ", selected" else ""
            cell.badge.visibility = View.GONE
            thumbs.load(item.uri, item.isVideo, false, cell.image) { thumb ->
                if (thumb.durationMs > 0) {
                    cell.badge.text = fmtClock(thumb.durationMs * 1000L)
                    cell.badge.visibility = View.VISIBLE
                }
            }
            return view
        }
    }

    // ---------------------------------------------------------------- 4. saved

    private fun savedScreen(): View {
        val col = column(24, 24, 24, 0)
        col.addView(label("Saved", 28f, C.TEXT, true))
        col.addView(
            label("Also in your gallery, in the " + Gallery.FOLDER + " album. Tap a thumbnail to select several.", 14f, C.MUTED),
            lin(MATCH, WRAP, top = 6)
        )

        val items = Gallery.saved(this)
        val present = HashSet<String>()
        for (item in items) present.add(item.uri.toString())
        savedSelected.retainAll(present)
        if (items.isEmpty()) {
            val empty = label("Nothing saved yet. Clips you split and statuses you save appear here.", 14f, C.MUTED)
            empty.gravity = Gravity.CENTER
            col.addView(empty, lin(MATCH, 0, 1f))
            return col
        }

        fun chosen(): List<SavedItem> = items.filter { savedSelected.contains(it.uri.toString()) }

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        val shareButton = button("Share", false) {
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
        val deleteButton = label("", 16f, C.DANGER, true)
        deleteButton.gravity = Gravity.CENTER
        deleteButton.background = pressable(box(Color.TRANSPARENT, 12, C.DANGER, 1))
        deleteButton.minHeight = dp(52)
        deleteButton.isClickable = true
        deleteButton.isFocusable = true
        deleteButton.setOnClickListener { confirmDelete(chosen()) }
        bar.addView(shareButton, LinearLayout.LayoutParams(0, WRAP, 1f))
        val deleteParams = LinearLayout.LayoutParams(0, WRAP, 2f)
        deleteParams.leftMargin = dp(10)
        bar.addView(deleteButton, deleteParams)

        fun refreshBar() {
            val n = savedSelected.size
            bar.visibility = if (n == 0) View.GONE else View.VISIBLE
            deleteButton.text = "Delete $n selected"
        }

        val list = ListView(this)
        list.divider = ColorDrawable(Color.TRANSPARENT)
        list.dividerHeight = dp(8)
        list.selector = ColorDrawable(Color.TRANSPARENT)
        list.clipToPadding = false
        list.setPadding(0, 0, 0, dp(16))
        list.adapter = SavedAdapter(items) { refreshBar() }
        col.addView(list, lin(MATCH, 0, 1f, top = 16))
        col.addView(bar, lin(MATCH, WRAP, top = 8, bottom = 16))
        refreshBar()
        return col
    }

    private class Row(
        val thumb: FrameLayout,
        val image: ImageView,
        val check: ImageView,
        val name: TextView,
        val meta: TextView,
        val share: ImageView,
        val delete: ImageView
    )

    private inner class SavedAdapter(val items: List<SavedItem>, val onSelectionChanged: () -> Unit) : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private fun toggle(key: String) {
            if (!savedSelected.remove(key)) savedSelected.add(key)
            notifyDataSetChanged()
            onSelectionChanged()
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = this@MainActivity
            val view: LinearLayout
            val row: Row
            if (convertView is LinearLayout) {
                view = convertView
                row = view.tag as Row
            } else {
                view = LinearLayout(ctx)
                view.orientation = LinearLayout.HORIZONTAL
                view.gravity = Gravity.CENTER_VERTICAL
                view.layoutParams = AbsListView.LayoutParams(MATCH, dp(76))
                view.background = pressable(box(C.SURFACE, 12))
                view.setPadding(dp(12), 0, dp(6), 0)

                val thumb = FrameLayout(ctx)
                thumb.background = box(C.LINE, 8)
                thumb.clipToOutline = true
                thumb.isClickable = true
                thumb.isFocusable = true
                val image = ImageView(ctx)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                thumb.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))
                val check = icon(R.drawable.ic_check, C.BG)
                check.background = box(C.ACCENT, 10)
                check.setPadding(dp(4), dp(4), dp(4), dp(4))
                val checkParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP or Gravity.END)
                checkParams.setMargins(0, dp(4), dp(4), 0)
                thumb.addView(check, checkParams)
                view.addView(thumb, LinearLayout.LayoutParams(dp(52), dp(52)))

                val texts = LinearLayout(ctx)
                texts.orientation = LinearLayout.VERTICAL
                val name = label("", 15f, C.TEXT, true)
                name.maxLines = 1
                name.ellipsize = TextUtils.TruncateAt.END
                val meta = label("", 13f, C.MUTED)
                texts.addView(name)
                texts.addView(meta)
                view.addView(texts, lin(0, WRAP, 1f, left = 12))

                val share = icon(R.drawable.ic_share, C.TEXT)
                val delete = icon(R.drawable.ic_delete, C.TEXT)
                for (b in listOf(share, delete)) {
                    b.setPadding(dp(12), dp(12), dp(12), dp(12))
                    b.background = pressable(box(Color.TRANSPARENT, 10))
                    b.isClickable = true
                    b.isFocusable = true
                    view.addView(b, LinearLayout.LayoutParams(dp(44), dp(44)))
                }
                row = Row(thumb, image, check, name, meta, share, delete)
                view.tag = row
            }

            val item = items[position]
            val key = item.uri.toString()
            val on = savedSelected.contains(key)
            row.name.text = item.name
            val kind = if (item.isVideo) "Video" else "Photo"
            val length = if (item.durationMs > 0) " · " + fmtClock(item.durationMs * 1000L) else ""
            val added = DateUtils.getRelativeTimeSpanString(item.addedSec * 1000L, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
            row.meta.text = kind + length + " · " + added
            val mime = if (item.isVideo) "video/*" else "image/*"

            row.check.visibility = if (on) View.VISIBLE else View.GONE
            row.thumb.foreground = if (on) box(Color.TRANSPARENT, 8, C.ACCENT, 2) else null
            row.thumb.contentDescription = (if (on) "Deselect " else "Select ") + item.name
            row.thumb.setOnClickListener { toggle(key) }

            // While a selection is in progress, tapping anywhere on a row adds to it.
            view.setOnClickListener { if (savedSelected.isEmpty()) openItem(item.uri, mime) else toggle(key) }
            view.setOnLongClickListener {
                toggle(key)
                true
            }
            row.share.contentDescription = "Share " + item.name
            row.share.setOnClickListener { shareItems(arrayListOf(item.uri), mime, false) }
            row.delete.contentDescription = "Delete " + item.name
            row.delete.setOnClickListener { confirmDelete(listOf(item)) }
            thumbs.load(item.uri, item.isVideo, true, row.image) { }
            return view
        }
    }

    private fun confirmDelete(items: List<SavedItem>) {
        if (items.isEmpty()) return
        val one = items.size == 1
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (one) "Delete this item?" else "Delete " + items.size + " items?")
            .setMessage(
                (if (one) "\"" + items[0].name + "\" will be removed from your gallery." else "They will be removed from your gallery.") +
                    " This can't be undone."
            )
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

    // ---------------------------------------------------------------- sharing and results

    private fun openItem(uri: Uri, mime: String) {
        val intent = Intent(Intent.ACTION_VIEW)
        intent.setDataAndType(uri, mime)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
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
            if (tab == 2 && !inClips) showTab(2)
            return
        }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQ_VIDEO -> startSplit(uri)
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
