package xyz.vember31.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant

class ApiException(
    val status: Int,
    val code: String?,
    override val message: String,
) : Exception(message)

@Serializable
private data class ApiErrorEnvelope(val error: ApiErrorDto? = null)

@Serializable
private data class ApiErrorDto(val code: String = "", val message: String = "")

class ApiClient(
    private val session: SessionManager,
    private val settings: SettingsRepository,
    private val json: Json,
    private val http: OkHttpClient,
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun instantString(ms: Long): String = Instant.ofEpochMilli(ms).toString()

    private suspend fun request(
        sub: String?,
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: String? = null,
        authenticated: Boolean = true,
        allowRetry: Boolean = true,
    ): String = withContext(Dispatchers.IO) {
        val base = settings.settings.value.serverUrl.trimEnd('/')
        val urlBuilder = (base + path).toHttpUrl().newBuilder()
        query.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val url = urlBuilder.build()

        var token: String? = null
        if (authenticated) {
            token = try {
                session.accessToken(sub ?: throw UnauthorizedException())
            } catch (e: IOException) {
                throw ApiException(0, "network_error", "Could not reach the server: ${e.message ?: "network error"}")
            } catch (e: OidcException) {
                throw ApiException(0, "auth_unavailable", e.message ?: "Sign-in service unavailable")
            }
            if (token.isNullOrBlank()) throw UnauthorizedException()
        }

        var attempt = 0
        while (true) {
            val builder = Request.Builder().url(url).header("Accept", "application/json")
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (method != "GET") {
                val requestBody = (body ?: "").toRequestBody(jsonMedia)
                when (method) {
                    "POST" -> builder.post(requestBody)
                    "PUT" -> builder.put(requestBody)
                    "PATCH" -> builder.patch(requestBody)
                    "DELETE" -> builder.delete(if (body != null) requestBody else null)
                    else -> builder.method(method, requestBody)
                }
            } else {
                builder.get()
            }
            val resp = try {
                http.newCall(builder.build()).execute()
            } catch (e: IOException) {
                throw ApiException(0, "network_error", "Could not reach the server: ${e.message ?: "network error"}")
            }
            resp.use {
                val text = it.body?.string().orEmpty()
                if (it.isSuccessful) return@withContext text
                if (it.code == 401 && authenticated && sub != null && allowRetry && attempt == 0) {
                    attempt++
                    val newToken = try {
                        session.forceRefresh(sub)
                    } catch (e: IOException) {
                        throw ApiException(0, "network_error", "Could not refresh sign-in: ${e.message ?: "network error"}")
                    } catch (e: OidcException) {
                        throw ApiException(0, "auth_unavailable", e.message ?: "Sign-in service unavailable")
                    }
                    if (newToken.isNullOrBlank()) throw UnauthorizedException()
                    token = newToken
                    continue
                }
                if (it.code == 401) throw UnauthorizedException()
                throw parseError(it.code, text)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        ""
    }

    private fun parseError(status: Int, body: String): ApiException {
        return try {
            val env = json.decodeFromString(ApiErrorEnvelope.serializer(), body)
            val err = env.error
            if (err != null) ApiException(status, err.code, err.message.ifBlank { "Request failed ($status)" })
            else ApiException(status, null, body.take(200).ifBlank { "Request failed ($status)" })
        } catch (_: Exception) {
            ApiException(status, null, body.take(200).ifBlank { "Request failed ($status)" })
        }
    }

    private inline fun <reified T> decode(text: String): T = json.decodeFromString(kotlinx.serialization.serializer<T>(), text)

    private inline fun <reified T> encode(value: T): String = json.encodeToString(kotlinx.serialization.serializer<T>(), value)

    private inline fun <reified T> encodeNullable(value: T?): String? = value?.let { encode(it) }

    suspend fun me(sub: String): ProfileDto = decode(request(sub, "GET", "/api/v1/me"))

    suspend fun config(sub: String): ConfigDto = decode(request(sub, "GET", "/api/v1/config"))

    suspend fun home(sub: String): HomeResponse = decode(request(sub, "GET", "/api/v1/home"))

    suspend fun channels(sub: String, includeHidden: Boolean = false): ChannelsResponse =
        decode(request(sub, "GET", "/api/v1/channels", query = if (includeHidden) mapOf("include_hidden" to "true") else emptyMap()))

    suspend fun setChannelPref(sub: String, channelId: Int, favorite: Boolean? = null, hidden: Boolean? = null) {
        request(sub, "PUT", "/api/v1/channels/$channelId/preference", body = encode(ChannelPrefRequest(favorite, hidden)))
    }

    suspend fun guide(sub: String, startMs: Long, endMs: Long, includeHidden: Boolean = false): GuideResponse =
        decode(
            request(
                sub, "GET", "/api/v1/guide",
                query = buildMap {
                    put("start", instantString(startMs))
                    put("end", instantString(endMs))
                    if (includeHidden) put("include_hidden", "true")
                },
            ),
        )

    suspend fun search(sub: String, q: String): SearchResponse =
        decode(request(sub, "GET", "/api/v1/search", query = mapOf("q" to q)))

    suspend fun playChannel(
        sub: String,
        channelId: Int,
        format: String,
        outputProfileId: Int?,
        deviceId: String,
    ): PlayResponse = decode(
        request(
            sub, "POST", "/api/v1/channels/$channelId/play",
            body = encode(LivePlayRequest(format = format, outputProfileId = outputProfileId, deviceId = deviceId)),
        ),
    )

    suspend fun stopStream(sub: String, sessionId: String) {
        if (sessionId.isBlank()) return
        runCatching { request(sub, "POST", "/api/v1/streams/$sessionId/stop", body = "{}") }
    }

    suspend fun recordings(sub: String): RecordingsResponse = decode(request(sub, "GET", "/api/v1/recordings"))

    suspend fun recording(sub: String, id: Int): RecordingDto = decode(request(sub, "GET", "/api/v1/recordings/$id"))

    suspend fun createRecording(sub: String, req: CreateRecordingRequest): RecordingDto =
        decode(request(sub, "POST", "/api/v1/recordings", body = encode(req)))

    suspend fun deleteRecording(sub: String, id: Int) {
        request(sub, "DELETE", "/api/v1/recordings/$id")
    }

    suspend fun stopRecording(sub: String, id: Int) {
        request(sub, "POST", "/api/v1/recordings/$id/stop", body = "{}")
    }

    suspend fun extendRecording(sub: String, id: Int, extraMinutes: Int) {
        request(sub, "POST", "/api/v1/recordings/$id/extend", body = encode(ExtendRecordingRequest(extraMinutes)))
    }

    suspend fun runComskip(sub: String, id: Int) {
        request(sub, "POST", "/api/v1/recordings/$id/comskip", body = "{}")
    }

    suspend fun playRecording(sub: String, id: Int): PlayResponse =
        decode(request(sub, "POST", "/api/v1/recordings/$id/play", body = "{}"))

    suspend fun setProgress(sub: String, id: Int, positionMs: Long, durationMs: Long, completed: Boolean? = null): WatchProgressDto =
        decode(
            request(
                sub, "PUT", "/api/v1/recordings/$id/progress",
                body = encode(SetProgressRequest(positionMs, durationMs, completed)),
            ),
        )

    suspend fun seriesRules(sub: String): SeriesRulesResponse = decode(request(sub, "GET", "/api/v1/series-rules"))

    suspend fun createSeriesRule(sub: String, req: SeriesRuleRequest): CreateSeriesRuleResponse =
        decode(request(sub, "POST", "/api/v1/series-rules", body = encode(req)))

    suspend fun deleteSeriesRule(sub: String, key: String) {
        request(sub, "DELETE", "/api/v1/series-rules/$key")
    }

    suspend fun previewSeriesRule(sub: String, req: SeriesRuleRequest): PreviewResponse =
        decode(request(sub, "POST", "/api/v1/series-rules/preview", body = encode(req)))
}

@Suppress("unused")
private fun JsonElement?.unused() = Unit
