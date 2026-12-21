package com.synox.soundpad

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.FileInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var btnToggleOverlay: TextView
    private lateinit var statusLabel: TextView
    private lateinit var listContainer: LinearLayout

    private var previewPlayer: MediaPlayer? = null
    private var previewPlayingId: String? = null

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        var imported = 0
        uris.forEach { uri ->
            if (SoundStore.importFromUri(this, uri) != null) imported++
        }
        if (imported > 0) {
            Toast.makeText(this, "Added $imported sound(s)", Toast.LENGTH_SHORT).show()
            refreshList()
            notifyOverlayRefresh()
        } else {
            Toast.makeText(this, "Could not import selected audio", Toast.LENGTH_SHORT).show()
        }
    }

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateOverlayButton()
        if (Settings.canDrawOverlays(this)) {
            startOverlayWithChecks()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        launchOverlayService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()

        OverlayService.onStateChanged = {
            runOnUiThread { updateOverlayButton() }
        }
    }

    override fun onResume() {
        super.onResume()
        updateOverlayButton()
        refreshList()
    }

    override fun onPause() {
        stopPreview()
        super.onPause()
    }

    override fun onDestroy() {
        OverlayService.onStateChanged = null
        stopPreview()
        super.onDestroy()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D101A"))
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        // Respect status bar and gesture nav bar on Android 15+
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.setPadding(
                dp(16),
                bars.top + dp(16),
                dp(16),
                bars.bottom + dp(16)
            )
            insets
        }

        // App Header
        val title = TextView(this).apply {
            text = "⚡ SoundPad"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val subtitle = TextView(this).apply {
            text = "Floating Soundboard for Games & Voice Notes"
            textSize = 13f
            setTextColor(Color.parseColor("#8E97B0"))
            setPadding(0, dp(2), 0, dp(16))
        }
        content.addView(title)
        content.addView(subtitle)

        // Launch Overlay Card
        val controlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#171C2B"))
                setStroke(dp(1), Color.parseColor("#2A324B"))
            }
        }

        statusLabel = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor("#A5AEC4"))
            setPadding(0, 0, 0, dp(10))
        }

        btnToggleOverlay = TextView(this).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                if (OverlayService.isRunning) {
                    stopService(Intent(this@MainActivity, OverlayService::class.java))
                } else {
                    startOverlayWithChecks()
                }
            }
        }

        controlCard.addView(statusLabel)
        controlCard.addView(btnToggleOverlay)
        content.addView(controlCard)

        // Action Row: My Sounds + Add Button
        val libraryHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(20), 0, dp(10))
        }

        val libTitle = TextView(this).apply {
            text = "My Sounds"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnAdd = TextView(this).apply {
            text = "+ Add Audio"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#6C63FF"))
            }
            setOnClickListener {
                pickAudioLauncher.launch(arrayOf("audio/*"))
            }
        }

        libraryHeader.addView(libTitle)
        libraryHeader.addView(btnAdd)
        content.addView(libraryHeader)

        // Sound List
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        content.addView(scroll)

        // Tip Footer
        val tip = TextView(this).apply {
            text = "Tip: For cleanest mic pickup in games or voice notes, play without earphones and keep media volume at 70–90%."
            textSize = 11.5f
            setTextColor(Color.parseColor("#7E879E"))
            setPadding(dp(4), dp(12), dp(4), 0)
        }
        content.addView(tip)

        root.addView(
            content,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
    }

    private fun updateOverlayButton() {
        val hasPerm = Settings.canDrawOverlays(this)
        if (OverlayService.isRunning) {
            statusLabel.text = "● Floating bubble is currently active"
            statusLabel.setTextColor(Color.parseColor("#00E676"))
            btnToggleOverlay.text = "Stop Floating SoundPad"
            btnToggleOverlay.setTextColor(Color.WHITE)
            btnToggleOverlay.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#FF3B5C"))
            }
        } else {
            statusLabel.text = if (hasPerm) {
                "Overlay permission granted — ready to launch"
            } else {
                "Tap below to enable 'Display over other apps' permission"
            }
            statusLabel.setTextColor(Color.parseColor("#A5AEC4"))
            btnToggleOverlay.text = if (hasPerm) "Launch Floating SoundPad" else "Grant Overlay Permission"
            btnToggleOverlay.setTextColor(Color.BLACK)
            btnToggleOverlay.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#00E5FF"))
            }
        }
    }

    private fun startOverlayWithChecks() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermLauncher.launch(intent)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        launchOverlayService()
    }

    private fun launchOverlayService() {
        val intent = Intent(this, OverlayService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun notifyOverlayRefresh() {
        if (OverlayService.isRunning) {
            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_REFRESH
            }
            startService(intent)
        }
    }

    private fun refreshList() {
        listContainer.removeAllViews()
        val sounds = SoundStore.getAll(this)

        if (sounds.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No audio clips yet.\nTap '+ Add Audio' to pick MP3, WAV, or M4A files from your phone."
                textSize = 13.5f
                setTextColor(Color.parseColor("#8891A8"))
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(36))
            }
            listContainer.addView(empty)
            return
        }

        sounds.forEach { item ->
            listContainer.addView(createSoundRow(item))
        }
    }

    private fun createSoundRow(item: SoundItem): LinearLayout {
        val isPlaying = previewPlayingId == item.id
        val accent = try {
            Color.parseColor(item.colorHex)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#171C2B"))
                setStroke(dp(1), if (isPlaying) accent else Color.parseColor("#242B40"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val btnPlay = TextView(this).apply {
            text = if (isPlaying) "■" else "▶"
            textSize = 14f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            width = dp(36)
            height = dp(36)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
            setOnClickListener { togglePreview(item) }
        }

        val nameView = TextView(this).apply {
            text = item.name
            textSize = 14.5f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { togglePreview(item) }
        }

        val btnRename = TextView(this).apply {
            text = "✎"
            textSize = 15f
            setTextColor(Color.parseColor("#B0B8CC"))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showRenameDialog(item) }
        }

        val btnDelete = TextView(this).apply {
            text = "🗑"
            textSize = 15f
            setTextColor(Color.parseColor("#FF5252"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener {
                if (previewPlayingId == item.id) stopPreview()
                SoundStore.delete(this@MainActivity, item.id)
                refreshList()
                notifyOverlayRefresh()
            }
        }

        row.addView(btnPlay)
        row.addView(nameView)
        row.addView(btnRename)
        row.addView(btnDelete)
        return row
    }

    private fun togglePreview(item: SoundItem) {
        if (previewPlayingId == item.id) {
            stopPreview()
            return
        }
        stopPreview()

        val file = SoundStore.getFile(this, item)
        if (!file.exists()) return

        try {
            previewPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                FileInputStream(file).use { fis -> setDataSource(fis.fd) }
                setOnCompletionListener {
                    previewPlayingId = null
                    refreshList()
                }
                prepare()
                start()
            }
            previewPlayingId = item.id
            refreshList()
        } catch (_: Exception) {
            Toast.makeText(this, "Cannot play this file", Toast.LENGTH_SHORT).show()
            stopPreview()
        }
    }

    private fun stopPreview() {
        try {
            previewPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        }
        previewPlayer = null
        previewPlayingId = null
        if (::listContainer.isInitialized) refreshList()
    }

    private fun showRenameDialog(item: SoundItem) {
        val input = EditText(this).apply {
            setText(item.name)
            setTextColor(Color.WHITE)
            setSelection(item.name.length)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Sound")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                SoundStore.rename(this, item.id, input.text.toString())
                refreshList()
                notifyOverlayRefresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
