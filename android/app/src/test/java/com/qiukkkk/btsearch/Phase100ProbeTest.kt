package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HealthProbePolicy
import org.junit.Assert.assertThrows
import org.junit.Test

class Phase100ProbeTest {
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
