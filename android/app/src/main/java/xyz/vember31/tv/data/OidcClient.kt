package xyz.vember31.tv.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class OidcDiscovery(
    val issuer: String = "",
    @SerialName("device_authorization_endpoint") val deviceAuthorizationEndpoint: String = "",
    @SerialName("token_endpoint") val tokenEndpoint: String = "",
    @SerialName("userinfo_endpoint") val userinfoEndpoint: String = "",
    @SerialName("end_session_endpoint") val endSessionEndpoint: String = "",
)

@Serializable
data class DeviceAuthorizationResponse(
    @SerialName("device_code") val deviceCode: String = "",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_uri") val verificationUri: String = "",
    @SerialName("verification_uri_complete") val verificationUriComplete: String = "",
    @SerialName("expires_in") val expiresIn: Int = 900,
    val interval: Int = 5,
)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("token_type") val tokenType: String = "Bearer",
    @SerialName("expires_in") val expiresIn: Long = 3600,
    @SerialName("id_token") val idToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
)

@Serializable
data class UserInfo(
    val sub: String = "",
    val name: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("preferred_username") val preferredUsername: String = "",
    val email: String = "",
    val groups: List<String> = emptyList(),
    val role: JsonElement? = null,
) {
    fun isAdmin(): Boolean {
        val adminGroups = setOf("administrators", "admins", "admin")
        if (groups.any { it.lowercase() in adminGroups }) return true
        return roleContainsAdmin(role)
    }
}

sealed interface PollResult {
    data class Approved(val token: TokenResponse) : PollResult
    data object Pending : PollResult
    data object SlowDown : PollResult
    data object Expired : PollResult
    data object Denied : PollResult
    data class Failure(val message: String) : PollResult
}

class InvalidGrantException(message: String) : Exception(message)
class OidcException(message: String, val status: Int = 0) : Exception(message)

class OidcClient(private val http: OkHttpClient, private val json: Json) {
    private val discoveryCache = ConcurrentHashMap<String, OidcDiscovery>()

    suspend fun fetchAuthConfig(serverUrl: String): AuthConfigDto = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${serverUrl.trimEnd('/')}/api/v1/auth/config")
            .header("Accept", "application/json")
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw OidcException("Server returned ${resp.code} while fetching auth config: ${body.take(200)}", resp.code)
            json.decodeFromString(AuthConfigDto.serializer(), body)
        }
    }

    suspend fun discover(issuer: String): OidcDiscovery = withContext(Dispatchers.IO) {
        val key = issuer.trimEnd('/')
        discoveryCache[key]?.let { return@withContext it }
        val url = "$key/.well-known/openid-configuration"
        val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw OidcException("OIDC discovery failed (${resp.code})", resp.code)
            val parsed = json.decodeFromString(OidcDiscovery.serializer(), body)
            if (parsed.deviceAuthorizationEndpoint.isBlank() || parsed.tokenEndpoint.isBlank()) {
                throw OidcException("Pocket ID discovery response is missing required endpoints")
            }
            discoveryCache[key] = parsed
            parsed
        }
    }

    suspend fun startDeviceAuthorization(
        discovery: OidcDiscovery,
        clientId: String,
        scopes: List<String>,
    ): DeviceAuthorizationResponse = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("scope", scopes.joinToString(" "))
            .build()
        val request = Request.Builder()
            .url(discovery.deviceAuthorizationEndpoint)
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw OidcException("Device authorization failed (${resp.code}): ${extractOAuthError(body) ?: body.take(200)}", resp.code)
            }
            json.decodeFromString(DeviceAuthorizationResponse.serializer(), body)
        }
    }

    suspend fun pollDeviceToken(
        discovery: OidcDiscovery,
        clientId: String,
        deviceCode: String,
    ): PollResult = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .add("device_code", deviceCode)
            .add("client_id", clientId)
            .build()
        val request = Request.Builder()
            .url(discovery.tokenEndpoint)
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.isSuccessful) {
                val token = json.decodeFromString(TokenResponse.serializer(), body)
                if (token.accessToken.isBlank()) PollResult.Failure("Pocket ID returned no access token")
                else PollResult.Approved(token)
            } else {
                when (extractOAuthError(body)) {
                    "authorization_pending" -> PollResult.Pending
                    "slow_down" -> PollResult.SlowDown
                    "expired_token" -> PollResult.Expired
                    "access_denied" -> PollResult.Denied
                    else -> PollResult.Failure(extractOAuthError(body) ?: "Sign-in failed (${resp.code})")
                }
            }
        }
    }

    suspend fun refresh(
        discovery: OidcDiscovery,
        clientId: String,
        refreshToken: String,
    ): TokenResponse = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", clientId)
            .build()
        val request = Request.Builder()
            .url(discovery.tokenEndpoint)
            .header("Accept", "application/json")
            .post(form)
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.isSuccessful) {
                val token = json.decodeFromString(TokenResponse.serializer(), body)
                if (token.accessToken.isBlank()) throw IOException("token refresh returned no access token")
                token
            } else {
                val error = extractOAuthError(body)
                if (error == "invalid_grant" || error == "invalid_client" || error == "unauthorized_client") {
                    throw InvalidGrantException(error ?: "invalid_grant")
                }
                throw IOException("Token refresh failed (${resp.code}): ${error ?: body.take(200)}")
            }
        }
    }

    suspend fun userInfo(discovery: OidcDiscovery, accessToken: String): UserInfo = withContext(Dispatchers.IO) {
        if (discovery.userinfoEndpoint.isBlank()) throw OidcException("OIDC discovery has no userinfo endpoint")
        val request = Request.Builder()
            .url(discovery.userinfoEndpoint)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw OidcException("Userinfo failed (${resp.code})", resp.code)
            json.decodeFromString(UserInfo.serializer(), body)
        }
    }

    private fun extractOAuthError(body: String): String? = try {
        (json.parseToJsonElement(body) as? JsonObject)?.get("error")?.let {
            (it as? JsonPrimitive)?.contentOrNull
        }
    } catch (_: Exception) {
        null
    }

    /** Fallback claims from an ID token when userinfo is temporarily unavailable. */
    fun claimsFromIdToken(idToken: String): UserInfo? {
        val payload = decodeJwtPayload(idToken) ?: return null
        fun str(key: String): String = (payload[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val groups = (payload["groups"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        return UserInfo(
            sub = str("sub"),
            name = str("name"),
            displayName = str("display_name"),
            preferredUsername = str("preferred_username"),
            email = str("email"),
            groups = groups,
            role = payload["role"] ?: payload["roles"],
        )
    }
}

fun decodeJwtPayload(jwt: String): JsonObject? {
    return try {
        val parts = jwt.split(".")
        if (parts.size < 2) return null
        val bytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
    } catch (_: Exception) {
        null
    }
}

private fun roleContainsAdmin(role: JsonElement?): Boolean {
    if (role == null) return false
    return when (role) {
        is JsonPrimitive -> role.contentOrNull?.lowercase()?.contains("admin") == true
        is JsonArray -> role.any { el -> (el as? JsonPrimitive)?.contentOrNull?.lowercase()?.contains("admin") == true }
        else -> false
    }
}

fun isValidServerUrl(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    return parsed.scheme == "https" || parsed.scheme == "http"
}
