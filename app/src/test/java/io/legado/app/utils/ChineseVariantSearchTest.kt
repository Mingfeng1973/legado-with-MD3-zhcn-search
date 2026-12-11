package io.legado.app.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 简繁通搜匹配函数的可复现验证，覆盖书架过滤与数据库搜索两条路径共用的逻辑。 */
class ChineseVariantSearchTest {

    @Test
    fun `simplified key resolves to simplified form`() {
        assertEquals("红楼梦", ChineseUtils.simplifiedSearchKey("紅樓夢"))
        assertEquals("红楼梦", ChineseUtils.simplifiedSearchKey("红楼梦"))
        assertEquals("笔趣阁", ChineseUtils.simplifiedSearchKey("筆趣閣"))
    }

    @Test
    fun `pure ascii key needs no conversion`() {
        assertNull(ChineseUtils.simplifiedSearchKey("gutenberg"))
        assertNull(ChineseUtils.simplifiedSearchKey("120"))
    }

    @Test
    fun `simplified key matches traditional text`() {
        val key = "红楼梦"
        val simplified = ChineseUtils.simplifiedSearchKey(key)
        assertTrue(ChineseUtils.containsChineseVariant("紅樓夢", key, simplified))
        assertTrue(ChineseUtils.containsChineseVariant("曹雪芹-紅樓夢", key, simplified))
    }

    @Test
    fun `traditional key matches simplified text`() {
        val key = "紅樓夢"
        val simplified = ChineseUtils.simplifiedSearchKey(key)
        assertTrue(ChineseUtils.containsChineseVariant("红楼梦", key, simplified))
    }

    @Test
    fun `partial chinese key still matches`() {
        val key = "楼"
        val simplified = ChineseUtils.simplifiedSearchKey(key)
        assertTrue(ChineseUtils.containsChineseVariant("紅樓夢", key, simplified))
    }

    @Test
    fun `case insensitive ascii still works`() {
        assertTrue(ChineseUtils.containsChineseVariant("Project Gutenberg", "gutenberg", null))
        assertFalse(ChineseUtils.containsChineseVariant("Project Gutenberg", "missing", null))
    }
}
