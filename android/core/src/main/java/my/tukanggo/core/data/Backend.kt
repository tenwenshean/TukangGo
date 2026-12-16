package my.tukanggo.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.compose.auth.ComposeAuth
import io.github.jan.supabase.compose.auth.googleNativeLogin
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.storage.Storage
import kotlinx.serialization.json.Json
import my.tukanggo.core.BuildConfig

/** Which app this build is. Each app calls [Backend.init] once in its Application.onCreate. */
enum class AppKind { CUSTOMER, WORKER }

/**
 * TukangGo uses two separate Supabase projects:
 *
 *  - CUSTOMER project: customer logins + customer data + the shared marketplace
 *    (jobs, offers, tracking, chat, reviews, favourites, proof photos).
 *  - WORKER project: worker logins + worker data (skills, online, GPS, wallet, notifications, reports).
 *
 * [account] is where this app's users sign in and keep their own data.
 * [market] is the marketplace. In the customer app it is the same client as [account];
 * in the worker app it is a client for the customer project that sends the worker's login
 * (the customer project trusts worker-project logins).
 */
object Backend {
    var app: AppKind = AppKind.CUSTOMER
        private set

    fun init(kind: AppKind) {
        app = kind
    }

    val isWorkerApp: Boolean get() = app == AppKind.WORKER

    private val customerUrl get() = BuildConfig.SUPABASE_URL
    private val customerKey get() = BuildConfig.SUPABASE_ANON_KEY
    private val workerUrl get() = BuildConfig.WORKER_SUPABASE_URL
    private val workerKey get() = BuildConfig.WORKER_SUPABASE_ANON_KEY

    val isConfigured: Boolean
        get() = customerUrl.startsWith("https://") && customerKey.isNotBlank() &&
            (!isWorkerApp || (workerUrl.startsWith("https://") && workerKey.isNotBlank()))

    /** Google sign-in shows only when GOOGLE_WEB_CLIENT_ID is set in local.properties. */
    val googleEnabled: Boolean
        get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.endsWith(".apps.googleusercontent.com")

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    /** The project this app's users sign in to (customer project, or worker project in the worker app). */
    val account: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = if (isWorkerApp) workerUrl else customerUrl,
            supabaseKey = if (isWorkerApp) workerKey else customerKey,
        ) {
            defaultSerializer = KotlinXSerializer(json)
            install(Auth)
            install(Postgrest)
            install(Realtime)
            install(Storage)
            install(ComposeAuth) {
                if (googleEnabled) googleNativeLogin(serverClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID)
            }
        }
    }

    /** The marketplace (customer project). */
    val market: SupabaseClient by lazy {
        if (!isWorkerApp) {
            account
        } else {
            createSupabaseClient(supabaseUrl = customerUrl, supabaseKey = customerKey) {
                defaultSerializer = KotlinXSerializer(json)
                // Sign requests with the worker's login from the worker project.
                accessToken = { account.auth.currentAccessTokenOrNull() }
                install(Postgrest)
                install(Realtime)
                install(Storage)
            }
        }
    }

    /** Kept for sign-in code: same as [account]. */
    val client: SupabaseClient get() = account
}
