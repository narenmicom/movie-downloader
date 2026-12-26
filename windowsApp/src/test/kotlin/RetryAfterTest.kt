package house.movies

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.test.*
import okhttp3.*
import okhttp3.mockwebserver.*

class RetryAfterTest {
    @Test
    fun waitsForTheServerDeadlineWithoutReplayingPosts() {
        MockWebServer().use { server ->
            var time = 1800000000000L
            val client = OkHttpClient.Builder().addInterceptor(RetryAfter { time }).build()
            fun request(path: String) =
                Request.Builder().url(server.url(path)).post(FormBody.Builder().build()).build()
            val date =
                Instant.ofEpochMilli(time + 10000)
                    .atZone(ZoneOffset.UTC)
                    .format(DateTimeFormatter.RFC_1123_DATE_TIME)
            for ((code, header) in listOf(503 to date, 429 to "10")) {
                val count = server.requestCount
                server.enqueue(
                    MockResponse().setResponseCode(code).setHeader("Retry-After", header)
                )
                val failure = assertFailsWith<Status> { client.read(request("/search?q=first")) }
                assertEquals(time + 10000, failure.retryAt)
                time += 9999
                assertEquals(
                    code,
                    assertFailsWith<Status> { client.read(request("/search?q=next")) }.status,
                )
                assertEquals(count + 1, server.requestCount)
                server.enqueue(MockResponse().setBody("ready"))
                assertEquals("ready", client.read(request("/other")))
                time++
                server.enqueue(MockResponse().setBody("ready"))
                assertEquals("ready", client.read(request("/search")))
            }
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "invalid"))
            assertEquals(0L, assertFailsWith<Status> { client.read(request("/search")) }.retryAt)
        }
    }
}
