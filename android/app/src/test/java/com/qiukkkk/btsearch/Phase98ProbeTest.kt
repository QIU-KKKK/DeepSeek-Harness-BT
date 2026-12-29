package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HealthProbePolicy
import org.junit.Assert.assertThrows
import org.junit.Test

class Phase98ProbeTest {
    @Test fun rejectsBrokenResponses() {
        for (source in listOf("animes", "tpb")) {
            for (body in listOf("<html>private</html>", "[", """{"resources":{}}""")) {
                assertThrows(IllegalStateException::class.java) {
                    HealthProbePolicy.validateJson(source, body)
                }
            }
        }
    }

    @Test fun acceptsEmptyResults() {
        HealthProbePolicy.validateJson("animes", """{"resources":[]}""")
        HealthProbePolicy.validateJson("tpb", "[]")
    }
}
