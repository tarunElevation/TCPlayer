package com.tarunchauhan.tcplayer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

object ProfileStore {
    fun prefs(c: Context) = c.getSharedPreferences("mxtc_profile", Context.MODE_PRIVATE)
    fun name(c: Context): String = prefs(c).getString("name", null) ?: "Guest"
    fun file(c: Context) = File(c.filesDir, "profile.jpg")
    fun photo(c: Context): Bitmap? =
        if (file(c).exists()) BitmapFactory.decodeFile(file(c).path) else null
}

class ProfileActivity : Activity() {
    private lateinit var avatar: ImageView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        body.addView(TextView(this).apply {
            text = "Profile"
            textSize = 24f
            setTextColor(Color.WHITE)
        })
        avatar = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        body.addView(avatar, LinearLayout.LayoutParams(dp(140), dp(140)).apply { topMargin = dp(20) })
        val input = EditText(this).apply {
            hint = "Your name"
            setText(ProfileStore.prefs(context).getString("name", ""))
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        body.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        fun button(label: String, run: () -> Unit) = body.addView(Button(this).apply {
            text = label
            setOnClickListener { run() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        button("Change photo") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 1)
        }
        button("Remove photo") {
            ProfileStore.file(this).delete()
            showPhoto()
        }
        button("Save") {
            val name = input.text.toString().trim()
            ProfileStore.prefs(this).edit().putString("name", name.ifEmpty { null }).apply()
            finish()
        }
        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#171D26"))
            addView(body)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(root)
        showPhoto()
    }

    private fun showPhoto() {
        val image = ProfileStore.photo(this)
        if (image != null) avatar.setImageBitmap(image)
        else avatar.setImageResource(android.R.drawable.ic_menu_camera)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 1 || resultCode != RESULT_OK) return
        try {
            val full = load(uri)
            val side = minOf(full.width, full.height)
            val square = Bitmap.createBitmap(full, (full.width - side) / 2,
                (full.height - side) / 2, side, side)
            ProfileStore.file(this).outputStream().use {
                Bitmap.createScaledBitmap(square, 384, 384, true)
                    .compress(Bitmap.CompressFormat.JPEG, 90, it)
            }
            showPhoto()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not load photo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun load(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { dec, info, _ ->
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                dec.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 768))
            }
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = maxOf(1, minOf(o.outWidth, o.outHeight) / 768)
        o.inJustDecodeBounds = false
        return contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o)!! }
    }
}
