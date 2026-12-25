package io.legado.app.feature.reader.core.scroll

/** 连续滚动停稳后的宿主提交时延；新原生正文内核沿用同一规则。 */
internal object ReaderScrollSettlePolicy {
    const val LEGACY_STABLE_MILLIS = 32L
    const val LONG_WINDOW_STABLE_MILLIS = 150L

    fun idleDelayMillis(longWindow: Boolean): Long =
        if (longWindow) LONG_WINDOW_STABLE_MILLIS else LEGACY_STABLE_MILLIS
}
