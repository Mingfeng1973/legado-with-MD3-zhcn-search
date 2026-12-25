package io.legado.app.ui.book.read

import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.model.ReadBook
import io.legado.app.model.localBook.LocalBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 注释对照抽屉的样式偏好与任意章节正文读取。
 *
 * 无自持 UI 状态：颜色/字号/字重都直接从 [ReadSettingsRepository] 当前快照读取，
 * 写回经仓库持久化；读取章节正文经 [BookRepository]，不直连 DAO。
 */
class ReadAnnotationDelegate(
    private val scope: CoroutineScope,
    private val readSettingsRepository: ReadSettingsRepository,
    private val bookRepository: BookRepository,
) {

    /** 注释面板读色：优先持久化色，未设置回退菜单色。 */
    fun annotationColor(fab: Boolean): Int {
        val night = ReadStyleResolver.isNightTheme()
        val cur = readSettingsRepository.currentSettings
        val saved = if (fab) {
            if (night) cur.annotationFabColorNight else cur.annotationFabColor
        } else {
            if (night) cur.annotationPanelColorNight else cur.annotationPanelColor
        }
        return saved.takeIf { it != 0 }
            ?: if (fab) {
                // 默认按钮半透明（0xBF≈75%），用户自定义色不受此限
                (ReadBookConfig.durConfig.menuAccentColor(isNight = night) and 0x00FFFFFF) or
                    0xBF000000.toInt()
            } else {
                // 默认面板近不透明（0xF5≈96%）
                (ReadBookConfig.durConfig.menuBgColor(isNight = night) and 0x00FFFFFF) or
                    0xF5000000.toInt()
            }
    }

    /** 注释窗字号（sp），默认 18。 */
    fun annotationFontSize(): Int =
        readSettingsRepository.currentSettings.annotationFontSize.takeIf { it in 16..30 } ?: 18

    /** 注释窗字重：0 跟随主窗 1 正常 2 粗 3 细。 */
    fun annotationFontWeight(): Int =
        readSettingsRepository.currentSettings.annotationFontWeight.coerceIn(0, 3)

    fun saveAnnotationFontSize(size: Int) {
        scope.launch { readSettingsRepository.setAnnotationFontSize(size.coerceIn(16, 30)) }
    }

    fun saveAnnotationFontWeight(weight: Int) {
        scope.launch { readSettingsRepository.setAnnotationFontWeight(weight) }
    }

    /** 注释文字颜色：0 表示自动按面板深浅取黑/白。 */
    fun annotationTextColor(): Int {
        val night = ReadStyleResolver.isNightTheme()
        val cur = readSettingsRepository.currentSettings
        return if (night) cur.annotationTextColorNight else cur.annotationTextColor
    }

    fun saveAnnotationTextColor(color: Int) {
        val night = ReadStyleResolver.isNightTheme()
        scope.launch {
            if (night) readSettingsRepository.setAnnotationTextColorNight(color)
            else readSettingsRepository.setAnnotationTextColor(color)
        }
    }

    fun saveAnnotationColor(fab: Boolean, color: Int) {
        val night = ReadStyleResolver.isNightTheme()
        scope.launch {
            if (fab) {
                if (night) readSettingsRepository.setAnnotationFabColorNight(color)
                else readSettingsRepository.setAnnotationFabColor(color)
            } else {
                if (night) readSettingsRepository.setAnnotationPanelColorNight(color)
                else readSettingsRepository.setAnnotationPanelColor(color)
            }
        }
    }

    /**
     * 注释对照抽屉读取任意章节的标题与正文（UI 不直连 DAO）。
     * 本地书按需解析任意章节，不依赖正文是否已缓存。
     */
    suspend fun loadAnnotationChapter(index: Int): Pair<String, String> {
        val book = ReadBook.book ?: return "" to ""
        val chapter = bookRepository.getChapter(book.bookUrl, index) ?: return "" to ""
        val content = withContext(Dispatchers.IO) {
            if (book.isLocal) {
                LocalBook.getContent(book, chapter)
                    ?: BookHelp.getContent(book, chapter)
            } else {
                BookHelp.getContent(book, chapter)
            }.orEmpty()
        }
        return chapter.title to content
    }
}
