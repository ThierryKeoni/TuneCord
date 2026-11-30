import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Discord's Social SDK can't be redistributed in this public repo. Put
// discord_partner_sdk.aar in app/libs (CI downloads it from the DISCORD_SDK_URL secret).
// Without it the app still builds, but can't talk to Discord (useful for testing the UI).
val sdkAar = file("libs/discord_partner_sdk.aar")
val hasSdk = sdkAar.exists()
if (!hasSdk) logger.warn("TuneCord: libs/discord_partner_sdk.aar not found — building WITHOUT Discord (stub).")

// Unpack the SDK's headers/libraries so CMake can link it directly (no Prefab needed).
val sdkDir = layout.buildDirectory.dir("discord-sdk").get().asFile
if (hasSdk) {
    copy {
        from(zipTree(sdkAar)) { include("prefab/**", "jni/**") }
        into(sdkDir)
    }
}

// Version follows the desktop app (../package.json).
val pkgVersion: String = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"")
    .find(rootProject.file("../package.json").readText())?.groupValues?.get(1) ?: "1.0.0"
val versionParts = pkgVersion.split(".").map { it.toIntOrNull() ?: 0 } + listOf(0, 0, 0)

// Optional fixed signing key (so updates install over the old version).
val keystoreFile = rootProject.file("release.keystore")
val keystorePassword: String? = System.getenv("ANDROID_KEYSTORE_PASSWORD")

android {
    namespace = "app.tunecord.android"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "app.tunecord.android"
        minSdk = 26
        targetSdk = 35
        versionCode = versionParts[0] * 10000 + versionParts[1] * 100 + versionParts[2]
        versionName = pkgVersion
        buildConfigField("boolean", "HAS_DISCORD_SDK", hasSdk.toString())
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DTUNECORD_HAS_SDK=${if (hasSdk) "ON" else "OFF"}",
                    "-DDISCORD_SDK_DIR=${sdkDir.absolutePath.replace('\\', '/')}",
                )
                cppFlags += "-std=c++17"
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        if (keystoreFile.exists() && keystorePassword != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = "tunecord"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    if (hasSdk) implementation(files("libs/discord_partner_sdk.aar"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.browser:browser:1.8.0")
}
