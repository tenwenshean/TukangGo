import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Keys come from android/local.properties (git-ignored). See local.properties.example.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun prop(key: String): String = (localProps.getProperty(key) ?: System.getenv(key) ?: "").trim()

android {
    namespace = "my.tukanggo.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        // Customer project (customer logins + marketplace).
        buildConfigField("String", "SUPABASE_URL", "\"${prop("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${prop("SUPABASE_ANON_KEY")}\"")
        // Worker project (worker logins + worker data). Used by the worker app.
        buildConfigField("String", "WORKER_SUPABASE_URL", "\"${prop("WORKER_SUPABASE_URL")}\"")
        buildConfigField("String", "WORKER_SUPABASE_ANON_KEY", "\"${prop("WORKER_SUPABASE_ANON_KEY")}\"")
        buildConfigField("boolean", "MAPS_ENABLED", prop("MAPS_API_KEY").isNotEmpty().toString())
        // Google sign-in: the *Web* OAuth client ID from Google Cloud (same one entered in Supabase).
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${prop("GOOGLE_WEB_CLIENT_ID")}\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.androidx.core.ktx)
    api(libs.androidx.activity.compose)
    api(libs.androidx.lifecycle.runtime.compose)
    api(libs.androidx.lifecycle.service)
    api(libs.androidx.navigation.compose)
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.ui.tooling.preview)
    api(libs.compose.material3)
    api(libs.compose.material.icons)
    debugApi(libs.compose.ui.tooling)

    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.play)

    api(platform(libs.supabase.bom))
    api(libs.supabase.auth)
    api(libs.supabase.postgrest)
    api(libs.supabase.realtime)
    api(libs.supabase.storage)
    api(libs.supabase.compose.auth)
    api(libs.ktor.client.okhttp)

    api(libs.play.location)
    api(libs.play.maps)
    api(libs.maps.compose)
    api(libs.coil.compose)
    api(libs.osmdroid.android)
}
