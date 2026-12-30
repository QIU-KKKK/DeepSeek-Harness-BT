package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HealthProbePolicy
import com.qiukkkk.btsearch.data.BitsearchJsonParser
import com.qiukkkk.btsearch.data.SolidTorrentsParser
import com.qiukkkk.btsearch.data.TorrentsCsvParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class Phase100ProbeTest {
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
