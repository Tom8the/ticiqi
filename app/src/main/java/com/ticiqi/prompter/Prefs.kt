package com.ticiqi.prompter

import android.content.Context

/** 所有设置都存在这里，主界面和悬浮窗共用。 */
class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("prompter_settings", Context.MODE_PRIVATE)

    var script: String
        get() = sp.getString(KEY_SCRIPT, null) ?: DEFAULT_SCRIPT
        set(value) = sp.edit().putString(KEY_SCRIPT, value).apply()

    /** 速度档位 1..20 */
    var speed: Int
        get() = sp.getInt(KEY_SPEED, 4).coerceIn(SPEED_MIN, SPEED_MAX)
        set(value) = sp.edit().putInt(KEY_SPEED, value).apply()

    /** 字号（sp） */
    var fontSp: Int
        get() = sp.getInt(KEY_FONT, 30).coerceIn(FONT_MIN, FONT_MAX)
        set(value) = sp.edit().putInt(KEY_FONT, value).apply()

    /** 背景不透明度 0..100 */
    var opacity: Int
        get() = sp.getInt(KEY_OPACITY, 55).coerceIn(0, 100)
        set(value) = sp.edit().putInt(KEY_OPACITY, value).apply()

    /** 悬浮窗高度占屏幕高度的百分比 */
    var heightPct: Int
        get() = sp.getInt(KEY_HEIGHT, 50).coerceIn(HEIGHT_MIN, HEIGHT_MAX)
        set(value) = sp.edit().putInt(KEY_HEIGHT, value).apply()

    var countdown: Boolean
        get() = sp.getBoolean(KEY_COUNTDOWN, true)
        set(value) = sp.edit().putBoolean(KEY_COUNTDOWN, value).apply()

    var askedNotification: Boolean
        get() = sp.getBoolean(KEY_ASKED_NOTIF, false)
        set(value) = sp.edit().putBoolean(KEY_ASKED_NOTIF, value).apply()

    companion object {
        const val SPEED_MIN = 1
        const val SPEED_MAX = 20
        const val FONT_MIN = 16
        const val FONT_MAX = 72
        const val HEIGHT_MIN = 20
        const val HEIGHT_MAX = 80

        /** 每档速度对应的滚动速度（dp/秒） */
        const val DP_PER_SECOND_PER_LEVEL = 5f

        private const val KEY_SCRIPT = "script"
        private const val KEY_SPEED = "speed"
        private const val KEY_FONT = "font_sp"
        private const val KEY_OPACITY = "opacity"
        private const val KEY_HEIGHT = "height_pct"
        private const val KEY_COUNTDOWN = "countdown"
        private const val KEY_ASKED_NOTIF = "asked_notification"

        val DEFAULT_SCRIPT = """
            大家好，欢迎来到今天的视频。

            这是一段示例台词。把你的口播稿粘贴到这里，点下方的「开始提词」，台词就会悬浮在屏幕上方。

            然后打开相机，屏幕下方照常点拍摄、暂停，完全不受影响。

            点提词板上的「开始」，或者直接点一下文字，台词就会匀速向上滚动；再点一下就暂停。

            用「慢」「快」调整速度，用「字−」「字+」调整字号，手指上下拖动文字可以手动回找。

            祝拍摄顺利！
        """.trimIndent()
    }
}
