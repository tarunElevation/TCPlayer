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
import android.widget.ListView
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
    private var viewModeFolders = true
    private var query = ""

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
                    val bmp = contentResolver.loadThumbnail(uri, Size(320, 200), null)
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
            if (viewModeFolders && activeFolder == null && query.isBlank()) folderRows.size else videoRows.size

        override fun getItem(position: Int): Any =
            if (viewModeFolders && activeFolder == null && query.isBlank()) folderRows[position] else videoRows[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            return if (viewModeFolders && activeFolder == null && query.isBlank()) {
                buildFolderRow(folderRows[position])
            } else {
                buildVideoRow(videoRows[position])
            }
        }
    }

    private fun buildFolderRow(folder: FolderGroup): View {
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = squircle("#EFF3F9", 12)
            clipToOutline = true
        }
        loadThumb(thumb, folder.sampleUri)

        val badge = makeText(18f, "#2563EB", bold = true).apply {
            text = "▦"
            gravity = Gravity.CENTER
            background = squircle("#1F1D27", 10)
        }

        val thumbBox = android.widget.FrameLayout(this).apply {
            addView(thumb, android.widget.FrameLayout.LayoutParams(dp(104), dp(66)))
            addView(badge, android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(4), dp(4))
            })
        }

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(makeText(15.5f, "#FFFFFF", bold = true).apply {
                text = folder.name
                maxLines = 1
            })
            addView(makeText(12.5f, "#64748B").apply {
                text = "${folder.items.size} videos"
                setPadding(0, dp(3), 0, 0)
            })
        }

        val arrow = makeText(18f, "#8E8CA8", bold = true).apply {
            text = "›"
            setPadding(dp(6), 0, dp(4), 0)
        }

        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = squircle("#FFFFFF", 18, "#E8EDF5")
            addView(thumbBox)
            addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f))
            addView(arrow)
        }
    }

    private fun buildVideoRow(video: VideoItem): View {
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = squircle("#EFF3F9", 12)
            clipToOutline = true
        }
        loadThumb(image, video.uri)

        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(makeText(15f, "#FFFFFF", bold = true).apply {
                text = video.name
                maxLines = 2
            })
            addView(makeText(12f, "#64748B").apply {
                text = "${video.folderName}  •  ${video.info}"
                maxLines = 1
                setPadding(0, dp(3), 0, 0)
            })
        }

        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = squircle("#FFFFFF", 18, "#E8EDF5")
            addView(image, dp(112), dp(68))
            addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#F4F6FA"))
        }

        // Top Bar with Title + Separate Settings Squircle Icon
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        val titleTv = makeText(23f, "#2563EB", bold = true).apply {
            text = "MXTc Player"
        }
        val settingsBtn = makeText(18f, "#FFFFFF", bold = true).apply {
            text = "⚙"
            gravity = Gravity.CENTER
            background = squircle("#FFFFFF", 14, "#E8EDF5")
            setOnClickListener { openSettingsDialog() }
        }
        topBar.addView(titleTv, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(settingsBtn, LinearLayout.LayoutParams(dp(42), dp(42)))

        // Search Box
        val search = EditText(this).apply {
            hint = "⌕  Search videos, folders..."
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = squircle("#FFFFFF", 14, "#E8EDF5")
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
            "RECORDINGS" to "Recordings",
            "CAMERA" to "Camera & Clips",
            "DOWNLOADS" to "Downloads & Movies"
        )
        categories.forEach { (key, labelStr) ->
            val pill = makeText(12.5f, "#334155", bold = true).apply {
                text = labelStr
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    activeCategory = key
                    activeFolder = null
                    updateCategoryStyles()
                    refreshLists()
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
            setPadding(dp(14), dp(8), dp(14), dp(4))
        }
        folderBadgeTv = makeText(13f, "#64748B", bold = true).apply {
            text = "Folders"
            setOnClickListener {
                if (activeFolder != null) {
                    activeFolder = null
                    refreshLists()
                }
            }
        }
        modeToggleBtn = makeText(12f, "#2563EB", bold = true).apply {
            text = "▦  Folders"
            background = squircle("#FFFFFF", 12, "#E8EDF5")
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

        val list = ListView(this).apply {
            divider = null
            dividerHeight = dp(10)
            setPadding(dp(12), dp(8), dp(12), dp(14))
            clipToPadding = false
            adapter = listAdapter
            setOnItemClickListener { _, _, position, _ ->
                if (viewModeFolders && activeFolder == null && query.isBlank()) {
                    activeFolder = folderRows[position].name
                    refreshLists()
                } else {
                    val chosen = videoRows[position]
                    startActivity(Intent(this@MainActivity, PlayerActivity::class.java).setData(chosen.uri))
                }
            }
        }

        root.addView(topBar)
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), 0, dp(12), 0)
        })
        root.addView(catScroll)
        root.addView(subBar)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        showSubscribeOnce()
        checkUpdate(this)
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
            btn.background = if (selected) squircle("#2563EB", 14) else squircle("#FFFFFF", 14, "#E8EDF5")
            btn.setTextColor(Color.parseColor(if (selected) "#F4F6FA" else "#334155"))
        }
    }

    private fun openSettingsDialog() {
        val prefs = getSharedPreferences("mxtc_player", MODE_PRIVATE)
        val curSeek = (prefs.getLong("seek_step", 10000L) / 1000L).toInt()
        val options = arrayOf(
            "Double-Tap Seek: 10s / 20s (Toggle)",
            "App Info & Build Details",
            "Check for App Update"
        )
        AlertDialog.Builder(this)
            .setTitle("MXTc Player Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val nextStep = if (curSeek == 10) 20000L else 10000L
                        prefs.edit().putLong("seek_step", nextStep).apply()
                        AlertDialog.Builder(this)
                            .setMessage("Default double-tap seek set to ${nextStep / 1000}s")
                            .setPositiveButton("OK", null).show()
                    }
                    1 -> {
                        AlertDialog.Builder(this)
                            .setTitle("About MXTc Player")
                            .setMessage("MXTc Player (${BuildConfig.VERSION_NAME})\nBuild by Tarun Chauhan")
                            .setPositiveButton("OK", null).show()
                    }
                    2 -> checkUpdate(this)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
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
            else -> true
        }
    }

    private fun refreshLists() {
        val catFiltered = allVideos.filter { matchesCategory(it) }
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
            activeFolder != null -> "← Back  |  Folder: $activeFolder (${videoRows.size})"
            viewModeFolders && query.isBlank() -> "Folders (${folderRows.size})"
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
                MediaStore.Video.Media.RELATIVE_PATH
            )
        } else {
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.DATA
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
                val info = DateUtils.formatElapsedTime(durMs / 1000) + q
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
