package house.movies

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

// Drop query parameters so paging or polling the same endpoint respects its cooldown.
class RetryAfter(private val now: () -> Long = System::currentTimeMillis) : Interceptor {
    private val deadlines = mutableMapOf<HttpUrl, Status>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val endpoint = request.url.newBuilder().query(null).fragment(null).build()
        synchronized(deadlines) {
            val time = now()
            deadlines.entries.removeAll { it.value.retryAt <= time }
            deadlines[endpoint]?.let { throw it }
        }
        val response = chain.proceed(request)
        if (response.code != 429 && response.code != 503) return response
        val header = response.header("Retry-After")?.trim() ?: return response
        val time = now()
        val deadline =
            if (header.isNotEmpty() && header.all { it in '0'..'9' }) {
                val seconds = header.toLongOrNull() ?: Long.MAX_VALUE
                time + seconds.coerceAtMost((Long.MAX_VALUE - time) / 1000) * 1000
            } else {
                try {
                    ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant()
                        .toEpochMilli()
                } catch (_: DateTimeParseException) {
                    return response
                }
            }
        if (deadline <= time) return response
        response.close()
        synchronized(deadlines) {
            val latest = maxOf(deadline, deadlines[endpoint]?.retryAt ?: 0)
            val status = Status(response.code, latest)
            deadlines[endpoint] = status
            throw status
        }
    }
}
