package io.legado.app.feature.reader.core.scroll

/**
 * 章末/章首阻力的共享无界面规则。
 *
 * 旧 Compose 正文内核和后续原生正文内核必须使用同一组参数和判定，避免迁移过程中
 * 阻力手感、换章阈值或回弹时长发生漂移。
 */
internal object ReaderChapterBoundaryPolicy {
    const val RESISTANCE = 0.18f
    const val SWITCH_DP = 120f
    const val MAX_PULL_DP = 36f
    const val RETURN_MILLIS = 160
    const val SNAP_MILLIS = 220

    fun visualOverscrollPx(rawDragPx: Float, density: Float): Float {
        if (rawDragPx <= 0f) return 0f
        return minOf(rawDragPx * RESISTANCE, MAX_PULL_DP * density)
    }

    fun shouldSwitchOnRelease(rawDragPx: Float, density: Float): Boolean =
        rawDragPx >= SWITCH_DP * density

    fun rawDragPxForOverscroll(overscrollPx: Float): Float =
        (overscrollPx / RESISTANCE).coerceAtLeast(0f)
}
