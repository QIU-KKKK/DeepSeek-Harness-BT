package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HealthProbePolicy
import com.qiukkkk.btsearch.data.LimeParser
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.BitsearchJsonParser
import com.qiukkkk.btsearch.data.SolidTorrentsParser
import com.qiukkkk.btsearch.data.TorrentsCsvParser
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class Phase100ProbeTest {
    private fun feedItem(name: String, hex: Char): String =
        """<item><title>$name</title><enclosure url="https://example.invalid/${hex.toString().repeat(40)}.torrent"/><info_hash>${hex.toString().repeat(40)}</info_hash></item>"""

    private val realRss = """<rss version="2.0"><channel>${feedItem("Real", 'a')}</channel></rss>"""
    private val fakeTail = """<script type="text/javascript">"${feedItem("Tail", 'b')}"</script>"""

    @Test fun limeParserDoesNotReadItemMarkupFromInlineScriptAfterRss() {
        assertEquals(listOf("Real"), LimeParser.parse(realRss + fakeTail).map { it.title })
    }

    @Test fun limeParserRejectsMoreThanOneRootOrChannel() {
        for (xml in listOf(realRss + realRss, "<rss><channel></channel><channel></channel></rss>")) {
            assertThrows(IllegalStateException::class.java) { LimeParser.parse(xml) }
        }
    }

    private fun checkBothSources(body: String, expected: List<String>) {
        for (source in listOf("limetorrents", "torrentdownloads")) {
            HealthProbePolicy.validateRss(source, body)
        }
        assertEquals(expected, LimeParser.parse(body).map { it.title })
        assertEquals(expected, BtRepository().parseTorrentDownloads(body).map { it.title })
    }

    private fun rejectBothSources(body: String) {
        for (source in listOf("limetorrents", "torrentdownloads")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateRss(source, body) }
        }
        assertThrows(IllegalStateException::class.java) { LimeParser.parse(body) }
        assertThrows(IllegalStateException::class.java) { BtRepository().parseTorrentDownloads(body) }
    }

    @Test fun onlyTwoNamedSourcesAcceptOneClosedInlineScriptAndOnlyReadRealItems() {
        for (tail in listOf(
            "<script></script>", fakeTail, " \t<SCRIPT TYPE = 'text/javascript' >\n0\n</SCRIPT>\n",
            "<script>\"</rss>\"</script>",
        )) {
            checkBothSources("\uFEFF<?xml version=\"1.0\"?>\n$realRss\n$tail", listOf("Real"))
            checkBothSources("<rss><channel/></rss>$tail", emptyList())
            for (other in listOf("nyaa", "dmhy", "mikan", "other")) {
                assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateRss(other, realRss + tail) }
            }
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateRss(realRss + tail) }
        }
        checkBothSources(realRss, listOf("Real"))
        checkBothSources("<rss><channel></channel></rss>", emptyList())
    }

    @Test fun tailLimitUsesTrimmedUtf16LengthIncludingBothScriptTags() {
        val script = "<script>" + "🎬".repeat(4087) + "0</script>"
        assertEquals(8192, script.length)
        checkBothSources("$realRss   $script   ", listOf("Real"))
        rejectBothSources(realRss + script.replace("0</script>", "00</script>"))
        val spaced = "<script>" + "x".repeat(8174) + "</script >"
        assertEquals(8192, spaced.length)
        checkBothSources(realRss + spaced, listOf("Real"))
        rejectBothSources(realRss + spaced.replace("</script >", "</script  >"))
    }

    @Test fun structuralRssNamesAreCaseSensitiveAndHaveNoNamespace() {
        for (tag in listOf("rss", "channel", "item")) {
            val upper = realRss.replace("<$tag", "<" + tag.uppercase()).replace("</$tag>", "</" + tag.uppercase() + ">")
            val namespaced = realRss.replace("<$tag", "<$tag xmlns=\"urn:unexpected\"")
            rejectBothSources(upper + fakeTail)
            rejectBothSources(namespaced + fakeTail)
        }
        val prefixed = realRss.replace("<rss ", """<rss xmlns:atom="http://www.w3.org/2005/Atom" """)
            .replace("<item>", """<atom:link href="https://example.invalid/"/><item>""")
        checkBothSources(prefixed + "<script>ignored</script \t>", listOf("Real"))
        checkBothSources(realRss.replace("<rss ", "<rss xmlns=\"\" "), listOf("Real"))
    }

    @Test fun declarationsInsideCdataAndCommentsAreTextButRealDtdIsRejected() {
        val decl = """<?xml version="1.0" encoding="UTF-8"?>"""
        val doc = realRss.replace("<item>", "<description><![CDATA[<!DOCTYPE html>]]></description><item>")
        checkBothSources("$decl<!-- <!DOCTYPE html> -->\n$doc$fakeTail", listOf("Real"))
        rejectBothSources("$decl<!-- ok --> <!DOCTYPE rss>$realRss")
        rejectBothSources("""<!DOCTYPE rss SYSTEM "urn:invalid">$realRss""")
        rejectBothSources("""<!DOCTYPE rss [<!ENTITY fake "example">]>$realRss""")
        rejectBothSources(realRss.replace("<channel>", "<channel><!DOCTYPE html>"))
    }

    @Test fun searchAndProbeBodyLimitCountsBytesEvenAfterACompleteRoot() {
        val limit = 4 * 1024 * 1024
        val read = BtRepository::class.java.getDeclaredMethod("readSourceRss", Response::class.java)
            .apply { isAccessible = true }
        val repo = BtRepository()
        fun readBody(size: Int): String {
            val bytes = ByteArray(size) { 32 }
            realRss.replace("Real", "资源").toByteArray().copyInto(bytes)
            val response = Response.Builder().request(Request.Builder().url("https://example.invalid/").build())
                .code(200).message("OK").protocol(Protocol.HTTP_1_1).body(bytes.toResponseBody()).build()
            return response.use { read.invoke(repo, it) as String }
        }
        assertTrue(readBody(limit).trimEnd().contains("资源"))
        val error = assertThrows(InvocationTargetException::class.java) { readBody(limit + 1) }
        assertTrue(error.cause is IllegalStateException)
    }

    @Test fun partialDocumentsPortalsExtraRootsAndNonstandardScriptsStayInvalid() {
        for (prefix in listOf(
            "", "<html>Verify access</html>", "Rate limited", "<html>$realRss</html>",
            "<rss></rss>", "<rss><channel>", "<rss><channel><item></channel></rss>",
            "<rss><channel>Access denied</channel></rss>", "<rss><channel>Verify your browser</channel></rss>",
            "<rss><channel><html>Denied</html></channel></rss>", "<rss><channel><error>Denied</error></channel></rss>",
            "<rss><channel><script>0</script></channel></rss>", "$realRss<other/>",
            realRss + realRss, "<rss><channel/><channel/></rss>", "<rss><channel><channel/></channel></rss>",
            "<rss><channel><rss><channel/></rss></channel></rss>", "<rss><channel/>trailing garbage</rss>",
            "<!DOCTYPE rss>$realRss", "<rss><channel><item><item/></item></channel></rss>",
        )) {
            rejectBothSources(prefix)
            rejectBothSources(prefix + fakeTail)
        }
        for (tail in listOf(
            "$fakeTail$fakeTail", "<script><script>0</script></script>", "<script>0</script>suffix",
            "<script src='x'></script>", "<script type='text/javascript' async></script>",
            "<script type='text/javascript' src='x'></script>", "<script type='module'></script>",
            "<script>0", "<script/>", "garbage$fakeTail", "<html>$fakeTail</html>",
        )) rejectBothSources(realRss + tail)
    }

    @Test fun markupInCommentsAndCdataCannotCreateExtraItems() {
        val decoy = feedItem("Decoy", 'd')
        val body = """<rss><channel><description><![CDATA[$decoy]]></description><!--$decoy-->${feedItem("Real", 'a')}</channel></rss>"""
        checkBothSources(body, listOf("Real"))
        checkBothSources(body + fakeTail, listOf("Real"))
        val fields = feedItem("Real", 'a').removePrefix("<item>")
        val withFakeFields = """<rss><channel><item><description><![CDATA[$decoy]]></description><!--$decoy-->$fields</channel></rss>"""
        checkBothSources(withFakeFields + fakeTail, listOf("Real"))
        assertEquals("a".repeat(40), LimeParser.parse(withFakeFields).single().infoHash)
        assertEquals("a".repeat(40), BtRepository().parseTorrentDownloads(withFakeFields).single().infoHash)
    }

    @Test fun realFieldsSurviveEntitiesCdataAndDuplicateHashes() {
        val item = feedItem("A &amp; B", 'a').replace(
            "</item>",
            """<description><![CDATA[Seeds: 12 , Leechers 3]]></description>
               <seeders>12</seeders><leechers>3</leechers><link>https://example.invalid/?a=1&amp;b=2</link>
               <pubDate>12 May 2026</pubDate></item>""",
        )
        val xml = "<rss><channel>$item$item</channel></rss>$fakeTail"
        checkBothSources(xml, listOf("A & B"))
        for (row in listOf(LimeParser.parse(xml).single(), BtRepository().parseTorrentDownloads(xml).single())) {
            assertEquals("https://example.invalid/?a=1&b=2", row.href)
            assertEquals("12 May 2026", row.createdAt)
            assertEquals(12, row.seeders)
            assertEquals(3, row.leechers)
        }
    }

    @Test fun jsonSourcesRejectBusinessErrorsAndInvalidSuccessFlags() {
        fun checkAll(body: String) {
            HealthProbePolicy.validateJson("torrents_csv", body)
            assertTrue(TorrentsCsvParser.parse(body).isEmpty())
            assertTrue(SolidTorrentsParser.parse(body).isEmpty())
            assertTrue(BitsearchJsonParser.parse(body).isEmpty())
        }
        for (error in listOf("null", "false", "\"\"")) {
            checkAll("""{"success":true,"error":$error,"results":[],"torrents":[]}""")
        }
        for (flag in listOf("\"success\":false", "\"success\":null", "\"success\":\"true\"",
            "\"success\":1", "\"success\":true,\"error\":\"denied\"", "\"success\":true,\"error\":true")) {
            val body = """{$flag,"results":[],"torrents":[]}"""
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateJson("torrents_csv", body) }
            assertThrows(IllegalStateException::class.java) { TorrentsCsvParser.parse(body) }
            assertThrows(IllegalStateException::class.java) { SolidTorrentsParser.parse(body) }
            assertThrows(IllegalStateException::class.java) { BitsearchJsonParser.parse(body) }
        }
    }

    @Test fun nonEmptyJsonArraysRequireAtLeastOneUsableRow() {
        val broken = """null,{},{"title":false,"name":42},{"title":" ","name":" "}"""
        val bad = """{"success":true,"results":[$broken],"torrents":[$broken]}"""
        assertThrows(IllegalStateException::class.java) { SolidTorrentsParser.parse(bad) }
        assertThrows(IllegalStateException::class.java) { BitsearchJsonParser.parse(bad) }
        for (csv in listOf(bad, "[$broken]")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateJson("torrents_csv", csv) }
            assertThrows(IllegalStateException::class.java) { TorrentsCsvParser.parse(csv) }
        }
        val valid = """{"title":"Good","name":"Good","infohash":"${"a".repeat(40)}"}"""
        val mixed = """{"success":true,"results":[$broken,$valid]}"""
        assertEquals("Good", SolidTorrentsParser.parse(mixed).single().title)
        assertEquals("Good", BitsearchJsonParser.parse(mixed).single().title)
        val csv = "[$broken,$valid]"
        HealthProbePolicy.validateJson("torrents_csv", csv)
        assertEquals("Good", TorrentsCsvParser.parse(csv).single().title)
    }

    @Test fun csvSearchAndProbeAgreeOnEmptyListsAndBrokenResponses() {
        for (body in listOf("[]", """{"torrents":[]}""")) {
            HealthProbePolicy.validateJson("torrents_csv", body)
            assertTrue(TorrentsCsvParser.parse(body).isEmpty())
        }
        for (body in listOf("{}", "null", "<html>login</html>", """{"torrents":{}}""",
            """{"success":false,"torrents":[]}""", """{"torrents":[""")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateJson("torrents_csv", body) }
            assertThrows(IllegalStateException::class.java) { TorrentsCsvParser.parse(body) }
        }
    }

    @Test fun solidAndBitSearchRejectBusinessFailureEvenWithEmptyResults() {
        for (body in listOf("""{"success":false,"results":[]}""", "{}", """{"results":null}""")) {
            assertThrows(IllegalStateException::class.java) { SolidTorrentsParser.parse(body) }
            assertThrows(IllegalStateException::class.java) { BitsearchJsonParser.parse(body) }
        }
        val empty = """{"success":true,"results":[]}"""
        assertTrue(SolidTorrentsParser.parse(empty).isEmpty())
        assertTrue(BitsearchJsonParser.parse(empty).isEmpty())
        for (body in listOf("""{"results":[]}""", """{"success":"true","results":[]}""")) {
            assertThrows(IllegalStateException::class.java) { BitsearchJsonParser.parse(body) }
        }
    }

    @Test fun animeToshoRequiresEntriesOrExplicitEmptyMessage() {
        for (html in listOf("", "<title>AnimeTosho</title>", "<style>.home_list_entry {}</style>", "<div class='home_list'></div>")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.animeListing(html) }
        }
        for (hidden in listOf("<script>No results</script>", "<!--No results-->", "<div title='No results'></div>")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.animeListing("<title>AnimeTosho</title>$hidden") }
        }
        assertTrue(HealthProbePolicy.animeListing("<html><title>AnimeTosho</title>No results</html>").second.isEmpty())
        val html = """<div class="home_list_entry alt"></div><div class='home_list_entry'></div>"""
        assertEquals(listOf(0, html.lastIndexOf("<div")), HealthProbePolicy.animeListing(html).second)
    }

    @Test fun animeToshoSpacedBrandAcceptsBodyMessageButNotEchoedQuery() {
        val empty = """<html><head><title>Search Results: frieren | Anime Tosho</title></head><body><h2 id="title">Search Results: frieren</h2><p>No results found.</p></body></html>"""
        assertTrue(HealthProbePolicy.animeListing(empty).second.isEmpty())
        assertTrue(HealthProbePolicy.animeListing("<div class='home_list'>No results</div>").second.isEmpty())
        for (html in listOf(
            "<title>Search Results: No results | Anime Tosho</title><body>Maintenance</body>",
            "<title>AnimeTosho</title><body><h2 id='title'>Search Results: No results</h2>Maintenance</body>",
        )) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.animeListing(html) }
        }
    }

    @Test fun limeUsesOnePathSegmentInsteadOfFormEncoding() {
        assertEquals("https://www.limetorrents.lol/searchrss/A%20B%2BC%2FD%23%3F/",
            HealthProbePolicy.limeSearchUrl("A B+C/D#?"))
    }

    @Test fun firstValidMirrorIgnoresPortalAndTruncatedChannel() {
        val valid = "<rss><channel/></rss>"
        val mirrors = listOf("<html><item>portal</item></html>", "<rss><channel>", valid)
        org.junit.Assert.assertEquals(valid, mirrors.firstOrNull(HealthProbePolicy::isValidRss))
    }

    @Test fun rejectsBrokenRss() {
        for (body in listOf("<html><rss><channel/></rss></html>", "<rss><channel>", "<rss></rss>", "<rss><channel></rss>")) {
            assertThrows(IllegalStateException::class.java) { HealthProbePolicy.validateRss(body) }
        }
    }
    @Test fun acceptsEmptyAndCompleteRss() {
        HealthProbePolicy.validateRss("""<?xml version="1.0"?><rss version="2.0"><channel/></rss>""")
        HealthProbePolicy.validateRss("<rss><channel><item/></channel></rss>")
    }
}
