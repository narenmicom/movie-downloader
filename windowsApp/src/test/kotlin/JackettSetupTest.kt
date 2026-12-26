package house.movies

import kotlin.test.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class JackettSetupTest {
    private fun MockWebServer.dashboard(configured: String) {
        enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "Dashboard")
                .setHeader("Set-Cookie", "Jackett=local-session; Path=/; HttpOnly")
        )
        enqueue(MockResponse().setBody("""{"api_key":"fixture-key"}"""))
        enqueue(MockResponse().setBody(configured))
    }

    @Test
    fun addsMissingIndexerWithDashboardDefaultsAndChecksCapabilities() {
        MockWebServer().use { mock ->
            mock.dashboard("""[{"id":"other"}]""")
            val defaults = """[{"id":"filterSamples","value":true}]"""
            mock.enqueue(MockResponse().setBody(defaults))
            mock.enqueue(MockResponse().setResponseCode(204))
            mock.enqueue(
                MockResponse()
                    .setBody("""<caps><searching><search available="yes"/></searching></caps>""")
            )
            val key = configureJackett(mock.port)
            assertEquals(JackettStatus.READY, Jackett(key, mock.port).check())
            assertEquals("/UI/Login?cookiesChecked=1", mock.takeRequest().path)
            for (path in
                listOf("server/config", "indexers?configured=true", "indexers/tamilmv/config")) {
                val get = mock.takeRequest()
                assertEquals("/api/v2.0/$path", get.path)
                assertEquals("GET", get.method)
                assertEquals("Jackett=local-session", get.getHeader("Cookie"))
            }
            val posted = mock.takeRequest()
            assertEquals("POST", posted.method)
            assertEquals("/api/v2.0/indexers/tamilmv/config", posted.path)
            assertEquals(defaults, posted.body.readUtf8())
            val caps = mock.takeRequest()
            assertNull(caps.getHeader("Cookie"))
            assertEquals("fixture-key", caps.requestUrl!!.queryParameter("apikey"))
            assertEquals("caps", caps.requestUrl!!.queryParameter("t"))
        }
    }

    @Test
    fun existingIndexerIsPreservedAndInvalidKeysAreDetectedInXml() {
        MockWebServer().use { mock ->
            mock.dashboard("""[{"id":"tamilmv"}]""")
            mock.enqueue(
                MockResponse().setBody("""<error code="100" description="Invalid API Key"/>""")
            )
            val key = configureJackett(mock.port)
            assertEquals(JackettStatus.KEY, Jackett(key, mock.port).check())
            assertEquals(4, mock.requestCount)
            repeat(4) { assertEquals("GET", mock.takeRequest().method) }
        }
    }

    @Test
    fun protectedDashboardAndFailedSetupDoNotReturnAKey() {
        MockWebServer().use { mock ->
            mock.enqueue(MockResponse().setBody("<html>Sign in</html>"))
            assertEquals(401, assertFailsWith<Status> { configureJackett(mock.port) }.status)
            assertEquals(1, mock.requestCount)
            mock.dashboard("[]")
            mock.enqueue(MockResponse().setBody("[]"))
            mock.enqueue(MockResponse().setResponseCode(503))
            assertEquals(503, assertFailsWith<Status> { configureJackett(mock.port) }.status)
        }
    }
}
