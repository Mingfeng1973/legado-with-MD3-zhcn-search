package io.legado.app.feature.reader.core.model

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import io.legado.app.help.config.AppConfigStore
import splitties.init.appCtx

/**
 * 测试版滑动惯性参数：初速度倍率、最低初速度、最高初速度。
 * PDF 连续画布与电子书滚动共用。面板修改后立即生效并在重启后保留；
 * 确认手感后应把这些值固定为代码默认值并移除调试浮窗。
 */
object FlingTuning {
    private const val PREFS = "fling_tuning"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_GAIN = "gain"
    private const val KEY_MIN = "min_speed"
    private const val KEY_MAX = "max_speed"
    private const val KEY_DECAY = "decay_mode"
    private const val KEY_FRICTION = "friction"
    private const val KEY_THRESHOLD = "threshold"
    private const val KEY_VERSION = "version"
    private const val CURRENT_VERSION = 2

    const val MIN_GAIN = 0.4f
    const val MAX_GAIN = 3.0f
    const val MIN_FLOOR = 0f
    const val MAX_FLOOR = 3000f
    const val MIN_CEIL = 2000f
    const val MAX_CEIL = 20000f
    // 默认对齐 v11 手感：原始初速度（倍率 1.0、最低速度 0、最高速度取滑杆上限）+ 系统 spline。
    // 仅当用户在测试面板里主动调过才覆盖；旧版本保存的 1.8× / 1100 默认值做一次性迁移。
    const val DEFAULT_GAIN = 1.0f
    const val DEFAULT_MIN_SPEED = 0f
    const val DEFAULT_MAX_SPEED = MAX_CEIL
    const val MIN_FRICTION = 0.3f
    const val MAX_FRICTION = 3.0f
    const val MIN_THRESHOLD = 0.5f
    const val MAX_THRESHOLD = 20f
    const val DECAY_SPLINE = 0
    const val DECAY_EXPONENTIAL = 1
    const val DEFAULT_DECAY = DECAY_SPLINE
    const val DEFAULT_FRICTION = 0.82f
    const val DEFAULT_THRESHOLD = 1f
    /** 测试期显示阅读页悬浮调参按钮；确认参数后应设回 false 并移除面板。 */
    const val TEST_PANEL_ENABLED = true

    private fun prefs(): SharedPreferences? = runCatching {
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }.getOrNull()

    // Values are snapshot state so the test panel's edits invalidate the reader's
    // composition immediately: the decay spec is remembered from these reads, and a plain
    // object field would keep the old spec until some unrelated recomposition (previously
    // a restart). Loading happens once, lazily, from SharedPreferences.
    private class TuningValues(prefs: SharedPreferences?) {
        init {
            // v86 及之前把 1.8× / 1100 当成默认值落过盘；升级后若仍是旧默认，清掉改用 v11 默认值，
            // 用户主动调过的其他数值保持不动。
            val store = prefs
            if (store != null && store.getInt(KEY_VERSION, 1) < CURRENT_VERSION) {
                val editor = store.edit()
                if (store.contains(KEY_GAIN) && store.getFloat(KEY_GAIN, 0f) == 1.8f) {
                    editor.remove(KEY_GAIN)
                }
                if (store.contains(KEY_MIN) && store.getFloat(KEY_MIN, 0f) == 1100f) {
                    editor.remove(KEY_MIN)
                }
                if (store.contains(KEY_MAX) && store.getFloat(KEY_MAX, 0f) == 12000f) {
                    editor.remove(KEY_MAX)
                }
                editor.putInt(KEY_VERSION, CURRENT_VERSION).apply()
            }
        }

        val enabled = mutableStateOf(prefs?.getBoolean(KEY_ENABLED, false) ?: false)
        val gain = mutableFloatStateOf(
            (prefs?.getFloat(KEY_GAIN, DEFAULT_GAIN) ?: DEFAULT_GAIN)
                .coerceIn(MIN_GAIN, MAX_GAIN),
        )
        val minSpeed = mutableFloatStateOf(
            (prefs?.getFloat(KEY_MIN, DEFAULT_MIN_SPEED) ?: DEFAULT_MIN_SPEED)
                .coerceIn(MIN_FLOOR, MAX_FLOOR),
        )
        val maxSpeed = mutableFloatStateOf(
            (prefs?.getFloat(KEY_MAX, DEFAULT_MAX_SPEED) ?: DEFAULT_MAX_SPEED)
                .coerceIn(MIN_CEIL, MAX_CEIL),
        )
        val decayMode = mutableIntStateOf(
            (prefs?.getInt(KEY_DECAY, DEFAULT_DECAY) ?: DEFAULT_DECAY)
                .coerceIn(DECAY_SPLINE, DECAY_EXPONENTIAL),
        )
        val friction = mutableFloatStateOf(
            (prefs?.getFloat(KEY_FRICTION, DEFAULT_FRICTION) ?: DEFAULT_FRICTION)
                .coerceIn(MIN_FRICTION, MAX_FRICTION),
        )
        val threshold = mutableFloatStateOf(
            (prefs?.getFloat(KEY_THRESHOLD, DEFAULT_THRESHOLD) ?: DEFAULT_THRESHOLD)
                .coerceIn(MIN_THRESHOLD, MAX_THRESHOLD),
        )
    }

