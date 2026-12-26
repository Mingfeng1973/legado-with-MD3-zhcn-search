package io.legado.app.feature.reader.core.scroll

/**
 * 全文搜索结果落点修正：命中落在屏幕下三分之一时，将正文向下滚动一小段，
 * 把命中移到上三分之一附近，避免被底部搜索菜单挡住；切换结果时命中在视口上方
 * （同一页内已经滚动过）也要拉回可见区域。
 */
internal object ReaderSearchRevealPolicy {
    private const val LOWER_THIRD = 2f / 3f
    private const val TARGET_FRACTION = 1f / 3f

    /**
     * @return 需要设置的新 scrollOffset；命中已在可见安全区内时返回 null。
     */
    fun scrollOffsetToReveal(
        hitCenterY: Float,
        contentTopY: Float,
        contentBottomY: Float,
        currentScrollOffset: Float,
        minScrollOffset: Float,
    ): Float? {
        val contentHeight = contentBottomY - contentTopY
        if (contentHeight <= 0f) return null
        val lowerBoundary = contentTopY + contentHeight * LOWER_THIRD
        if (hitCenterY in contentTopY..lowerBoundary) return null

        val targetY = contentTopY + contentHeight * TARGET_FRACTION
        return (currentScrollOffset - (hitCenterY - targetY))
            .coerceIn(minScrollOffset, 0f)
    }
}
