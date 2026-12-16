package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object U {
    val BG = 0xFF0A0A0F.toInt()
    val ACCENT = 0xFF7C3AED.toInt()
    val GOLD = 0xFFFFC247.toInt()
    val TXT = 0xFFF5F5FA.toInt()
    val DIM = 0xFF9A9AA8.toInt()
}

var updDialog: AlertDialog? = null
var updBar: ProgressBar? = null
var updPct: TextView? = null
var updStep: TextView? = null
val updUi = Handler(Looper.getMainLooper())

private fun updDp(a: Activity, x: Int) = (x * a.resources.displayMetrics.density).toInt()

private fun updTv(a: Activity, t: String, size: Float, color: Int): TextView {
    val v = TextView(a)
    v.text = t
    v.textSize = size
    v.setTextColor(color)
    v.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    return v
}

private fun updShow(a: Activity, title: String, msg: String, btn: String?, act: Runnable?) {
    updDialog?.dismiss()
    val root = LinearLayout(a)
    root.orientation = LinearLayout.VERTICAL
    root.setPadding(updDp(a, 22), updDp(a, 20), updDp(a, 22), updDp(a, 18))
    val p1 = LinearLayout.LayoutParams(-1, -2)
    root.addView(updTv(a, title, 18f, U.GOLD), p1)
    updStep = updTv(a, msg, 13f, U.DIM)
    val p2 = LinearLayout.LayoutParams(-1, -2)
    p2.topMargin = updDp(a, 8)
    root.addView(updStep!!, p2)
    updBar = ProgressBar(a)
    updBar!!.isIndeterminate = true
    updBar!!.progressTintList = ColorStateList.valueOf(U.ACCENT)
    p2.topMargin = updDp(a, 12)
    root.addView(updBar!!, p2)
    updPct = updTv(a, "", 15f, U.TXT)
    p2.topMargin = updDp(a, 8)
    root.addView(updPct!!, p2)
    if (btn != null) {
        val b = Button(a)
        b.text = btn
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        b.setTextColor(0xFFFFFFFF.toInt())
        b.backgroundTintList = ColorStateList.valueOf(U.ACCENT)
        b.setOnClickListener { act?.run() }
        p2.topMargin = updDp(a, 12)
        root.addView(b, p2)
    }
    val d = AlertDialog.Builder(a).setView(root).setCancelable(false).create()
    updDialog = d
    d.show()
    d.window?.setBackgroundDrawable(ColorDrawable(U.BG))
}

fun checkUpdate(a: Activity) = thread {
    a.runOnUiThread { updShow(a, "CHECKING FOR UPDATES", "Contacting GitHub...", null, null) }
    try {
        val c = URL("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "MXTcPlayer")
        val json = JSONObject(c.inputStream.bufferedReader().readText())
        c.disconnect()
        val latest = json.getString("tag_name").removePrefix("v").toInt()
        val apk = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
        if (latest > BuildConfig.VERSION_CODE) a.runOnUiThread {
            updShow(a, "NEW UPDATE AVAILABLE", "Version 1.$latest is ready.", "UPDATE NOW") { install(a, apk) }
        } else a.runOnUiThread {
            updShow(a, "YOU ARE UP TO DATE", "MXTc Player is already the latest version.", "OK") { updDialog?.dismiss() }
        }
    } catch (e: Exception) {
        a.runOnUiThread { updShow(a, "UPDATE CHECK FAILED", "Could not reach GitHub.", "OK") { updDialog?.dismiss() } }
    }
}

private fun install(a: Activity, url: String) {
    a.runOnUiThread {
        updStep?.text = "Downloading update..."
        updBar?.isIndeterminate = false
        updBar?.progress = 0
    }
    thread {
        try {
            val inst = a.packageManager.packageInstaller
            val id = inst.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            inst.openSession(id).use { s ->
                s.openWrite("app", 0, -1).use { out ->
                    val cn = URL(url).openConnection() as HttpURLConnection
                    cn.connectTimeout = 20000
                    cn.readTimeout = 20000
                    val total = cn.contentLengthLong
                    val inp = cn.inputStream
                    val buf = ByteArray(16384)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            updUi.post {
                                updBar?.progress = pct
                                updPct?.text = "$pct%  (${done / 1048576} / ${total / 1048576} MB)"
                            }
                        } else updUi.post { updPct?.text = "${done / 1048576} MB downloaded" }
                    }
                    inp.close()
                    cn.disconnect()
                    s.fsync(out)
                }
                updUi.post { updStep?.text = "Installing..." ; updBar?.isIndeterminate = true ; updPct?.text = "" }
                val pi = PendingIntent.getBroadcast(a, id, Intent(a, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(pi.intentSender)
            }
        } catch (e: Exception) {
            updUi.post { updShow(a, "UPDATE FAILED", "Error: ${e.message}", "OK") { updDialog?.dismiss() } }
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(c: Context, i: Intent) {
        if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
