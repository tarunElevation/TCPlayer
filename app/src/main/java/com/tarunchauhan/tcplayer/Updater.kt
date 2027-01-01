package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

private const val PRAGYA_APK_URL = "https://github.com/tarunElevation/PragyaCalls/releases/download/latest/PragyaCalls.apk"

private fun isPragyaCallsInstalled(activity: Activity): Boolean = try {
    activity.packageManager.getPackageInfo("com.pragya.calls", 0)
    true
} catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }

fun downloadPragyaCalls(activity: Activity, onStatus: (String) -> Unit) {
    if (!activity.packageManager.canRequestPackageInstalls()) {
        onStatus("Allow app installs from MX TC Player in Android Settings, then tap PragyaCalls again.")
        try { activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))) } catch (_: Exception) {}
        return
    }
    onStatus("Downloading PragyaCalls…")
    thread {
        val target = File(activity.cacheDir, "updates/PragyaCalls.apk")
        var conn: HttpURLConnection? = null
        try {
            target.parentFile?.mkdirs(); target.delete()
            conn = (URL(PRAGYA_APK_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MXTc-Player")
            }
            if (conn.responseCode !in 200..299) throw Exception("PragyaCalls APK is not available yet.")
            conn.inputStream.use { input -> target.outputStream().buffered().use { input.copyTo(it) } }
            val info = activity.packageManager.getPackageArchiveInfo(target.absolutePath, 0)
                ?: throw Exception("Downloaded file is not a valid APK.")
            if (info.packageName != "com.pragya.calls") throw Exception("APK package verification failed.")
            updateHandler.post {
                try {
                    val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", target)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(intent)
                    onStatus("Download complete. Confirm installation in Android installer.")
                } catch (e: Exception) { onStatus("Could not open installer: ${e.message}") }
            }
        } catch (e: Exception) {
            target.delete()
            updateHandler.post { onStatus(e.message ?: "PragyaCalls download failed.") }
        } finally { conn?.disconnect() }
    }
}


fun openPragyaCallsInstaller(activity: Activity) {
    if (isPragyaCallsInstalled(activity)) {
        AlertDialog.Builder(activity)
            .setTitle("PragyaCalls is installed")
            .setMessage("PragyaCalls is already on this phone. Would you like to open it?")
            .setNegativeButton("Close", null)
            .setPositiveButton("Open") { _, _ ->
                val launch = activity.packageManager.getLaunchIntentForPackage("com.pragya.calls")
                if (launch != null) activity.startActivity(launch)
            }.show()
        return
    }
    val status = TextView(activity).apply {
        text = "MX TC Player will download the APK directly. GitHub will not open."
        textSize = 14f
        setPadding(28, 22, 28, 18)
    }
    val dialog = AlertDialog.Builder(activity)
        .setTitle("Get PragyaCalls")
        .setView(status)
        .setNegativeButton("Close", null)
        .create()
    dialog.show()
    downloadPragyaCalls(activity) { message ->
        if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
            status.text = message
        }
    }
}

private val updateHandler = Handler(Looper.getMainLooper())
@Volatile private var updateCheckRunning = false

private fun normalizeVersion(value: String): List<Int> {
    var v = value.trim().removePrefix("v").removePrefix("V")
    if (v.matches(Regex("\\d+"))) v = "1.$v"
    return v.split(".", "-", "+").mapNotNull { it.toIntOrNull() }
}

private fun compareVersions(first: String, second: String): Int {
    val a = normalizeVersion(first)
    val b = normalizeVersion(second)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x.compareTo(y)
    }
    return 0
}

private fun readableMB(bytes: Long): String =
    String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))

