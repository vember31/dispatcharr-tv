package xyz.vember31.tv.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class SessionState(
    val loaded: Boolean = false,
    val profiles: List<StoredProfile> = emptyList(),
    val activeSub: String? = null,
)

data class DeviceLoginFlow(
    val serverUrl: String,
    val authConfig: AuthConfigDto,
    val discovery: OidcDiscovery,
    val device: DeviceAuthorizationResponse,
)

/**
 * Owns the TV's signed-in Pocket ID sessions. Each profile has its own access
 * and refresh token; multiple people can be signed in on the same TV and
 * switch via the profile picker. The BFF never sees these refresh tokens.
 */
class SessionManager(
    private val settings: SettingsRepository,
    private val secureStore: SecureStore,
    private val oidc: OidcClient,
) {
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val stateMutex = Mutex()
    private val refreshLocks = ConcurrentHashMap<String, Mutex>()
    private val authConfigCache = ConcurrentHashMap<String, AuthConfigDto>()
    private val discoveryCache = ConcurrentHashMap<String, OidcDiscovery>()

    init {
        val stored = secureStore.load()
        val profiles = stored.profiles
        val initialActive = when {
            profiles.isEmpty() -> null
            profiles.size == 1 && !profiles[0].needsLogin -> profiles[0].sub
            else -> null // multiple profiles -> always show "Who's watching?" on cold start
        }
        _state.value = SessionState(loaded = true, profiles = profiles, activeSub = initialActive)
    }

    fun profile(sub: String?): StoredProfile? = _state.value.profiles.firstOrNull { it.sub == sub }

    fun activeProfile(): StoredProfile? = profile(_state.value.activeSub)

    suspend fun setActive(sub: String?) {
        stateMutex.withLock {
            val current = _state.value
            val target = current.profiles.firstOrNull { it.sub == sub }
            val updatedProfiles = if (target != null) {
                val now = System.currentTimeMillis()
                current.profiles.map { if (it.sub == target.sub) it.copy(lastUsedAtMs = now) else it }
            } else current.profiles
            val newState = current.copy(profiles = updatedProfiles, activeSub = target?.sub)
            _state.value = newState
            secureStore.save(StoredSessions(updatedProfiles, target?.sub))
        }
    }

    suspend fun removeProfile(sub: String) {
        stateMutex.withLock {
            val current = _state.value
            val updated = current.profiles.filterNot { it.sub == sub }
            val newActive = if (current.activeSub == sub) null else current.activeSub
            _state.value = current.copy(profiles = updated, activeSub = newActive)
            secureStore.save(StoredSessions(updated, newActive))
        }
    }

    suspend fun authConfig(serverUrl: String = settings.settings.value.serverUrl): AuthConfigDto {
        val key = serverUrl.trimEnd('/')
        authConfigCache[key]?.let { return it }
        val cfg = oidc.fetchAuthConfig(key)
        if (cfg.issuer.isBlank() || cfg.clientId.isBlank()) {
            throw OidcException("This server does not have Pocket ID sign-in configured")
        }
        authConfigCache[key] = cfg
        return cfg
    }

    suspend fun discovery(issuer: String): OidcDiscovery {
        val key = issuer.trimEnd('/')
        discoveryCache[key]?.let { return it }
        val d = oidc.discover(key)
        discoveryCache[key] = d
        return d
    }

    suspend fun startDeviceLogin(): DeviceLoginFlow {
        val serverUrl = settings.settings.value.serverUrl
        val cfg = authConfig(serverUrl)
        val discovery = discovery(cfg.issuer)
        val scopes = cfg.scopes.ifEmpty { listOf("openid", "profile", "email", "groups", "offline_access") }
        val device = oidc.startDeviceAuthorization(discovery, cfg.clientId, scopes)
        return DeviceLoginFlow(serverUrl, cfg, discovery, device)
    }

    suspend fun pollDeviceLogin(flow: DeviceLoginFlow): PollResult =
        oidc.pollDeviceToken(flow.discovery, flow.authConfig.clientId, flow.device.deviceCode)

    suspend fun completeDeviceLogin(flow: DeviceLoginFlow, token: TokenResponse): StoredProfile {
        var info: UserInfo? = null
        try {
            info = oidc.userInfo(flow.discovery, token.accessToken)
        } catch (_: Exception) {
            // Fall back to ID token claims if userinfo is temporarily unavailable.
        }
        val claims = info ?: oidc.claimsFromIdToken(token.idToken)
        ?: throw OidcException("Could not read your Pocket ID profile")
        if (claims.sub.isBlank()) throw OidcException("Pocket ID profile did not include a subject")
        val display = claims.displayName.ifBlank { claims.name }.ifBlank { claims.preferredUsername }.ifBlank { claims.email }.ifBlank { "Viewer" }
        val now = System.currentTimeMillis()
        stateMutex.withLock {
            val current = _state.value
            val existing = current.profiles.firstOrNull { it.sub == claims.sub }
            val profile = StoredProfile(
                sub = claims.sub,
                displayName = display,
                username = claims.preferredUsername,
                email = claims.email,
                groups = claims.groups,
                isAdmin = claims.isAdmin(),
                accessToken = token.accessToken,
                refreshToken = token.refreshToken,
                idToken = token.idToken,
                accessExpiresAtMs = now + token.expiresIn.coerceAtLeast(60) * 1000L,
                addedAtMs = existing?.addedAtMs ?: now,
                lastUsedAtMs = now,
                colorIndex = existing?.colorIndex ?: colorIndexFor(claims.sub),
            )
            val updated = if (existing != null) current.profiles.map { if (it.sub == profile.sub) profile else it }
            else current.profiles + profile
            _state.value = current.copy(profiles = updated)
            secureStore.save(StoredSessions(updated, current.activeSub))
            return profile
        }
    }

    private fun colorIndexFor(sub: String): Int = ((sub.hashCode() % 6) + 6) % 6

    suspend fun accessToken(sub: String): String? {
        val p = profile(sub) ?: return null
        if (p.refreshToken.isBlank()) return null
        if (p.accessToken.isNotBlank() && System.currentTimeMillis() < p.accessExpiresAtMs - 60_000) return p.accessToken
        return forceRefresh(sub)
    }

    /**
     * Refreshes a profile's access token. Pocket ID rotates refresh tokens on
     * every use, so updates are serialized per profile and persisted atomically.
     * Throws IOException on transient network/server failures; returns null
     * when the refresh token is no longer valid (the profile is marked as
     * needing sign-in again).
     */
    suspend fun forceRefresh(sub: String): String? {
        val lock = refreshLocks.getOrPut(sub) { Mutex() }
        return lock.withLock {
            val current = profile(sub) ?: return@withLock null
            if (current.refreshToken.isBlank()) return@withLock null
            // Another caller may have refreshed while we waited for the lock.
            if (current.accessToken.isNotBlank() && System.currentTimeMillis() < current.accessExpiresAtMs - 60_000) {
                return@withLock current.accessToken
            }
            val serverUrl = settings.settings.value.serverUrl
            val cfg = authConfig(serverUrl)
            val discovery = discovery(cfg.issuer)
            val refreshed = try {
                oidc.refresh(discovery, cfg.clientId, current.refreshToken)
            } catch (e: InvalidGrantException) {
                markNeedsLogin(sub)
                return@withLock null
            }
            val now = System.currentTimeMillis()
            val updatedProfile = current.copy(
                accessToken = refreshed.accessToken,
                refreshToken = refreshed.refreshToken.ifBlank { current.refreshToken },
                idToken = refreshed.idToken.ifBlank { current.idToken },
                accessExpiresAtMs = now + refreshed.expiresIn.coerceAtLeast(60) * 1000L,
                lastUsedAtMs = now,
            )
            stateMutex.withLock {
                val st = _state.value
                val updated = st.profiles.map { if (it.sub == sub) updatedProfile else it }
                _state.value = st.copy(profiles = updated)
                secureStore.save(StoredSessions(updated, st.activeSub))
            }
            updatedProfile.accessToken
        }
    }

    private suspend fun markNeedsLogin(sub: String) {
        stateMutex.withLock {
            val st = _state.value
            val updated = st.profiles.map {
                if (it.sub == sub) it.copy(accessToken = "", refreshToken = "", idToken = "", accessExpiresAtMs = 0) else it
            }
            _state.value = st.copy(profiles = updated)
            secureStore.save(StoredSessions(updated, st.activeSub))
        }
    }
}

class UnauthorizedException(message: String = "Your session has expired") : Exception(message)

@Suppress("unused")
fun Throwable.isNetworkFailure(): Boolean = this is IOException
