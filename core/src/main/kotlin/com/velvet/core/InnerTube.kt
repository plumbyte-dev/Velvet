package com.velvet.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.net.URLDecoder
import java.security.MessageDigest

/** Raw HTTP layer. Throws on transport/HTTP errors; callers map to UI errors (never crash silently). */
class InnerTube(
    private val http: HttpClient = HttpClient(OkHttp) {
        install(ContentNegotiation) { /* we parse JsonObject manually; keeps unknown fields */ }
    },
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    companion object {
        const val API_URL = "https://music.youtube.com/youtubei/v1/"
        const val ORIGIN = "https://music.youtube.com"
        const val VISITOR_DATA_URL = "https://music.youtube.com/sw.js_data"

        /** SAPISID value from a Cookie header string (SAPISID preferred, __Secure-3PAPISID fallback). */
        fun sapisidValue(cookie: String?): String? {
            if (cookie.isNullOrBlank()) return null
            val entries = cookie.split(';').mapNotNull { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) null else trimmed.substring(0, eq).trim() to trimmed.substring(eq + 1).trim()
            }.toMap()
            return entries["SAPISID"]?.takeIf { it.isNotBlank() }
                ?: entries["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }
        }

        /**
         * `Authorization: SAPISIDHASH <ts>_<sha1("<ts> <SAPISID> <origin>")>` for [cookie],
         * or null when the cookie carries no SAPISID (guest requests send no auth headers).
         */
        fun sapisidHash(
            cookie: String?,
            nowSeconds: Long = System.currentTimeMillis() / 1000,
        ): String? {
            val sapisid = sapisidValue(cookie) ?: return null
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("$nowSeconds $sapisid $ORIGIN".toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "SAPISIDHASH ${nowSeconds}_$hex"
        }
    }

    /**
     * POST [endpoint] as [client] persona. [body] must already contain `context`.
     * When [cookie] is present (signed in) it is sent as the Cookie header plus the
     * SAPISIDHASH Authorization header; guests (null cookie) send neither, unchanged.
     * Returns parsed JSON, or an `{"error":...}` object as-is so callers can surface status/reason.
     */
    suspend fun post(
        client: YouTubeClient,
        endpoint: String,
        body: JsonObject,
        cookie: String? = null,
    ): JsonObject {
        val text = http.post("$API_URL$endpoint?key=${client.apiKey}&prettyPrint=false") {
            contentType(ContentType.Application.Json)
            header("X-YouTube-Client-Name", client.clientId)
            header("X-YouTube-Client-Version", client.clientVersion)
            header("X-Goog-Api-Format-Version", "1")
            header("x-origin", ORIGIN)
            header("User-Agent", client.userAgent)
            if (!cookie.isNullOrBlank()) {
                header("Cookie", cookie)
                sapisidHash(cookie)?.let { hash ->
                    header("Authorization", hash)
                    header("X-Goog-AuthUser", "0")
                }
            }
            setBody(body.toString())
        }.bodyAsText()
        return json.parseToJsonElement(text) as? JsonObject ?: JsonObject(emptyMap())
    }

    /**
     * Fetch a fresh visitorData token from sw.js_data. Accepts any token starting with "Cg"
     * (not only "Cgt…"). Returns null if none found (requests then go without it).
     */
    suspend fun fetchVisitorData(): String? {
        val text = runCatching { http.get(VISITOR_DATA_URL).bodyAsText() }.getOrNull() ?: return null
        val raw = Regex(""""(Cg[^"]+)"""").find(text)?.groupValues?.get(1) ?: return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
    }

    /** Build the standard Innertube context.client object for [client]. */
    fun context(
        client: YouTubeClient,
        visitorData: String?,
        hl: String = "en",
        gl: String = "US",
    ): JsonObject = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", JsonPrimitive(client.clientName))
            put("clientVersion", JsonPrimitive(client.clientVersion))
            client.osName?.let { put("osName", JsonPrimitive(it)) }
            client.osVersion?.let { put("osVersion", JsonPrimitive(it)) }
            client.platform?.let { put("platform", JsonPrimitive(it)) }
            client.deviceMake?.let { put("deviceMake", JsonPrimitive(it)) }
            client.deviceModel?.let { put("deviceModel", JsonPrimitive(it)) }
            client.androidSdkVersion?.let { put("androidSdkVersion", JsonPrimitive(it)) }
            put("gl", JsonPrimitive(gl))
            put("hl", JsonPrimitive(hl))
            visitorData?.let { put("visitorData", JsonPrimitive(it)) }
        })
    }
}
