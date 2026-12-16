package com.tarunchauhan.tcplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import org.json.JSONObject
import java.net.URL
import kotlin.concurrent.thread

fun checkUpdate(a: Activity) = thread {
    try {
        val json = JSONObject(URL("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest").readText())
        val latest = json.getString("tag_name").removePrefix("v").toInt()
        val apk = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
        if (latest > BuildConfig.VERSION_CODE) a.runOnUiThread {
            if (!a.isFinishing) AlertDialog.Builder(a)
                .setIcon(R.mipmap.ic_launcher)
                .setTitle("Naya update aaya hai")
                .setMessage("Version 1.$latest install karein?")
                .setPositiveButton("Update") { _, _ -> install(a, apk) }
                .setNegativeButton("Baad mein", null).show()
        }
    } catch (e: Exception) { }
}

private fun install(a: Activity, url: String) {
    Toast.makeText(a, "Download ho raha hai...", Toast.LENGTH_LONG).show()
    thread {
        try {
            val installer = a.packageManager.packageInstaller
            val id = installer.createSession(
                PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            installer.openSession(id).use { s ->
                s.openWrite("app", 0, -1).use { out ->
                    URL(url).openStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val done = PendingIntent.getBroadcast(a, id, Intent(a, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(done.intentSender)
            }
        } catch (e: Exception) {
            a.runOnUiThread { Toast.makeText(a, "Update fail hua, dobara try karein", Toast.LENGTH_LONG).show() }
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
