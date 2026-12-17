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

private val updateHandler = Handler(Looper.getMainLooper())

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

fun checkUpdate(activity: Activity) {
    if (activity.isFinishing || activity.isDestroyed) return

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

            if (compareVersions(latestVersion, currentVersion) <= 0) {
                updateHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, "आपका MXTc Player पहले से नवीनतम है।", Toast.LENGTH_SHORT).show()
                    }
                }
                return@thread
            }

            val assets = json.optJSONArray("assets") ?: throw Exception("APK उपलब्ध नहीं है")
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk", true)) {
                    apkUrl = asset.optString("browser_download_url")
                    break
                }
            }
            if (apkUrl.isBlank()) throw Exception("इस रिलीज़ में APK नहीं मिला")

            updateHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post

                val container = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding(48, 24, 48, 8)
                }
                val status = TextView(activity).apply {
                    text = "नया संस्करण $latestVersion उपलब्ध है।"
                    textSize = 16f
                }
                val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = 0
                }
                val details = TextView(activity).apply {
                    text = "डाउनलोड शुरू करने के लिए नीचे दबाएँ।"
                    textSize = 13f
                    setPadding(0, 12, 0, 8)
                }
                container.addView(status)
                container.addView(progress)
                container.addView(details)

                var downloadedFile: File? = null
                var downloading = false
                var downloadComplete = false

                val dialog = AlertDialog.Builder(activity)
                    .setTitle("MXTc Player Update")
                    .setView(container)
                    .setNegativeButton("बंद करें", null)
                    .setPositiveButton("Download", null)
                    .create()

                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (downloading) return@setOnClickListener

                        if (downloadComplete) {
                            val file = downloadedFile
                            if (file == null || !file.exists()) {
                                downloadComplete = false
                                details.text = "APK फ़ाइल नहीं मिली। फिर से डाउनलोड करें।"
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
                                    details.text = "अनुमति दें, फिर Install Now दबाएँ।"
                                } catch (e: Exception) {
                                    details.text = "Settings खोलने में समस्या: ${e.message}"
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
                                details.text = "इंस्टॉल शुरू नहीं हुआ: ${e.message}"
                            }
                            return@setOnClickListener
                        }

                        downloading = true
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = "Downloading…"
                        status.text = "नया संस्करण डाउनलोड हो रहा है…"
                        details.text = "कृपया प्रतीक्षा करें।"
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
                                if (code !in 200..299) throw Exception("डाउनलोड सर्वर त्रुटि: $code")

                                val total = downloadConnection.contentLengthLong
                                var received = 0L

                                downloadConnection.inputStream.use { input ->
                                    target.outputStream().buffered().use { output ->
                                        val buffer = ByteArray(16 * 1024)
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count == -1) break
                                            output.write(buffer, 0, count)
                                            received += count

                                            updateHandler.post {
                                                if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                                                    if (total > 0) {
                                                        progress.isIndeterminate = false
                                                        progress.progress = ((received * 100) / total).toInt().coerceIn(0, 100)
                                                        details.text = "${progress.progress}%  •  ${readableMB(received)} / ${readableMB(total)}  •  शेष ${readableMB((total - received).coerceAtLeast(0))}"
                                                    } else {
                                                        progress.isIndeterminate = true
                                                        details.text = "${readableMB(received)} डाउनलोड हुए"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!target.exists() || target.length() < 1024) {
                                    throw Exception("डाउनलोड अधूरा है या APK अमान्य है")
                                }

                                updateHandler.post {
                                    if (!activity.isFinishing && !activity.isDestroyed && dialog.isShowing) {
                                        downloadedFile = target
                                        downloading = false
                                        downloadComplete = true
                                        progress.isIndeterminate = false
                                        progress.progress = 100
                                        status.text = "डाउनलोड पूरा हुआ!"
                                        details.text = "फ़ाइल आकार: ${readableMB(target.length())}\nइंस्टॉल करने के लिए Install Now दबाएँ।"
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
                                        status.text = "डाउनलोड पूरा नहीं हुआ"
                                        details.text = e.message ?: "अज्ञात त्रुटि"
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
            }
        } catch (e: Exception) {
            updateHandler.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, "अपडेट जाँच नहीं हो सकी: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        } finally {
            connection?.disconnect()
        }
    }
}
