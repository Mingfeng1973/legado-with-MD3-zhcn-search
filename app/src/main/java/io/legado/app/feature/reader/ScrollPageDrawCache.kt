package io.legado.app.feature.reader

import android.graphics.Paint
import androidx.compose.runtime.mutableIntStateOf
import io.legado.app.feature.reader.core.model.ReaderElement
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderTextStyle
import io.legado.app.feature.reader.core.model.textBackgroundRuns
import io.legado.app.feature.reader.core.style.ReaderBackgroundBand
import io.legado.app.feature.reader.core.style.mergeBackgroundBounds
import io.legado.app.feature.reader.platform.ReaderAndroidPaintFactory
import io.legado.app.feature.reader.platform.ReaderPageDecorationDrawCache

/**
 * 滚动模式单画布的每页绘制数据（对照 shutiao 的 page.textLayoutCache）。
 *
 * 普通类、组合外构建：窗口发布后由 effect 期预热，draw 期直读；位图类字段用
 * snapshot state 承载，加载完成只触发重绘不重组。
 */
internal class ScrollPageDrawData(
    val page: ReaderPage,
    buildTextRuns: Boolean = true,
) {
    val textElements: List<ReaderElement.Text> = page.elements.filterIsInstance<ReaderElement.Text>()
    val paints: Map<ReaderTextStyle, Paint> =
        textElements.map { it.style }.distinct().associateWith(ReaderAndroidPaintFactory::create)
    val textBackgrounds = page.textBackgroundRuns()
    val textBackgroundBands: List<ReaderBackgroundBand> = textElements.mergeBackgroundBounds()
    // 背景图不许开抗锯齿：九宫格相邻两格各画一条半覆盖的边会合成出一条透底的切割线。
    val textBackgroundPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    val decorationDrawCache = ReaderPageDecorationDrawCache.create(page)

    /**
     * 通过真实字体 advance 校验的合并正文；命中、朗读状态变化时复用。
     *
     * 构建它要逐 run 调 [Paint.getTextRunAdvances]，是整份绘制数据里最贵的一步。
     * scroll Canvas 的 draw 期不能做这一步：新窗口的下一页进入时，draw 会先于
     * 预热 effect 执行，主线程同步量字距会直接掉一帧。draw 缺数据时先装入
     * `buildTextRuns = false` 的轻量壳（文字仍可逐字绘制），由后台预热替换成完整数据
     * 后再重绘；因此 `textDrawRunsReady` 同时是“可以跳过后续预热”的标记。
     */
    val textDrawRuns: Map<ReaderElement.Text, ReaderTextDrawRun> =
        if (buildTextRuns) buildMergedTextRuns(page.elements, paints) else emptyMap()
    val textDrawRunsReady: Boolean = buildTextRuns

    /** 整段绘制时临时承载字距的画笔，避免改动 [paints] 里共用的画笔。 */
    val mergedRunPaint = Paint()

    /** Text-background bitmaps are owned by ReaderTextBackgroundLoader's byte-bounded LRU. */
    val textBackgroundRevision = mutableIntStateOf(0)
}

/**
 * 页 → 绘制数据缓存。key 取 elements 的**引用身份**：跨页换窗、分钟级页眉时间刷新
 * 都会生成新页实例但复用同一 elements 列表，缓存持续命中；只有真重排（新列表）才
 * 重建。超容量按 LRU 淘汰。
 */
internal class ScrollPageDrawCache(capacity: Int = 16) {
    private val entries = object : LinkedHashMap<ReaderPageElementsKey, ScrollPageDrawData>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ReaderPageElementsKey, ScrollPageDrawData>): Boolean =
            size > capacity
    }

    /**
     * Bumped whenever a page's draw data is added or upgraded from the lightweight draw-time
     * shell to full data. The scroll Canvas reads it inside its draw lambda (which otherwise
     * only reads the graphicsLayer translation), so upgraded text runs repaint without
     * recomposing the page stack.
     */
    val revision = mutableIntStateOf(0)

    fun put(page: ReaderPage, data: ScrollPageDrawData) {
        synchronized(this) {
            entries[ReaderPageElementsKey(page.elements)] = data
            revision.intValue += 1
        }
    }

    /** Commit a whole prewarmed window with a single invalidation instead of one per page. */
    fun putAll(items: List<Pair<ReaderPage, ScrollPageDrawData>>) {
        if (items.isEmpty()) return
        synchronized(this) {
            items.forEach { (page, data) ->
                entries[ReaderPageElementsKey(page.elements)] = data
            }
            revision.intValue += 1
        }
    }

    fun peek(page: ReaderPage): ScrollPageDrawData? = synchronized(this) {
        entries[ReaderPageElementsKey(page.elements)]
    }

    /**
     * Full-data accessor. The selection magnifier still uses this from composition/draw;
     * the scroll stack must use [ensureForDraw] instead so text-run measurement never
     * happens on the UI thread. Entries replaced with a full build are valid for both.
     */
    fun ensure(page: ReaderPage): ScrollPageDrawData =
        peek(page)?.takeIf { it.textDrawRunsReady }
            ?: ScrollPageDrawData(page).also { put(page, it) }

    /**
     * 滚动 Canvas 的 draw 期入口。
     *
     * 缓存 miss 时只装入不含合并正文测量的轻量壳，绝不在主线程逐 run 调
     * `getTextRunAdvances`。预热 effect 会把壳替换成完整数据并触发重绘；在这之前
     * 文字以逐字方式绘制，内容仍然正确，只是单帧绘制成本略高。
     */
    fun ensureForDraw(page: ReaderPage): ScrollPageDrawData = synchronized(this) {
        val key = ReaderPageElementsKey(page.elements)
        entries[key] ?: ScrollPageDrawData(page, buildTextRuns = false).also { entries[key] = it }
    }
}

/** 按不可变排版元素列表的引用区分页内容，无须逐字计算缓存键。 */
internal class ReaderPageElementsKey(private val elements: List<ReaderElement>) {
    override fun equals(other: Any?): Boolean =
        other is ReaderPageElementsKey && elements === other.elements

    override fun hashCode(): Int = System.identityHashCode(elements)
}
