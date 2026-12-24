import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.papergomoku"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.papergomoku"
        minSdk = 26
        targetSdk = 37
        versionCode = 20
        versionName = "5.0.6"
        // 原生三引擎与 llama.cpp 均为 arm64-v8a；与 V2 实际交付架构保持一致，避免 Compose 依赖附带的其他 ABI 小库造成“多 ABI 可装”的误导。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // 发布签名只从仓库外或本地未跟踪的 keystore.properties 读取。
    // 开源仓库不包含私钥；未配置时 Release 仍可构建为未签名 APK，Debug 使用标准调试签名。
    val releaseKeystorePropsFile = rootProject.file("keystore.properties")
    val hasReleaseKeystore = releaseKeystorePropsFile.exists()

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                val props = Properties()
                releaseKeystorePropsFile.inputStream().use { input -> props.load(input) }
                val storePath = props.getProperty("storeFile")
                require(!storePath.isNullOrBlank()) { "keystore.properties 缺少 storeFile" }
                storeFile = rootProject.file(storePath)
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += setOf("**/librapfi.so", "**/libc++_shared.so", "**/libpentazen15.so", "**/libblupig.so", "**/libllama-cli.so")
        }
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/*.kotlin_module")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.jvmArgs("-Xmx1200m") }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // V3 M1 UI 基础设施（版本已在 M0 探针/仓库验证）
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("dev.chrisbanes.haze:haze:2.3.0")
    implementation("dev.chrisbanes.haze:haze-glass:2.3.0")
    // Liquid Glass UI：Kyant0/AndroidLiquidGlass Backdrop 2.0.2 与 Shapes 1.2.1（本地 AAR，Apache-2.0）
    implementation(files("libs/backdrop-android-2.0.2.aar", "libs/shapes-android-1.2.1.aar"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}