fun checkUpdate(
    activity: Activity,
    showUpToDateToast: Boolean = false,
    showErrors: Boolean = false
) {
    if (activity.isFinishing || activity.isDestroyed) return
    synchronized(updateHandler) {
        if (updateCheckRunning) return
        updateCheckRunning = true
    }

    thread {
        var connection: HttpURLConnection? = null
        try {
            val repo = BuildConfig.REPO
            if (repo.isBlank()) throw Exception("GitHub repository is not configured")

            connection = (URL("https://api.github.com/repos/$repo/releases/latest")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 12000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MXTc-Player")
            }

            if (connection.responseCode !in 200..299) {
                throw Exception("Update server error: ${connection.responseCode}")
            }

            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val latestTag = json.optString("tag_name")
            val latestVersion = latestTag.removePrefix("v").removePrefix("V")
            val currentVersion = BuildConfig.VERSION_NAME

            if (latestVersion.isBlank()) throw Exception("Latest release has no version tag")
            if (compareVersions(latestVersion, currentVersion) <= 0) {
                if (showUpToDateToast) updateHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, "MX TC Player is up to date.", Toast.LENGTH_SHORT).show()
                    }
                }
                return@thread
            }

            val assets = json.optJSONArray("assets") ?: throw Exception("APK not available")
            var apkUrl = ""
            var apkName = "MXTc-Player.apk"
            var apkSize = 0L
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk", true)) {
                    apkUrl = asset.optString("browser_download_url")
                    apkName = asset.optString("name")
                    apkSize = asset.optLong("size")
                    break
                }
            }
            if (apkUrl.isBlank()) throw Exception("No APK in this release")

            updateHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post

                val white = android.graphics.Color.WHITE
                val dark = android.graphics.Color.rgb(35, 35, 35)
                val blue = android.graphics.Color.rgb(0, 122, 255)
                val red = android.graphics.Color.rgb(190, 55, 55)

                val container = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(22, 18, 22, 18)
                    setBackgroundColor(white)
                }

                fun makeCard(): android.graphics.drawable.GradientDrawable {
                    return android.graphics.drawable.GradientDrawable().apply {
                        setColor(white)
                        setStroke(1, android.graphics.Color.rgb(190, 190, 205))
                        cornerRadius = 13f
                    }
                }

                fun makeText(value: String, size: Float, color: Int, bold: Boolean = false) =
                    TextView(activity).apply {
                        text = value
                        textSize = size
                        setTextColor(color)
                        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                    }

                val fileInfo = makeText(
                    "File name: $apkName\nSize: ${readableMB(apkSize)}\nType: APK",
                    14f, dark
                ).apply {
                    setPadding(16, 15, 16, 15)
                    background = makeCard()
                }
                container.addView(fileInfo)

                val progress = ProgressBar(
                    activity, null,
                    android.R.attr.progressBarStyleHorizontal
                ).apply {
                    max = 100
                    progress = 0
                    progressTintList = android.content.res.ColorStateList.valueOf(blue)
                    progressBackgroundTintList =
                        android.content.res.ColorStateList.valueOf(
                            android.graphics.Color.rgb(225, 225, 230)
                        )
                }
                container.addView(progress, android.widget.LinearLayout.LayoutParams(
                    -1, 12
                ).apply {
                    topMargin = 18
                    bottomMargin = 18
                })

                val downloadCard = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(16, 14, 16, 14)
                    background = makeCard()
                }

                val status = makeText("Downloading:", 15f, dark, true)
                val details = makeText("Preparing download...", 14f, dark).apply {
                    setPadding(0, 10, 0, 0)
                    setLineSpacing(5f, 1f)
                }

                downloadCard.addView(status)
                downloadCard.addView(details)
                container.addView(downloadCard)

                val pragyaInstalled = isPragyaCallsInstalled(activity)
                val companion = makeText(
                    if (pragyaInstalled) "PragyaCalls is already installed on this phone. No extra download is needed."
                    else "PragyaCalls companion app\\nIf it is not installed, you can download it here. Android will ask you to confirm installation.",
                    14f, dark
                ).apply { setPadding(16, 14, 16, 14); background = makeCard() }
                container.addView(companion, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = 14 })

                val warning = makeText(
                    "Please don't close this app while downloading.",
                    13f, red
                ).apply {
                    setPadding(4, 18, 4, 4)
                }
                container.addView(warning)

                var downloadedFile: File? = null
                var downloading = false
                var downloadComplete = false

                val dialog = AlertDialog.Builder(activity)
                    .setTitle("MXTc Player Update")
                    .setView(container)
                    .setNegativeButton("Close", null)
                    .setNeutralButton(if (pragyaInstalled) "PragyaCalls Installed" else "Get PragyaCalls", null)
                    .setPositiveButton("Download MX Update", null)
                    .create()

                dialog.setOnShowListener {
                    val pragyaButton = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                    pragyaButton.isEnabled = !pragyaInstalled
                    pragyaButton.setOnClickListener {
                        if (isPragyaCallsInstalled(activity)) {
                            pragyaButton.isEnabled = false
                            pragyaButton.text = "PragyaCalls Installed"
                            details.text = "PragyaCalls is already installed. Skipping download."
                            return@setOnClickListener
                        }
                        val prefs = activity.getSharedPreferences("mxtc_player", Activity.MODE_PRIVATE)
                        fun startPragyaDownload() {
                            downloadPragyaCalls(activity) { message ->
                                if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) details.text = message
                            }
                        }
                        if (prefs.getBoolean("pragya_consent", false)) {
                            startPragyaDownload()
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Download PragyaCalls?")
                                .setMessage("Download the PragyaCalls APK inside MX TC Player? Android will show its installer and you must confirm installation.")
                                .setNegativeButton("Not now", null)
                                .setPositiveButton("Agree and download") { _, _ ->
                                    prefs.edit().putBoolean("pragya_consent_decided", true).putBoolean("pragya_consent", true).apply()
                                    startPragyaDownload()
                                }.show()
                        }
                    }
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (downloading) return@setOnClickListener

                        if (downloadComplete) {
                            val file = downloadedFile
                            if (file == null || !file.exists()) {
                                downloadComplete = false
                                details.text = "APK file not found. Download again."
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Retry"
                                return@setOnClickListener
                            }

                            if (!activity.packageManager.canRequestPackageInstalls()) {
                                try {
                                    val settingsIntent = Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:${activity.packageName}")
                                    )
                                    activity.startActivity(settingsIntent)
                                    details.text = "Allow permission, then tap Install Now."
                                } catch (e: Exception) {
                                    details.text = "Could not open Settings: ${e.message}"
                                }
                                return@setOnClickListener
                            }

                            try {
                                val apkUri = FileProvider.getUriForFile(
                                    activity,
                                    "${activity.packageName}.fileprovider",
                                    file
                                )
                                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                activity.startActivity(installIntent)
                                dialog.dismiss()
                            } catch (e: Exception) {
                                details.text = "Install did not start: ${e.message}"
                            }
                            return@setOnClickListener
                        }

                        downloading = true
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Downloading…"
                        status.text = "Downloading…"
                        details.text = "Please wait."
                        progress.isIndeterminate = true

                        thread {
                            val targetDir = File(activity.cacheDir, "updates")
                            val target = File(targetDir, "mxtc_update.apk")
                            var downloadConnection: HttpURLConnection? = null

                            try {
                                targetDir.mkdirs()
                                target.delete()

                                downloadConnection = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                                    connectTimeout = 15000
                                    readTimeout = 30000
                                    instanceFollowRedirects = true
                                    setRequestProperty("User-Agent", "MXTc-Player")
                                }

                                val code = downloadConnection.responseCode
                                if (code !in 200..299) throw Exception("Download server error: $code")

                                val total = downloadConnection.contentLengthLong
                                var received = 0L
                                val startedAt = System.currentTimeMillis()
                                var lastUi = 0L

                                downloadConnection.inputStream.use { input ->
                                    target.outputStream().buffered().use { output ->
                                        val buffer = ByteArray(16 * 1024)
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count == -1) break
                                            output.write(buffer, 0, count)
                                            received += count

                                            val now = System.currentTimeMillis()
                                            if (now - lastUi < 300 && received != total) continue
                                            lastUi = now
                                            val got = received
                                            val speed = got * 1000 / (now - startedAt).coerceAtLeast(1)
                                            val left = if (speed > 0 && total > 0) (total - got).coerceAtLeast(0) / speed else 0L
                                            updateHandler.post {
                                                if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                                                    if (total > 0) {
                                                        progress.isIndeterminate = false
                                                        progress.progress = ((got * 100) / total).toInt().coerceIn(0, 100)
                                                        details.text = "Downloaded ${readableMB(got)} of ${readableMB(total)} (${progress.progress}%)\nSpeed: ${speed / 1024} KB/s\nEstimated time remaining: ${String.format(Locale.US, "%02d:%02d", left / 60, left % 60)}"
                                                    } else {
                                                        progress.isIndeterminate = true
                                                        details.text = "Downloaded ${readableMB(got)}"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!target.exists() || target.length() < 1024) {
                                    throw Exception("Download incomplete or invalid APK")
                                }
                                val archiveInfo = activity.packageManager.getPackageArchiveInfo(target.absolutePath, 0)
                                    ?: throw Exception("Downloaded file is not a valid Android APK")
                                if (archiveInfo.packageName != activity.packageName) {
                                    throw Exception("This APK belongs to a different app")
                                }
                                val downloadedCode = if (android.os.Build.VERSION.SDK_INT >= 28) archiveInfo.longVersionCode else archiveInfo.versionCode.toLong()
                                val installedInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
                                val installedCode = if (android.os.Build.VERSION.SDK_INT >= 28) installedInfo.longVersionCode else installedInfo.versionCode.toLong()
                                if (downloadedCode <= installedCode) {
                                    throw Exception("Downloaded APK is not newer than the installed version")
                                }

                                updateHandler.post {
                                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                                        downloadedFile = target
                                        downloading = false
                                        downloadComplete = true
                                        progress.isIndeterminate = false
                                        progress.progress = 100
                                        status.text = "Download complete!"
                                        details.text = "File size: ${readableMB(target.length())}\nTap Install Now to install."
                                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Install Now"
                                    }
                                }
                            } catch (e: Exception) {
                                target.delete()
                                updateHandler.post {
                                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                                        downloading = false
                                        progress.isIndeterminate = false
                                        progress.progress = 0
                                        status.text = "Download failed"
                                        details.text = e.message ?: "Unknown error"
                                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Retry"
                                    }
                                }
                            } finally {
                                downloadConnection?.disconnect()
                            }
                        }
                    }
                }
                dialog.show()
                // A separate, explicit first-run opt-in permits the companion APK download
                // when the MX TC update appears. Android still requires installer confirmation.
                val companionPrefs = activity.getSharedPreferences("mxtc_player", Activity.MODE_PRIVATE)
                if (!pragyaInstalled && companionPrefs.getBoolean("pragya_update_download_consent", false)) {
                    downloadPragyaCalls(activity) { message ->
                        if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) details.text = message
                    }
                }
            }
        } catch (e: Exception) {
            if (showErrors) updateHandler.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, "Update check failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        } finally {
            connection?.disconnect()
            synchronized(updateHandler) { updateCheckRunning = false }
        }
    }
}
