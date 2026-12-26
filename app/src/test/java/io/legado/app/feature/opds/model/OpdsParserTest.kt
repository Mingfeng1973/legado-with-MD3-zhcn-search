package io.legado.app.feature.opds.model

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class OpdsParserTest {

    @Test
    fun `cbeta glyph tags do not break search feed parsing`() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val xml = """
            <?xml version='1.0' encoding='UTF-8' ?>
            <feed xmlns="https://www.w3.org/2005/Atom">
                <title>CBETA ePub OPDS Catalog</title>
                <link rel='search' type='application/atom+xml'
                    href='https://www.cbeta.org/opds/search.php?searchTerm={searchTerms}'/>
                <entry>
                    <title>般若波羅蜜多心經<g ref=#CB00215/>註解</title>
                    <id>https://cbdata.dila.edu.tw/stable/download/epub/T/T1714.epub</id>
                    <author><name>【明 宗泐．如<g ref=#CB00215/>同註】</name></author>
                    <link rel='http://opds-spec.org/acquisition'
                        href='https://cbdata.dila.edu.tw/stable/download/epub/T/T1714.epub'
                        type='application/epub+zip'/>
                    <link rel='http://opds-spec.org/image/thumbnail'
                        href='https://www.cbeta.org/opds/covers_thmb.png' type='image/png'/>
                </entry>
            </feed>
        """.trimIndent()

        val feed = OpdsParser.parse(xml, "https://www.cbeta.org/opds/search.php?searchTerm=心經")

        assertEquals("CBETA ePub OPDS Catalog", feed.title)
        assertEquals(
            "https://www.cbeta.org/opds/search.php?searchTerm={searchTerms}",
            feed.searchTemplate,
        )
        val entry = feed.entries.single()
        assertFalse(entry.isDirectory)
        assertEquals("般若波羅蜜多心經註解", entry.title)
        assertEquals("【明 宗泐．如同註】", entry.author)
        assertEquals(
            "https://cbdata.dila.edu.tw/stable/download/epub/T/T1714.epub",
            entry.href,
        )
        assertEquals(
            "https://www.cbeta.org/opds/covers_thmb.png",
            entry.thumbnailUrl,
        )
    }
}