    private val values by lazy { TuningValues(prefs()) }

    /** 电子书是否套用下面这套滑动参数；默认关闭，关闭时电子书使用 v11 的原始速度 + 系统衰减。 */
    var enabled: Boolean
        get() = values.enabled.value
        set(value) {
            values.enabled.value = value
            prefs()?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
        }

    var gain: Float
        get() = values.gain.floatValue
        set(value) {
            val next = value.coerceIn(MIN_GAIN, MAX_GAIN)
            values.gain.floatValue = next
            prefs()?.edit()?.putFloat(KEY_GAIN, next)?.apply()
        }

    var minSpeed: Float
        get() = values.minSpeed.floatValue
        set(value) {
            val next = value.coerceIn(MIN_FLOOR, MAX_FLOOR)
            values.minSpeed.floatValue = next
            prefs()?.edit()?.putFloat(KEY_MIN, next)?.apply()
        }

    var maxSpeed: Float
        get() = values.maxSpeed.floatValue
        set(value) {
            val next = value.coerceIn(MIN_CEIL, MAX_CEIL)
            values.maxSpeed.floatValue = next
            prefs()?.edit()?.putFloat(KEY_MAX, next)?.apply()
        }

    var decayMode: Int
        get() = values.decayMode.intValue
        set(value) {
            val next = value.coerceIn(DECAY_SPLINE, DECAY_EXPONENTIAL)
            values.decayMode.intValue = next
            prefs()?.edit()?.putInt(KEY_DECAY, next)?.apply()
        }

    var frictionMultiplier: Float
        get() = values.friction.floatValue
        set(value) {
            val next = value.coerceIn(MIN_FRICTION, MAX_FRICTION)
            values.friction.floatValue = next
            prefs()?.edit()?.putFloat(KEY_FRICTION, next)?.apply()
        }

    var absVelocityThreshold: Float
        get() = values.threshold.floatValue
        set(value) {
            val next = value.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD)
            values.threshold.floatValue = next
            prefs()?.edit()?.putFloat(KEY_THRESHOLD, next)?.apply()
        }

    fun tunedSpeed(rawSpeed: Float): Float = calculate(
        rawSpeed = rawSpeed,
        gain = gain,
        minSpeed = minSpeed,
        maxSpeed = maxSpeed,
    )

    /** Pure calculation (also usable by JVM tests without Android context). */
    fun calculate(rawSpeed: Float, gain: Float, minSpeed: Float, maxSpeed: Float): Float {
        if (!rawSpeed.isFinite() || rawSpeed <= 1f) return 0f
        val safeMax = maxSpeed.coerceAtLeast(minSpeed)
        return (rawSpeed * gain).coerceIn(minSpeed, safeMax)
    }

    /** User setting: show the floating tuning panel in the reader (reads DataStore). */
    var panelVisible: Boolean
        get() = runCatching { AppConfigStore.getBoolean(PANEL_KEY) ?: false }.getOrDefault(false)
        set(value) {
            runCatching { AppConfigStore.putBoolean(PANEL_KEY, value) }
        }

    private const val PANEL_KEY = io.legado.app.constant.PreferKey.showFlingTuningPanel

    fun resetDefaults() {
        values.gain.floatValue = DEFAULT_GAIN
        values.minSpeed.floatValue = DEFAULT_MIN_SPEED
        values.maxSpeed.floatValue = DEFAULT_MAX_SPEED
        values.decayMode.intValue = DEFAULT_DECAY
        values.friction.floatValue = DEFAULT_FRICTION
        values.threshold.floatValue = DEFAULT_THRESHOLD
        prefs()?.edit()
            ?.putFloat(KEY_GAIN, DEFAULT_GAIN)
            ?.putFloat(KEY_MIN, DEFAULT_MIN_SPEED)
            ?.putFloat(KEY_MAX, DEFAULT_MAX_SPEED)
            ?.putInt(KEY_DECAY, DEFAULT_DECAY)
            ?.putFloat(KEY_FRICTION, DEFAULT_FRICTION)
            ?.putFloat(KEY_THRESHOLD, DEFAULT_THRESHOLD)
            ?.putInt(KEY_VERSION, CURRENT_VERSION)
            ?.apply()
    }
}
