package io.legado.app.feature.reader.core.scroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.feature.reader.core.model.ReaderPage
import io.legado.app.feature.reader.core.model.ReaderPageId
import io.legado.app.feature.reader.core.model.ReaderPageWindow
import io.legado.app.feature.reader.core.transition.ReaderTurnDirection

/**
 * 独立连续滚动内核的长页面窗口。
 *
 * 与原来的逐页 peek 不同，这里一次从页表取一段原始页面（可跨相邻章），
 * 并只在中段用尽时才整体换窗。
 * 页面不在这里做页眉页脚装饰：滚动帧只渲染正文字形/图片，固定页码层仍由宿主当前页提供，
 * 从而把“每翻一页构造窗口 + 装饰”从滚动热路径里移走。
 *
 * 真正的内容/窗口切换由控制器在 [loadWindow] 里完成；本类只负责：
 *  - 维护一个长窗口并在临近边缘时重新居中；
 *  - 从窗口里切出滚动策略需要的四页视图；
 *  - 让渲染层直接使用整个长窗口，而不是每几页重建一个装饰窗口。
 */
internal class LongScrollPageWindow(
    private val loadWindow: (ReaderPageId, Int, Int) -> List<ReaderPage>,
    private val beforePages: Int = 32,
    private val afterPages: Int = 32,
) {
    var pages by mutableStateOf<List<ReaderPage>>(emptyList())
        private set
    /** 每次重新居中取切片时递增，供渲染层只在窗口内容变化时重新预热。 */
    var revision by mutableLongStateOf(0L)
        private set

    /** 当前本地跨页仍在本章内时，五页视图由长窗口直接切片得到。 */
    fun windowAt(pageId: ReaderPageId): ReaderPageWindow? {
        val index = pages.indexOfFirst { it.id == pageId }
        if (index < 0) return null
        return ReaderPageWindow(
            previous = pages.getOrNull(index - 1),
            current = pages[index],
            next = pages.getOrNull(index + 1),
            nextPlus = pages.getOrNull(index + 2),
        )
    }

    /**
     * 用宿主当前页重新建立长窗口。只在窗口不包含当前页时调用。
     * 返回是否真正包含当前页；章边界/排版占位由调用方回退宿主流程。
     */
    fun prepare(pageId: ReaderPageId): Boolean {
        if (pages.any { it.id == pageId }) return true
        return reload(pageId)
    }

    /** 分页/排版版本变化后必须丢掉旧页面对象，重新围绕当前页取切片。 */
    fun recenter(pageId: ReaderPageId): Boolean = reload(pageId)

    /**
     * 取跨入下一/上一页后的四页视图。若目标已经超出长窗口，先围绕当前页重新居中一次；
     * 仍取不到（当前章的末尾/开头）就返回 null，交给原有宿主换章路径。
     */
    fun peek(pageId: ReaderPageId, direction: ReaderTurnDirection): ReaderPageWindow? {
        if (pages.none { it.id == pageId } && !reload(pageId)) return null
        var currentIndex = pages.indexOfFirst { it.id == pageId }
        if (currentIndex < 0) return null
        val delta = if (direction == ReaderTurnDirection.NEXT) 1 else -1
        val targetIndex = currentIndex + delta
        if (targetIndex !in pages.indices || isNearWindowEdge(currentIndex, delta)) {
            if (reload(pageId)) {
                currentIndex = pages.indexOfFirst { it.id == pageId }
            }
        }
        if (currentIndex < 0) return null
        val target = pages.getOrNull(currentIndex + delta) ?: return null
        return windowAt(target.id)
    }

    /** 为渲染层保留长窗口；换章/外部跳转时由 [reset] 清空。 */
    fun reset() {
        pages = emptyList()
    }

    private fun isNearWindowEdge(index: Int, delta: Int): Boolean {
        // 向阅读方向留出约一块（8 页）余量就提前居中，避免快滑/惯性到边界才同步重建。
        return if (delta > 0) index >= pages.size - 8 else index <= 7
    }

    private fun reload(pageId: ReaderPageId): Boolean {
        val loaded = loadWindow(pageId, beforePages, afterPages)
        pages = loaded
        revision++
        return loaded.any { it.id == pageId }
    }
}
