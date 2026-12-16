package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

fun checkUpdate(activity: Activity) {
    val repo = BuildConfig.REPO.trim()
    if (repo.isEmpty()) return

    val ui = Handler(Looper.getMainLooper())
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    val boxBg = GradientDrawable().apply {
        setColor(Color.parseColor("#14131E"))
        cornerRadius = dp(18).toFloat()
        setStroke(dp(1), Color.parseColor("#2E2B45"))
    }

    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = boxBg
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }

    val titleTv = TextView(activity).apply {
        text = "Checking for Update..."
        textSize = 17f
        setTextColor(Color.parseColor("#FFC247"))
        typeface = Typeface.DEFAULT_BOLD
    }

    val statusTv = TextView(activity).apply {
        text = "Connecting to release server"
        textSize = 13.5f
        setTextColor(Color.parseColor("#D5D2E8"))
        setPadding(0, dp(8), 0, dp(10))
    }

    val pctTv = TextView(activity).apply {
        text = ""
        textSize = 15f
        setTextColor(Color.parseColor("#6EE7B7"))
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.END
        visibility = View.GONE
    }

    val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        max = 100
        progress = 0
    }

    val actionBtn = TextView(activity).apply {
        text = "Close"
        textSize = 14f
        setTextColor(Color.parseColor("#0A0A0F"))
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#FFC247"))
            cornerRadius = dp(12).toFloat()
        }
        setPadding(dp(16), dp(11), dp(16), dp(11))
    }

    box.addView(titleTv)
    box.addView(statusTv)
    box.addView(pctTv)
    box.addView(bar, LinearLayout.LayoutParams(-1, dp(14)).apply { topMargin = dp(4); bottomMargin = dp(14) })
    box.addView(actionBtn, LinearLayout.LayoutParams(-1, -2))

    val dialog = AlertDialog.Builder(activity)
        .setView(box)
        .setCancelable(false)
        .create()

    actionBtn.setOnClickListener { dialog.dismiss() }
    dialog.show()
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

    fun triggerApkInstall(apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            ui.post {
                titleTv.text = "Permission Required"
                statusTv.text = "Allow 'Install unknown apps' for MXTc Player, then tap Install."
                bar.visibility = View.GONE
                actionBtn.text = "Open Settings"
                actionBtn.setOnClickListener {
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).setData(Uri.parse("package:${activity.packageName}"))
                    )
                }
            }
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    Thread {
        try {
            val apiUrl = URL("https://api.github.com/repos/$repo/releases/latest")
            val conn = (apiUrl.openConnection() as HttpURLConnection).apply {
                setRequestProperty("Accept", "application/vnd.github+json")
                connectTimeout = 10000
                readTimeout = 10000
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").removePrefix("v")
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i)
                    val dl = a?.optString("browser_download_url", "") ?: ""
                    if (dl.endsWith(".apk")) { apkUrl = dl; break }
                }
            }

            if (tag.isEmpty() || apkUrl.isEmpty() || tag == BuildConfig.VERSION_NAME) {
                ui.post {
                    titleTv.text = "You Are Up to Date"
                    statusTv.text = "Current version: ${BuildConfig.VERSION_NAME}"
                    bar.visibility = View.GONE
                    pctTv.visibility = View.GONE
                    actionBtn.text = "OK"
                }
                return@Thread
            }

            ui.post {
                titleTv.text = "Updating to v$tag"
                statusTv.text = "Downloading update..."
                bar.isIndeterminate = false
                bar.progress = 0
                pctTv.visibility = View.VISIBLE
                pctTv.text = "0%"
                actionBtn.text = "Hide"
            }

            val outDir = File(activity.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(outDir, "mxtc_update.apk")
            val dlConn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
            }
            val total = dlConn.contentLength.toLong()
            var readSoFar = 0L
            var lastPct = -1

            dlConn.inputStream.use { input ->
                FileOutputStream(apkFile).use { out ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readSoFar += n
                        if (total > 0L) {
                            val pct = ((readSoFar * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                ui.post {
                                    bar.progress = pct
                                    pctTv.text = "$pct%"
                                    statusTv.text = "Downloading: ${readSoFar / 1024} KB / ${total / 1024} KB"
                                }
                            }
                        }
                    }
                }
            }
            dlConn.disconnect()

            ui.post {
                titleTv.text = "Download Complete (100%)"
                statusTv.text = "Launching installer..."
                bar.progress = 100
                pctTv.text = "100%"
                actionBtn.text = "Install Now"
                actionBtn.setOnClickListener { triggerApkInstall(apkFile) }
            }
            triggerApkInstall(apkFile)
        } catch (e: Exception) {
            ui.post {
                titleTv.text = "Update Check Failed"
                statusTv.text = e.message ?: "Network error"
                bar.visibility = View.GONE
                pctTv.visibility = View.GONE
                actionBtn.text = "Close"
            }
        }
    }.start()
}
