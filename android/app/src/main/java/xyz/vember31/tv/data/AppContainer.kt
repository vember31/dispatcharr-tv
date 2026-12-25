package xyz.vember31.tv.data

import android.app.Application
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(app: Application) {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
        isLenient = true
    }

    private val baseHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(75, TimeUnit.SECONDS)
        .build()

    val settings = SettingsRepository(app)
    private val secureStore = SecureStore(app)
    private val oidc = OidcClient(baseHttp, json)
    val session = SessionManager(settings, secureStore, oidc)
    val api = ApiClient(session, settings, json, baseHttp)
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Coil shares the API's base URL but adds the active profile's bearer
     * token for BFF-hosted images (channel logos, artwork). External https
     * posters are fetched without any token.
     */
    private val imageHttp: OkHttpClient = baseHttp.newBuilder()
        .callTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val sub = session.state.value.activeSub
            val isBffImage = request.url.encodedPath.startsWith("/api/v1/")
            if (sub != null && isBffImage) {
                val token = runCatching { runBlocking { session.accessToken(sub) } }.getOrNull()
                if (!token.isNullOrBlank()) {
                    return@addInterceptor chain.proceed(
                        request.newBuilder().header("Authorization", "Bearer $token").build(),
                    )
                }
            }
            chain.proceed(request)
        }
        .build()

    val imageLoader: ImageLoader = ImageLoader.Builder(app)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { imageHttp }))
        }
        .crossfade(true)
        .build()
}
