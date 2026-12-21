package com.velvet.core.lyrics

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.net.URLEncoder

/**
 * Shared plumbing for the lyric providers: one short-deadline HTTP client and
 * a URL builder.
 *
 * The deadline is deliberately far shorter than the stream client's: a lyric
 * that arrives after the second chorus is of no use, and the next provider is
 * the better answer. Every failure is a null - the repository treats a miss
 * and a timeout identically and moves on.
 */
internal object LyricsHttp {

    private const val AGENT = "Velvet/0.3 (Android; lyrics)"

    private val client: HttpClient by lazy {
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 8_000
                connectTimeoutMillis = 4_000
            }
        }
    }

    suspend fun get(url: String, accept: String = "application/json"): String? = runCatching {
        val response = client.get(url) {
            header("User-Agent", AGENT)
            header("Accept", accept)
        }
        if (response.status.isSuccess()) response.bodyAsText() else null
    }.getOrNull()
}

/** [base] with query [params] appended; null values are left out. */
internal fun lyricsUrl(base: String, vararg params: Pair<String, String?>): String {
    val query = params.mapNotNull { (name, value) ->
        value?.takeIf { it.isNotBlank() }
            ?.let { "$name=${URLEncoder.encode(it, "UTF-8")}" }
    }
    return if (query.isEmpty()) base else "$base?${query.joinToString("&")}"
}
