package com.synox.soundpad

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.FileInputStream
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val ACTION_STOP = "com.synox.soundpad.ACTION_STOP"
        const val ACTION_REFRESH = "com.synox.soundpad.ACTION_REFRESH"
        private const val CHANNEL_ID = "soundpad_overlay_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
        var onStateChanged: (() -> Unit)? = null
    }

    private lateinit var windowManager: WindowManager
    private lateinit var audioManager: AudioManager

    private var bubbleView: View? = null
    private var panelView: View? = null
    private var gridContainer: LinearLayout? = null
    private var volumeSeekBar: SeekBar? = null

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var panelParams: WindowManager.LayoutParams

    private var mediaPlayer: MediaPlayer? = null
    private var currentlyPlayingId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        startForegroundNotification()
        initLayoutParams()
        showBubble()

        isRunning = true
        onStateChanged?.invoke()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                if (panelView != null) {
                    populateSoundGrid()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopPlayback()
        removeViewSafe(bubbleView)
        removeViewSafe(panelView)
        bubbleView = null
        panelView = null
        isRunning = false
        onStateChanged?.invoke()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SoundPad Floating Overlay",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the floating soundboard active over games and apps"
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SoundPad Active")
            .setContentText("Tap floating bubble to open soundboard")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setOngoing(true)
            .build()

        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notification, serviceType)
    }

    private fun initLayoutParams() {
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(180)
        }

        panelParams = WindowManager.LayoutParams(
            dp(265),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(140)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        removeViewSafe(panelView)
        panelView = null
        gridContainer = null
        if (bubbleView != null) return

        val bubble = TextView(this).apply {
            text = if (currentlyPlayingId != null) "■" else "🔊"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            width = dp(52)
            height = dp(52)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6141926"))
                setStroke(
                    dp(2),
                    Color.parseColor(if (currentlyPlayingId != null) "#00E676" else "#00E5FF")
                )
            }
            elevation = dp(8).toFloat()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x
                    initialY = bubbleParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        bubbleParams.x = initialX + dx
                        bubbleParams.y = initialY + dy
                        updateViewSafe(bubble, bubbleParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        panelParams.x = bubbleParams.x
                        panelParams.y = bubbleParams.y
                        showPanel()
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = bubble
        try {
            windowManager.addView(bubble, bubbleParams)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showPanel() {
        removeViewSafe(bubbleView)
        bubbleView = null
        if (panelView != null) return

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#EB121622"))
                setStroke(dp(1), Color.parseColor("#6600E5FF"))
            }
            elevation = dp(12).toFloat()
        }

        // Draggable header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(2), dp(8))
        }

        val title = TextView(this).apply {
            text = "⚡ SoundPad"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E5FF"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnMinimize = createHeaderButton("—", "#252C42") {
            bubbleParams.x = panelParams.x
            bubbleParams.y = panelParams.y
            showBubble()
        }

        val btnClose = createHeaderButton("✕", "#4D1E2A") {
            stopSelf()
        }

        header.addView(title)
        header.addView(btnMinimize)
        header.addView(btnClose)

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = initialX + (event.rawX - touchX).toInt()
                    panelParams.y = initialY + (event.rawY - touchY).toInt()
                    updateViewSafe(root, panelParams)
                    true
                }
                else -> false
            }
        }
        root.addView(header)

        // Scrollable 2-column sound grid capped at 220dp
        val scrollView = object : ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxSpec = MeasureSpec.makeMeasureSpec(dp(220), MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, maxSpec)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
        }

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        gridContainer = grid
        scrollView.addView(grid)
        root.addView(scrollView)

        populateSoundGrid()

        // Bottom controls: Volume + STOP button
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }

        val volIcon = TextView(this).apply {
            text = "🔉"
            textSize = 14f
            setPadding(0, 0, dp(4), 0)
        }

        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val seekBar = SeekBar(this).apply {
            max = maxVol
            progress = curVol
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        volumeSeekBar = seekBar

        val btnStop = TextView(this).apply {
            text = "■ STOP"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#FF3B5C"))
            }
            setOnClickListener { stopPlayback() }
        }

        controls.addView(volIcon)
        controls.addView(seekBar)
        controls.addView(btnStop)
        root.addView(controls)

        panelView = root
        try {
            windowManager.addView(root, panelParams)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun createHeaderButton(label: String, bgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            width = dp(28)
            height = dp(28)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(6)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun populateSoundGrid() {
        val container = gridContainer ?: return
        container.removeAllViews()

        val sounds = SoundStore.getAll(this)
        if (sounds.isEmpty()) {
            val emptyText = TextView(this).apply {
                text = "No sounds added yet.\nOpen SoundPad app to import MP3/WAV files."
                textSize = 12f
                setTextColor(Color.parseColor("#9BA3B8"))
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(16), dp(8), dp(16))
            }
            container.addView(emptyText)
            return
        }

        for (i in sounds.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
            }

            row.addView(createSoundTile(sounds[i], addEndMargin = true))
            if (i + 1 < sounds.size) {
                row.addView(createSoundTile(sounds[i + 1], addEndMargin = false))
            } else {
                val spacer = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
                }
                row.addView(spacer)
            }
            container.addView(row)
        }
    }

    private fun createSoundTile(item: SoundItem, addEndMargin: Boolean): TextView {
        val isPlaying = currentlyPlayingId == item.id
        val accentColor = try {
            Color.parseColor(item.colorHex)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }

        return TextView(this).apply {
            text = if (isPlaying) "■ ${item.name}" else "▶ ${item.name}"
            textSize = 11.5f
            setTypeface(null, if (isPlaying) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (isPlaying) Color.BLACK else Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(44)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                if (isPlaying) {
                    setColor(accentColor)
                } else {
                    setColor(Color.parseColor("#1E2436"))
                    setStroke(dp(1), accentColor)
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (addEndMargin) marginEnd = dp(6)
            }
            setOnClickListener { togglePlay(item) }
        }
    }

    private fun togglePlay(item: SoundItem) {
        if (currentlyPlayingId == item.id) {
            stopPlayback()
            return
        }
        stopPlayback()

        val file = SoundStore.getFile(this, item)
        if (!file.exists()) {
            Toast.makeText(this, "Audio file missing", Toast.LENGTH_SHORT).show()
            populateSoundGrid()
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                FileInputStream(file).use { fis ->
                    setDataSource(fis.fd)
                }
                setOnCompletionListener {
                    currentlyPlayingId = null
                    populateSoundGrid()
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            currentlyPlayingId = item.id
            volumeSeekBar?.progress = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            populateSoundGrid()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not play ${item.name}", Toast.LENGTH_SHORT).show()
            stopPlayback()
        }
    }

    private fun stopPlayback() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        }
        mediaPlayer = null
        currentlyPlayingId = null
        populateSoundGrid()
    }

    private fun removeViewSafe(view: View?) {
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateViewSafe(view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
