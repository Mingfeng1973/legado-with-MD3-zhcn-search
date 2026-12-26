package io.legado.app.model.localBook

import org.junit.Assert.assertEquals
import org.junit.Test

class EpubTitleResolverTest {

    @Test
    fun `metadata title wins over filename`() {
        assertEquals(
            "印光法师文钞全集",
            resolveEpubBookTitle(listOf("印光法师文钞全集"), "印光法师文钞.epub"),
        )
    }

    @Test
    fun `uuid metadata title falls back to filename`() {
        assertEquals(
            "印光法师嘉言录",
            resolveEpubBookTitle(
                listOf("82be50a6-b05f-478d-9157-996040d52deb"),
                "印光法师嘉言录.epub",
            ),
        )
    }

    @Test
    fun `blank and null metadata titles fall back to filename`() {
        assertEquals(
            "My Book",
            resolveEpubBookTitle(listOf(null, " ", "\t"), "My Book.EPUB"),
        )
    }

    @Test
    fun `html entities in metadata title are decoded`() {
        assertEquals(
            "Tom & Jerry",
            resolveEpubBookTitle(listOf("Tom &amp; Jerry"), "tom.epub"),
        )
    }
}
