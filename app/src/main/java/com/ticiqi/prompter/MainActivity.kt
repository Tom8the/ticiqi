package com.ticiqi.prompter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private companion object {
        const val REQ_NOTIFICATION = 1
    }

    private lateinit var prefs: Prefs
    private lateinit var scriptEdit: EditText
    private lateinit var charCount: TextView
    private lateinit var speedSeek: SeekBar
    private lateinit var speedValue: TextView
    private lateinit var fontSeek: SeekBar
    private lateinit var fontValue: TextView
    private lateinit var opacitySeek: SeekBar
    private lateinit var opacityValue: TextView
    private lateinit var heightSeek: SeekBar
    private lateinit var heightValue: TextView
    private lateinit var countdownSwitch: Switch

    /** 去系统设置开权限后，回来时自动继续启动 */
    private var pendingStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        setupEdgeToEdge()

        scriptEdit = findViewById(R.id.script)
        charCount = findViewById(R.id.charCount)
        speedSeek = findViewById(R.id.speedSeek)
        speedValue = findViewById(R.id.speedValue)
        fontSeek = findViewById(R.id.fontSeek)
        fontValue = findViewById(R.id.fontValue)
        opacitySeek = findViewById(R.id.opacitySeek)
        opacityValue = findViewById(R.id.opacityValue)
        heightSeek = findViewById(R.id.heightSeek)
        heightValue = findViewById(R.id.heightValue)
        countdownSwitch = findViewById(R.id.countdownSwitch)

        scriptEdit.setText(prefs.script)
        updateCharCount()
        scriptEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = updateCharCount()
        })

        findViewById<TextView>(R.id.btnClear).setOnClickListener {
            if (scriptEdit.text.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setMessage("清空全部台词？")
                .setPositiveButton("清空") { _, _ -> scriptEdit.setText("") }
                .setNegativeButton("取消", null)
                .show()
        }

        bindSeek(speedSeek, speedValue, { "$it 档" }) { prefs.speed = it }
        bindSeek(fontSeek, fontValue, { "${it}sp" }) { prefs.fontSp = it }
        bindSeek(opacitySeek, opacityValue, { "$it%" }) { prefs.opacity = it }
        bindSeek(heightSeek, heightValue, { "$it%" }) { prefs.heightPct = it }
        countdownSwitch.setOnCheckedChangeListener { _, checked -> prefs.countdown = checked }

        findViewById<Button>(R.id.btnStart).setOnClickListener { startPrompter() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
            toast("提词板已关闭")
        }
    }

    override fun onResume() {
        super.onResume()
        loadSettings()
        if (pendingStart && Settings.canDrawOverlays(this)) {
            pendingStart = false
            launchOverlay()
        }
    }

    override fun onPause() {
        super.onPause()
        prefs.script = scriptEdit.text.toString()
    }

    /** 悬浮窗里调过的速度、字号、高度，回到这里时同步显示 */
    private fun loadSettings() {
        speedSeek.progress = prefs.speed
        fontSeek.progress = prefs.fontSp
        opacitySeek.progress = prefs.opacity
        heightSeek.progress = prefs.heightPct
        countdownSwitch.isChecked = prefs.countdown
        // 进度没变化时不会触发回调，这里直接刷新数字
        speedValue.text = "${prefs.speed} 档"
        fontValue.text = "${prefs.fontSp}sp"
        opacityValue.text = "${prefs.opacity}%"
        heightValue.text = "${prefs.heightPct}%"
    }

    private fun bindSeek(seek: SeekBar, label: TextView, format: (Int) -> String, save: (Int) -> Unit) {
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                label.text = format(progress)
                if (fromUser) {
                    save(progress)
                    refreshOverlay()
                }
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
    }

    /** 提词板开着的话，实时应用新的外观设置 */
    private fun refreshOverlay() {
        if (!OverlayService.isRunning) return
        startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_REFRESH))
    }

    private fun updateCharCount() {
        val n = scriptEdit.text.count { !it.isWhitespace() }
        charCount.text = "$n 字"
    }

    private fun startPrompter() {
        val text = scriptEdit.text.toString()
        if (text.isBlank()) {
            toast("请先输入台词")
            return
        }
        prefs.script = text

        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this)
                .setTitle("需要开启悬浮窗权限")
                .setMessage(
                    "提词板要显示在相机等其他 App 上方，需要开启“显示在其他应用的上层”（部分手机叫“悬浮窗”）权限。\n\n" +
                        "在接下来的页面里找到「提词器」并打开开关，然后返回这里即可。"
                )
                .setPositiveButton("去开启") { _, _ ->
                    pendingStart = true
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    runCatching { startActivity(intent) }.onFailure {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        launchOverlay()
    }

    private fun launchOverlay() {
        // Android 13+ 首次询问一次通知权限（用于常驻通知里的“关闭”按钮，不给也能用）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !prefs.askedNotification &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.askedNotification = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
            return
        }
        startForegroundService(
            Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_SHOW)
        )
        toast("提词板已开启，打开相机即可开始")
        moveTaskToBack(true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFICATION) launchOverlay()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    @Suppress("DEPRECATION")
    private fun setupEdgeToEdge() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        // 给状态栏、导航栏、键盘留出空间
        val root = findViewById<View>(R.id.root)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                v.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
            }
            insets
        }
    }
}
