package com.tarunchauhan.tcplayer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.GridView
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

data class VideoItem(
    val uri: Uri,
    val name: String,
    val info: String,
    val folderName: String,
    val relativePath: String
)

data class FolderGroup(
    val name: String,
    val sampleUri: Uri,
    val items: List<VideoItem>
)

class MainActivity : Activity() {
    private var allVideos = listOf<VideoItem>()
    private var activeFolder: String? = null
    private var activeCategory = "ALL"
    private var viewModeFolders = false
    private var query = ""
    private var openingPlayer = false

    private var folderRows = listOf<FolderGroup>()
    private var videoRows = listOf<VideoItem>()

    private val thumbs = LruCache<Uri, Bitmap>(64)
    private val worker = Executors.newFixedThreadPool(2)
    private val permission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private lateinit var folderBadgeTv: TextView
    private lateinit var modeToggleBtn: TextView
    private val categoryButtons = linkedMapOf<String, TextView>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun squircle(bgHex: String, radiusDp: Int = 16, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeText(sizeSp: Float, colorHex: String, bold: Boolean = false): TextView {
        return TextView(this).apply {
            textSize = sizeSp
            setTextColor(Color.parseColor(colorHex))
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
    }

    private fun loadThumb(image: ImageView, uri: Uri) {
        val cached = thumbs.get(uri)
        if (cached != null) {
            image.setImageBitmap(cached)
            return
        }
        image.setImageDrawable(null)
        image.tag = uri
        if (Build.VERSION.SDK_INT >= 29) {
            worker.execute {
                try {
                    val bmp = contentResolver.loadThumbnail(uri, Size(480, 270), null)
                    thumbs.put(uri, bmp)
                    image.post {
                        if (image.tag == uri) image.setImageBitmap(bmp)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private val listAdapter = object : BaseAdapter() {
        override fun getCount(): Int =
            if (showingFolders()) folderRows.size else videoRows.size

        override fun getItem(position: Int): Any =
            if (showingFolders()) folderRows[position] else videoRows[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            return if (showingFolders()) {
                buildFolderRow(folderRows[position])
            } else {
                buildVideoRow(videoRows[position])
            }
        }
    }

    private var dark = false
    private var layoutMode = 0
    private val cBg get() = if (dark) "#000000" else "#F2F2F5"
    private val cCard get() = if (dark) "#17171A" else "#FCFCFF"
    private val cLine get() = if (dark) "#2C2C30" else "#E4E4EA"
    private val cText get() = if (dark) "#F8FAFC" else "#0F172A"

    private fun columns() = if (layoutMode == 1) maxOf(2, resources.configuration.screenWidthDp / 180) else 1

    private fun dialog() = AlertDialog.Builder(this,
        if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)

    private fun card(uri: Uri, title: String, sub: String, onMore: (() -> Unit)? = null): View {
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = squircle(cLine, 14)
            clipToOutline = true
        }
        loadThumb(image, uri)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(makeText(15f, cText, bold = true).apply {
                text = title
                setLines(2)
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(makeText(12.5f, "#7C7C85").apply { text = sub })
        }
        val dots = makeText(22f, cText, bold = true).apply {
            text = "⋮"
            gravity = Gravity.CENTER
            isFocusable = false
            contentDescription = "More options"
            visibility = if (onMore == null) View.GONE else View.VISIBLE
            setOnClickListener { onMore?.invoke() }
        }
        val info = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            addView(dots, LinearLayout.LayoutParams(dp(36), dp(48)))
        }
        return LinearLayout(this).apply {
            setPadding(dp(10), dp(10), dp(6), dp(10))
            background = squircle(cCard, 22, cLine)
            if (layoutMode == 0) {
                gravity = Gravity.CENTER_VERTICAL
                addView(image, LinearLayout.LayoutParams(dp(112), dp(72)))
                addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            } else {
                orientation = LinearLayout.VERTICAL
                val h = resources.displayMetrics.widthPixels / columns() * 9 / 16
                addView(image, LinearLayout.LayoutParams(-1, h))
                addView(info, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }

    private fun videoMenu(video: VideoItem) {
        val hidden = video.uri.toString() in privateSet()
        val items = mutableListOf("Play", "Share", if (hidden) "Private से निकालें" else "Private में डालें", "Info")
        if (Build.VERSION.SDK_INT >= 30) items.add("Delete")
        dialog().setTitle(video.name).setItems(items.toTypedArray()) { _, which ->
            when (which) {
                0 -> {
                    openingPlayer = true
                    startActivity(Intent(this, PlayerActivity::class.java).setData(video.uri))
                }
                1 -> {
                    val send = Intent(Intent.ACTION_SEND).setType("video/*")
                        .putExtra(Intent.EXTRA_STREAM, video.uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri(video.name, video.uri)
                    startActivity(Intent.createChooser(send, "Share"))
                }
                2 -> togglePrivate(video)
                3 -> dialog().setTitle("Info")
                    .setMessage("${video.name}\n\n${video.info}\n\nFolder: ${video.folderName}")
                    .setPositiveButton("OK", null).show()
                4 -> if (Build.VERSION.SDK_INT >= 30) {
                    // Android shows its own confirmation before deleting
                    val ask = MediaStore.createDeleteRequest(contentResolver, listOf(video.uri))
                    startIntentSenderForResult(ask.intentSender, 8, null, 0, 0, 0)
                }
            }
        }.show()
    }

    private fun buildFolderRow(folder: FolderGroup): View =
        card(folder.sampleUri, "📁 " + folder.name, "${folder.items.size} videos")

    private fun buildVideoRow(video: VideoItem): View =
        card(video.uri, video.name, video.info) { videoMenu(video) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val ui = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        layoutMode = ui.getInt("home_layout", 0)
        dark = when (ui.getInt("theme", 0)) {
            1 -> false
            2 -> true
            else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor(cBg))
        }

        // Top Bar with Title + Separate Settings Squircle Icon
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        topBar.background = squircle(cCard, 24, cLine)
        topBar.addView(makeText(28f, cText).apply {
            text = "MX TC P."
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_share)
            setColorFilter(Color.parseColor(cText))
            contentDescription = "Share app"
            setOnClickListener { openShareDialog() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))

        // Search Box
        val search = EditText(this).apply {
            hint = "⌕  Search videos, folders..."
            setSingleLine()
            setTextColor(Color.parseColor(cText))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = squircle(cCard, 24)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) {
                    query = s.toString().trim()
                    refreshLists()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }

        // Category Filter Pills (Recordings, Camera, Downloads, etc.)
        val catScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(12), dp(10), dp(12), dp(4))
        }
        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val categories = listOf(
            "ALL" to "All Videos",
            "CONTINUE" to "Continue Watching",
            "PRIVATE" to "🔒 Private",
            "RECORDINGS" to "Recordings",
            "CAMERA" to "Camera & Clips",
            "DOWNLOADS" to "Downloads & Movies"
        )
        categories.forEach { (key, labelStr) ->
            val pill = makeText(12.5f, "#334155", bold = true).apply {
                text = labelStr
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    if (key == "PRIVATE") unlockPrivate() else showCategory(key)
                }
            }
            categoryButtons[key] = pill
            catRow.addView(pill, LinearLayout.LayoutParams(-2, -2).apply {
                rightMargin = dp(8)
            })
        }
        catScroll.addView(catRow)
        updateCategoryStyles()

        // Sub-header: Active Folder / Back + Folders/Videos View Switcher
        val subBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(18), dp(16), dp(6))
        }
        folderBadgeTv = makeText(24f, cText).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            text = "Folders"
            setOnClickListener {
                if (activeFolder != null) {
                    activeFolder = null
                    refreshLists()
                }
            }
        }
        modeToggleBtn = makeText(12f, "#0381FE", bold = true).apply {
            text = "▤  Folders"
            background = squircle(cCard, 24)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                activeFolder = null
                viewModeFolders = !viewModeFolders
                modeToggleBtn.text = if (viewModeFolders) "View: Folders" else "☷  All Videos"
                refreshLists()
            }
        }
        subBar.addView(folderBadgeTv, LinearLayout.LayoutParams(0, -2, 1f))
        subBar.addView(modeToggleBtn)

        val list = GridView(this).apply {
            numColumns = columns()
            horizontalSpacing = dp(10)
            verticalSpacing = dp(10)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(dp(12), dp(8), dp(12), dp(14))
            clipToPadding = false
            adapter = listAdapter
            setOnItemClickListener { _, _, position, _ ->
                if (showingFolders()) {
                    showFolderPosters(this@MainActivity, folderRows[position].name, folderRows[position].items.map { it.uri to it.name }) { openingPlayer = true }
                    refreshLists()
                } else {
                    val chosen = videoRows[position]
                    openingPlayer = true
                    startActivity(Intent(this@MainActivity, PlayerActivity::class.java).setData(chosen.uri))
                }
            }
        }

        list.setOnItemLongClickListener { _, _, position, _ ->
            if (showingFolders()) false else { togglePrivate(videoRows[position]); true }
        }

        root.addView(topBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(10), dp(12), 0) })
        search.visibility = View.GONE
        catScroll.visibility = View.GONE
        val tools = LinearLayout(this).apply {
            gravity = Gravity.END
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        fun tool(symbol: String, action: () -> Unit) {
            tools.addView(makeText(18f, cText, bold = true).apply {
                text = symbol
                gravity = Gravity.CENTER
                background = squircle(cCard, 14, cLine)
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(8) })
        }
        tool("⌕") {
            val show = search.visibility != View.VISIBLE
            search.visibility = if (show) View.VISIBLE else View.GONE
            catScroll.visibility = search.visibility
            if (!show) {
                search.setText("")
                showCategory("ALL")
            }
        }
        tool("▦") {
            ui.edit().putInt("home_layout", (layoutMode + 1) % 3).apply()
            recreate()
        }
        tool("⚙") { openSettingsDialog() }
        root.addView(tools)
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), 0, dp(12), 0)
        })
        root.addView(catScroll)
        root.addView(subBar)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        window.statusBarColor = Color.parseColor(cBg)
        window.navigationBarColor = Color.parseColor(cBg)
        window.decorView.systemUiVisibility = if (dark) 0 else
            (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)

        addHomeScreen(this, { openingPlayer = true }) { a -> when (a) { "SEARCH" -> { search.visibility = View.VISIBLE; catScroll.visibility = View.VISIBLE }; "SETTINGS" -> openSettingsDialog(); "SHARE" -> openShareDialog(); "PRIVATE" -> unlockPrivate(); else -> if (a.startsWith("SET:")) openSettingsDialog(a.drop(4)) else showCategory(a) } }
        showSubscribeOnce()
        if (state == null) checkUpdate(this)
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), 1)
        }
    }

    private fun showSubscribeOnce() {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        if (prefs.getBoolean("subscribe_shown", false)) return
        prefs.edit().putBoolean("subscribe_shown", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Subscribe on YouTube")
            .setMessage("Updates are posted on our channel. Facing a problem? Contact us there.")
            .setPositiveButton("Subscribe") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com/@tarunchauhan-q5k")))
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun updateCategoryStyles() {
        categoryButtons.forEach { (key, btn) ->
            val selected = key == activeCategory
            btn.background = if (selected) squircle("#0381FE", 14) else squircle(cCard, 24)
            btn.setTextColor(Color.parseColor(if (selected) "#FFFFFF" else cText))
        }
    }

    private fun showingFolders() =
        viewModeFolders && activeCategory != "CONTINUE" && activeCategory != "PRIVATE" && activeFolder == null && query.isBlank()

    private fun openShareDialog() {
        // A split install cannot be shared as one APK file
        val canSendApk = applicationInfo.splitSourceDirs.isNullOrEmpty()
        val options = if (canSendApk) arrayOf("Send download link", "Send APK file")
            else arrayOf("Send download link")
        dialog().setTitle("Share MX TCPlayer").setItems(options) { _, which ->
            if (which == 0) shareLink() else shareApk()
        }.show()
    }

    private fun shareLink() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
            "MX TCPlayer: https://github.com/${BuildConfig.REPO}/releases/latest")
        startActivity(Intent.createChooser(send, "Share MX TCPlayer"))
    }

    private fun shareApk() {
        worker.execute {
            try {
                val apk = File(cacheDir, "updates/MXTc-Player.apk")
                apk.parentFile?.mkdirs()
                File(applicationInfo.sourceDir).copyTo(apk, overwrite = true)
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
                val send = Intent(Intent.ACTION_SEND)
                    .setType("application/vnd.android.package-archive")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = android.content.ClipData.newRawUri("MX TCPlayer", uri)
                runOnUiThread { startActivity(Intent.createChooser(send, "Share MX TCPlayer")) }
            } catch (_: Exception) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "APK share failed", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openSettingsDialog(pick: String = "") {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val seek = prefs.getLong("seek_step", 10000L)
        val options = arrayOf("Theme", "Layout", "Double-Tap Seek: ${seek / 1000}s", "About", "Check for Update",
            "गाली Mute: " + if (prefs.getBoolean("mute_bad_words", false)) "ON" else "OFF",
            "Auto Blur: " + if (prefs.getBoolean("auto_blur", false)) "ON" else "OFF",
            "आवाज़ से गाली Mute: " + if (prefs.getBoolean("speech_mute", false)) "ON" else "OFF")
        dialog().setTitle("Settings").setItems(options) { _, which ->
            when (which) {
                0 -> choose("Theme", arrayOf("Auto (System)", "Light", "Dark"), "theme")
                1 -> choose("Layout", arrayOf("List", "Grid", "Large Thumbnail"), "home_layout")
                2 -> {
                    prefs.edit().putLong("seek_step", if (seek == 10000L) 20000L else 10000L).apply()
                    openSettingsDialog()
                }
                3 -> dialog().setTitle("About MXTc Player")
                    .setMessage("MXTc Player (${BuildConfig.VERSION_NAME})\nBuild by Tarun Chauhan")
                    .setPositiveButton("OK", null).show()
                4 -> checkUpdate(this)
                7 -> {
                    val on = prefs.getBoolean("speech_mute", false)
                    dialog().setTitle("आवाज़ से गाली Mute")
                        .setMessage("हिंदी और English गालियाँ सुनकर आवाज़ बंद करता है।\n\nपहली बार लगभग 90 MB मॉडल download होंगे (Wi-Fi रखें)। वीडियो चलने के साथ scan होता है, इसलिए शुरू की या आगे कूदने पर कुछ गालियाँ छूट सकती हैं। पहचान हर बार सही नहीं होती।")
                        .setPositiveButton(if (on) "बंद करें" else "चालू करें") { _, _ ->
                            prefs.edit().putBoolean("speech_mute", !on).apply()
                        }
                        .setNegativeButton("Cancel", null).show()
                }
                6 -> {
                    val on = prefs.getBoolean("auto_blur", false)
                    dialog().setTitle("Auto Blur")
                        .setMessage("चालू होने पर, अश्लील दृश्य पहचान में आते ही वीडियो धुंधला हो जाएगा। जाँच फ़ोन पर ही होती है।\n\nदृश्य आधे-एक second तक दिख सकता है। AI से चूक या गलत पहचान भी हो सकती है।")
                        .setPositiveButton(if (on) "बंद करें" else "चालू करें") { _, _ ->
                            prefs.edit().putBoolean("auto_blur", !on).apply()
                        }
                        .setNegativeButton("Cancel", null).show()
                }
                5 -> {
                    val on = prefs.getBoolean("mute_bad_words", false)
                    dialog().setTitle("गाली Mute")
                        .setMessage("चालू होने पर, जिस subtitle line में गाली होगी, उस line के दौरान आवाज़ बंद रहेगी।\n\n1. इसे चालू करें।\n2. वीडियो में subtitle चालू रखें।\n\nबिना subtitle वाले वीडियो पर यह काम नहीं करेगा। कुछ गालियाँ छूट भी सकती हैं।")
                        .setPositiveButton(if (on) "बंद करें" else "चालू करें") { _, _ ->
                            prefs.edit().putBoolean("mute_bad_words", !on).apply()
                        }
                        .setNegativeButton("Cancel", null).show()
                }
            }
        }.setNegativeButton("Close", null).show().also { d -> val i = (0 until d.listView.count).indexOfFirst { pick.isNotEmpty() && d.listView.adapter.getItem(it).toString().startsWith(pick) }; if (i >= 0) d.listView.performItemClick(null, i, i.toLong()) }
    }

    private fun choose(title: String, items: Array<String>, key: String) {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        dialog().setTitle(title)
            .setSingleChoiceItems(items, prefs.getInt(key, 0)) { d, i ->
                prefs.edit().putInt(key, i).apply()
                d.dismiss()
                recreate()
            }.show()
    }

    private fun privateSet(): Set<String> =
        getSharedPreferences("mxtc_player", MODE_PRIVATE).getStringSet("private_videos", emptySet()) ?: emptySet()

    private fun showCategory(key: String) {
        activeCategory = key
        activeFolder = null
        updateCategoryStyles()
        refreshLists()
    }

    private fun unlockPrivate() {
        val guard = getSystemService(android.app.KeyguardManager::class.java)
        val ask = guard.createConfirmDeviceCredentialIntent("Private", "फ़ोन का lock डालें")
        if (ask == null) {
            android.widget.Toast.makeText(this, "पहले फ़ोन में screen lock लगाएँ", android.widget.Toast.LENGTH_LONG).show()
        } else startActivityForResult(ask, 7)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 7 && result == RESULT_OK) showCategory("PRIVATE")
    }

    private fun togglePrivate(video: VideoItem) {
        val key = video.uri.toString()
        val hidden = privateSet()
        val isHidden = key in hidden
        dialog().setTitle(video.name)
            .setMessage(if (isHidden) "इसे Private से बाहर निकालें?"
                else "इसे Private में डालें? यह सिर्फ़ इस ऐप में छिपेगा, Gallery में दिखता रहेगा।")
            .setPositiveButton("हाँ") { _, _ ->
                getSharedPreferences("mxtc_player", MODE_PRIVATE).edit()
                    .putStringSet("private_videos", if (isHidden) hidden - key else hidden + key).apply()
                refreshLists()
            }
            .setNegativeButton("नहीं", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (homeBack?.invoke() == true) { activeFolder = null; showCategory("ALL") } else super.onBackPressed()
    }

    override fun onStop() {
        super.onStop()
        if (activeCategory == "PRIVATE" && !openingPlayer) showCategory("ALL")
    }

    override fun onResume() {
        super.onResume()
        openingPlayer = false
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            loadVideos()
        }
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            loadVideos()
        }
    }

    private fun matchesCategory(item: VideoItem): Boolean {
        val pathLower = "${item.relativePath}/${item.folderName}".lowercase(Locale.ROOT)
        return when (activeCategory) {
            "RECORDINGS" -> pathLower.contains("record") || pathLower.contains("rec")
            "CAMERA" -> pathLower.contains("dcim") || pathLower.contains("camera") ||
                pathLower.contains("whatsapp") || pathLower.contains("snapchat") || pathLower.contains("instagram")
            "DOWNLOADS" -> pathLower.contains("download") || pathLower.contains("movie") ||
                pathLower.contains("telegram") || pathLower.contains("series")
            "CONTINUE" -> getSharedPreferences("mxtc_player", MODE_PRIVATE).contains("pos_${item.uri}")
            else -> true
        }
    }

    private fun refreshLists() {
        val hidden = privateSet()
        val catFiltered = allVideos.filter {
            (it.uri.toString() in hidden) == (activeCategory == "PRIVATE") && matchesCategory(it)
        }
        val searched = if (query.isBlank()) {
            catFiltered
        } else {
            catFiltered.filter {
                it.name.contains(query, true) || it.folderName.contains(query, true)
            }
        }

        val grouped = searched.groupBy { it.folderName }
            .map { (fName, list) -> FolderGroup(fName, list.first().uri, list) }
            .sortedByDescending { it.items.size }

        folderRows = grouped
        videoRows = if (activeFolder != null && query.isBlank()) {
            searched.filter { it.folderName == activeFolder }
        } else {
            searched
        }

        folderBadgeTv.text = when {
            activeFolder != null -> "← $activeFolder (${videoRows.size})"
            showingFolders() -> "Folders (${folderRows.size})"
            else -> "Videos (${videoRows.size})"
        }
        listAdapter.notifyDataSetChanged()
    }

    private fun loadVideos() {
        val found = ArrayList<VideoItem>()
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = if (Build.VERSION.SDK_INT >= 29) {
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.RELATIVE_PATH,
                MediaStore.Video.Media.SIZE
            )
        } else {
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.SIZE
            )
        }

        contentResolver.query(base, cols, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: "Video"
                val durMs = c.getLong(2)
                val px = maxOf(c.getInt(3), c.getInt(4))
                val rawPath = c.getString(5) ?: ""

                val relPath = if (Build.VERSION.SDK_INT >= 29) {
                    rawPath.trim('/')
                } else {
                    File(rawPath).parent ?: "Videos"
                }
                val folderName = if (Build.VERSION.SDK_INT >= 29) {
                    relPath.split("/").lastOrNull { it.isNotBlank() } ?: "Internal Storage"
                } else {
                    File(rawPath).parentFile?.name?.takeIf { it.isNotBlank() } ?: "Internal Storage"
                }

                val q = when {
                    px >= 7680 -> "  •  8K"
                    px >= 3840 -> "  •  4K"
                    px >= 1920 -> "  •  HD"
                    else -> ""
                }
                val info = android.text.format.Formatter.formatShortFileSize(this, c.getLong(6)) + "  •  " +
                    DateUtils.formatElapsedTime(durMs / 1000) + q
                found.add(
                    VideoItem(
                        uri = ContentUris.withAppendedId(base, id),
                        name = name,
                        info = info,
                        folderName = folderName,
                        relativePath = relPath
                    )
                )
            }
        }
        allVideos = found
        refreshLists()
    }
}
