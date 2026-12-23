import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Load signing config from keystore.properties (local) or env vars (CI). Either source is optional;
// if neither is present, the release build falls back to unsigned and Android will refuse to install it.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey) ?: System.getenv(envKey)

val signingStoreFile = signingValue("storeFile", "KEYSTORE_FILE")
val signingStorePassword = signingValue("storePassword", "KEYSTORE_PASSWORD")
val signingKeyAlias = signingValue("keyAlias", "KEY_ALIAS")
val signingKeyPassword = signingValue("keyPassword", "KEY_PASSWORD")
val hasReleaseSigning = listOf(signingStoreFile, signingStorePassword, signingKeyAlias, signingKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "com.meo.mediawidget"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.meo.mediawidget"
        minSdk = 31
        targetSdk = 35
        versionCode = 10
        versionName = "0.5.4"
    }

    buildFeatures {
        viewBinding = false
    }

    // Kein verschlüsselter Google-Block mit Abhängigkeitsdaten in der APK:
    // F-Droid und IzzyOnDroid lehnen ihn ab, weil ihn nur Google lesen kann.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(signingStoreFile!!)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // Eigene Kennung: der Testbuild lässt sich neben der veröffentlichten
            // Version installieren, egal mit welchem Debug-Schlüssel er signiert ist.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
}
