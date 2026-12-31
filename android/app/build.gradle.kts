// ソラクラベ（Kotlin / Jetpack Compose のネイティブアプリ）
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val nvidiaApiKey: String = (
    System.getenv("NVIDIA_API_KEY")
        ?: localProps.getProperty("nvidia.api.key")
        ?: ""
).trim().replace("\"", "\\\"")

val mapsApiKey: String = (
    System.getenv("MAPS_API_KEY")
        ?: localProps.getProperty("maps.api.key")
        ?: ""
).trim().replace("\"", "\\\"")

val privateAiForecastEnabled: Boolean = (
    System.getenv("PRIVATE_AI_FORECAST_ENABLED")
        ?: localProps.getProperty("private.ai.forecast.enabled")
        ?: "true"
).trim().lowercase() !in listOf("0", "false", "no")

val releaseStoreFilePath: String? =
    System.getenv("ANDROID_KEYSTORE_PATH") ?: keystoreProps.getProperty("storeFile")
val hasReleaseKeystore = !releaseStoreFilePath.isNullOrBlank() && rootProject.file(releaseStoreFilePath).exists()

android {
    namespace = "app.sorakurabe"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.sorakurabe"
        minSdk = 26
        targetSdk = 37
        versionCode = 26
        versionName = "5.3.2"
        buildConfigField("String", "SORA_AI_API_KEY", "\"$nvidiaApiKey\"")
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")
        buildConfigField("boolean", "PRIVATE_AI_FORECAST_ENABLED", privateAiForecastEnabled.toString())
        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFilePath!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: keystoreProps.getProperty("storePassword") ?: ""
                keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: keystoreProps.getProperty("keyAlias") ?: ""
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: keystoreProps.getProperty("keyPassword") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // keystore.properties / CI環境変数があれば Play Store 用リリース鍵で署名、なければ個人配布用デバッグ鍵
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.all { it.environment("HTML_DIR", System.getenv("HTML_DIR") ?: "") }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.maps.android:maps-compose:9.0.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
