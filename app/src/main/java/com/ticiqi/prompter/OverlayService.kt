package com.ticiqi.prompter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * 前台服务，负责把提词板作为系统悬浮窗显示在所有 App 之上。
 *
 * 悬浮窗只占屏幕上方一部分（默认 50%），并设置了 FLAG_NOT_FOCUSABLE：
 * 不抢键盘焦点，悬浮窗以外区域的触摸会直接交给下面的 App（如相机），
 * 所以屏幕下半部分的拍摄、暂停等操作完全不受影响。
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_SHOW = "com.ticiqi.prompter.action.SHOW"
        const val ACTION_REFRESH = "com.ticiqi.prompter.action.REFRESH"
        const val ACTION_STOP = "com.ticiqi.prompter.action.STOP"

        private const val CHANNEL_ID = "prompter_overlay"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var prefs: Prefs
    private lateinit var windowManager: WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: FrameLayout? = null
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var rootBackground: GradientDrawable
    private lateinit var prompter: PrompterView
    private lateinit var playButton: TextView
    private lateinit var hudView: TextView

    private var countingDown = false
    private var countdownLeft = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 用 startForegroundService 启动时必须尽快调用 startForeground
        startInForeground()
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                if (rootView == null) stopSelf() else applySettings(resetPosition = false)
            }
            else -> {
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (rootView == null) createOverlay() else applySettings(resetPosition = true)
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val root = rootView ?: return
        layoutParams.height = overlayHeightPx()
        windowManager.updateViewLayout(root, layoutParams)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        rootView?.let { root ->
            prompter.playing = false
            runCatching { windowManager.removeView(root) }
        }
        rootView = null
        super.onDestroy()
    }

    // ---------------- 悬浮窗 ----------------

    private fun createOverlay() {
        val root = FrameLayout(this)
        rootBackground = GradientDrawable().apply {
            val r = dp(14f)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        root.background = rootBackground

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // 顶部控制条
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = dp(6f).toInt()
            setPadding(p, p, p, dp(2f).toInt())
        }
        playButton = makeButton("开始", accent = true) { onPlayPressed() }
        bar.addView(playButton, buttonParams(1.4f))
        bar.addView(makeButton("慢") { changeSpeed(-1) }, buttonParams())
        bar.addView(makeButton("快") { changeSpeed(+1) }, buttonParams())
        bar.addView(makeButton("字−") { changeFont(-2) }, buttonParams())
        bar.addView(makeButton("字+") { changeFont(+2) }, buttonParams())
        bar.addView(makeButton("重来") { restart() }, buttonParams())
        bar.addView(makeButton("编辑") { openEditor() }, buttonParams())
        bar.addView(makeButton("关闭") { stopSelf() }, buttonParams())
        column.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 台词区
        prompter = PrompterView(this).apply {
            onTap = { onPlayPressed() }
            onReachEnd = {
                playButton.text = "开始"
                showHud("已到结尾")
            }
        }
        column.addView(prompter, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // 底部拖动条：调整悬浮窗高度
        column.addView(makeResizeHandle(), LinearLayout.LayoutParams(MATCH_PARENT, dp(22f).toInt()))

        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // 中间的提示 / 倒计时
        hudView = TextView(this).apply {
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            val p = dp(14f).toInt()
            setPadding(p * 2, p, p * 2, p)
            background = GradientDrawable().apply {
                cornerRadius = dp(16f)
                setColor(0xB3000000.toInt())
            }
            visibility = View.GONE
        }
        root.addView(hudView, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        layoutParams = WindowManager.LayoutParams(
            MATCH_PARENT,
            overlayHeightPx(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 不抢焦点；悬浮窗以外的触摸交给下面的 App
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        rootView = root
        applySettings(resetPosition = true)
        windowManager.addView(root, layoutParams)
    }

    private fun applySettings(resetPosition: Boolean) {
        val root = rootView ?: return
        if (resetPosition) {
            cancelCountdown()
            prompter.playing = false
            prompter.setScript(prefs.script)
            playButton.text = "开始"
        }
        prompter.setFontSizeSp(prefs.fontSp.toFloat())
        prompter.speedPxPerSec = speedPx()
        val alpha = (prefs.opacity * 255 / 100).coerceIn(0, 255)
        rootBackground.setColor(Color.argb(alpha, 0, 0, 0))
        layoutParams.height = overlayHeightPx()
        if (root.isAttachedToWindow) windowManager.updateViewLayout(root, layoutParams)
    }

    // ---------------- 控制 ----------------

    private fun onPlayPressed() {
        when {
            countingDown -> {
                cancelCountdown()
                playButton.text = "开始"
            }
            prompter.playing -> {
                prompter.playing = false
                playButton.text = "开始"
            }
            else -> {
                if (prompter.isAtEnd()) prompter.scrollPos = 0f
                if (prefs.countdown) startCountdown() else startPlaying()
            }
        }
    }

    private fun startPlaying() {
        prompter.playing = true
        playButton.text = "暂停"
    }

    private val countdownTick = object : Runnable {
        override fun run() {
            if (countdownLeft > 0) {
                hudView.textSize = 56f
                hudView.text = countdownLeft.toString()
                hudView.visibility = View.VISIBLE
                countdownLeft--
                handler.postDelayed(this, 1000)
            } else {
                countingDown = false
                hudView.visibility = View.GONE
                startPlaying()
            }
        }
    }

    private fun startCountdown() {
        handler.removeCallbacks(hideHud)
        countingDown = true
        countdownLeft = 3
        playButton.text = "取消"
        handler.post(countdownTick)
    }

    private fun cancelCountdown() {
        if (!countingDown) return
        countingDown = false
        handler.removeCallbacks(countdownTick)
        hudView.visibility = View.GONE
    }

    private val hideHud = Runnable { if (!countingDown) hudView.visibility = View.GONE }

    private fun showHud(text: String) {
        if (countingDown) return
        hudView.textSize = 20f
        hudView.text = text
        hudView.visibility = View.VISIBLE
        handler.removeCallbacks(hideHud)
        handler.postDelayed(hideHud, 900)
    }

    private fun changeSpeed(delta: Int) {
        val v = (prefs.speed + delta).coerceIn(Prefs.SPEED_MIN, Prefs.SPEED_MAX)
        prefs.speed = v
        prompter.speedPxPerSec = speedPx()
        showHud("速度 $v")
    }

    private fun changeFont(delta: Int) {
        val v = (prefs.fontSp + delta).coerceIn(Prefs.FONT_MIN, Prefs.FONT_MAX)
        prefs.fontSp = v
        prompter.setFontSizeSp(v.toFloat())
        showHud("字号 $v")
    }

    private fun restart() {
        cancelCountdown()
        prompter.playing = false
        prompter.scrollPos = 0f
        playButton.text = "开始"
        showHud("回到开头")
    }

    /** 收起提词板并回到编辑界面（否则提词板会挡住输入框） */
    private fun openEditor() {
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        stopSelf()
    }

    private fun makeResizeHandle(): View {
        val frame = FrameLayout(this)
        val pill = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2f)
                setColor(0x99FFFFFF.toInt())
            }
        }
        frame.addView(pill, FrameLayout.LayoutParams(dp(44f).toInt(), dp(4f).toInt(), Gravity.CENTER))

        var startRawY = 0f
        var startHeight = 0
        frame.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawY = e.rawY
                    startHeight = layoutParams.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val screen = screenHeightPx()
                    val h = (startHeight + (e.rawY - startRawY)).toInt().coerceIn(
                        screen * Prefs.HEIGHT_MIN / 100,
                        screen * Prefs.HEIGHT_MAX / 100
                    )
                    if (h != layoutParams.height) {
                        layoutParams.height = h
                        rootView?.let { windowManager.updateViewLayout(it, layoutParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.heightPct = (layoutParams.height * 100f / screenHeightPx()).roundToInt()
                        .coerceIn(Prefs.HEIGHT_MIN, Prefs.HEIGHT_MAX)
                    true
                }
                else -> false
            }
        }
        return frame
    }

    // ---------------- 工具 ----------------

    private fun makeButton(label: String, accent: Boolean = false, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            maxLines = 1
            val v = dp(7f).toInt()
            setPadding(0, v, 0, v)
            val shape = GradientDrawable().apply {
                cornerRadius = dp(8f)
                setColor(if (accent) 0xFFFF7A00.toInt() else 0x40FFFFFF)
            }
            background = RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape, null)
            setOnClickListener { onClick() }
        }

    private fun buttonParams(weight: Float = 1f) =
        LinearLayout.LayoutParams(0, WRAP_CONTENT, weight).apply {
            val m = dp(3f).toInt()
            setMargins(m, 0, m, 0)
        }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun speedPx(): Float = dp(prefs.speed * Prefs.DP_PER_SECOND_PER_LEVEL)

    private fun screenHeightPx(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            resources.displayMetrics.heightPixels
        }

    private fun overlayHeightPx(): Int = screenHeightPx() * prefs.heightPct / 100

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "提词板", NotificationManager.IMPORTANCE_LOW).apply {
                description = "提词板显示时的常驻通知"
                setShowBadge(false)
            }
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("提词板已开启")
            .setContentText("点「关闭提词板」可收起")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notify), "关闭提词板", stopIntent
                ).build()
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
