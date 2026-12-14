import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// 签名信息放在根目录的 keystore.properties（不入库）。
// 没有这个文件时（比如在别的机器上只想要个未签名包）release 仍然能构建。
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasReleaseKeystore = keystoreProperties.getProperty("storeFile")?.isNotBlank() == true

android {
    namespace = "com.memi.android"
    // Compose 1.13 起要求 API 37.1（minor 版本），旧的 compileSdk = 37 只到 37.0。
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.memi.android"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "0.3.2"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // ABI 策略：调试包保留 x86_64 以支持模拟器；正式包只出 arm64 真机包。
        debug {
            // 调试包也使用正式 keystore，保证与 release 包签名一致、可互相覆盖安装；
            // 没有 keystore.properties 时保留 AGP 默认 debug 签名。
            signingConfigs.findByName("release")?.let { signingConfig = it }
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            // R8：压缩 + 混淆 + 无用 dex 裁剪。关着的时候 dex 占整包 90% 以上，
            // 打开的收益是几十 MB 级别，不是百分之几。
            isMinifyEnabled = true
            // 资源裁剪要和 R8 一起开，否则只删代码不删引用不到的资源。
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += listOf("arm64-v8a") }
        }
    }

    // 只保留中文和英文资源：Material3 等库自带 80+ 语言的翻译，
    // 全留下 resources.arsc 会白胖几百 KB，而这个 App 只面向中文用户。
    androidResources {
        localeFilters += listOf("zh", "en")
    }

    buildFeatures {
        compose = true
        // Shizuku UserService 的 AIDL：只在可选增强里用，release 混淆时靠 keep 规则保住。
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // 依赖自带的许可证、版本戳、协程调试探针都只在编译期有用，不进包。
        resources.excludes += "/META-INF/**/LICENSE.txt"
        resources.excludes += "/META-INF/*.version"
        resources.excludes += "DebugProbesKt.bin"
        jniLibs {
            // sqlite-vec 通过 sqlite3_load_extension 从 nativeLibraryDir 加载，
            // 需要把 .so 解压到磁盘，而不是直接从 APK 映射。
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(project(":shared:domain"))
    implementation(project(":shared:platform"))
    implementation(project(":shared:data"))
    implementation(project(":shared:network"))
    implementation(project(":shared:agent"))
    implementation(project(":features:core-ui"))
    implementation(project(":features:chat"))
    implementation(project(":features:life"))
    implementation(project(":features:memory"))
    implementation(project(":features:persona"))
    implementation(project(":features:settings"))
    implementation(project(":features:onboarding"))
    implementation(project(":features:backup"))
    implementation(project(":features:debug"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.health.connect.client)
    implementation(libs.kotlinx.datetime)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    // 可选增强：Shizuku 不存在时所有能力都有手动路径，不构成硬依赖。
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.animation)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    debugImplementation(libs.compose.ui.tooling)
    // 调试桥只在 debug 变体里编译；release 包里不会出现任何服务代码。
    debugImplementation(project(":features:debugbridge"))
}
