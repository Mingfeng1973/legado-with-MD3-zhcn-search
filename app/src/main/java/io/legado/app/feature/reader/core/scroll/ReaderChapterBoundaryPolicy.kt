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
    /** 章首向下拖时保留原来的纵向拉伸上限。 */
    const val RUBBER_BAND_MAX_STRETCH = 0.08f
    /** 章末向上拖时额外放大拉伸，避免章末回弹几乎看不出来。 */
    const val CHAPTER_END_RUBBER_BAND_MAX_STRETCH = 0.20f
    const val CHAPTER_END_RUBBER_BAND_GAIN = 3f

    fun visualOverscrollPx(rawDragPx: Float, density: Float): Float {
        if (rawDragPx <= 0f) return 0f
        return minOf(rawDragPx * RESISTANCE, MAX_PULL_DP * density)
    }

    fun shouldSwitchOnRelease(rawDragPx: Float, density: Float): Boolean =
        rawDragPx >= SWITCH_DP * density

    fun rawDragPxForOverscroll(overscrollPx: Float): Float =
        (overscrollPx / RESISTANCE).coerceAtLeast(0f)

    /**
     * 把越界的视觉偏移转成正文纵向拉伸系数。
     *
     * 章末被拉住时，正文越是被往外拉，行距/行高越像橡皮筋一样被拉开；松手后
     * `scrollOffset` 回弹到边界，这里也会自然回到 1。
     */
    fun rubberBandScale(
        overscrollPx: Float,
        viewportExtentPx: Float,
        atChapterEnd: Boolean = false,
    ): Float {
        if (overscrollPx <= 0f || viewportExtentPx <= 0f) return 1f
        val ratio = overscrollPx / viewportExtentPx
        return if (atChapterEnd) {
            1f + (ratio * CHAPTER_END_RUBBER_BAND_GAIN)
                .coerceAtMost(CHAPTER_END_RUBBER_BAND_MAX_STRETCH)
        } else {
            1f + ratio.coerceAtMost(RUBBER_BAND_MAX_STRETCH)
        }
    }
}
