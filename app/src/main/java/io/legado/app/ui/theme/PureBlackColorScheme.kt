package io.legado.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

/**
 * 纯黑深色模式的统一着色规则。
 *
 * 内置色板、深度个性化自定义色板和局部主题覆盖都必须走同一套 AMOLED
 * surface 规则；否则设置页的纯黑开关会写了偏好却看不到效果。
 */
internal fun ColorScheme.applyPureBlackIfNeeded(
    darkTheme: Boolean,
    isPureBlack: Boolean,
): ColorScheme {
    if (!darkTheme || !isPureBlack) return this
    return copy(
        surface = Color.Black,
        background = Color.Black,
        surfaceContainerLow = Color(0xFF0A0A0A),
        surfaceContainer = Color(0xFF121212),
    )
}
