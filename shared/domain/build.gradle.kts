import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    // AGP 9：KMP 模块不能再和 com.android.library 混用，改走这个插件。
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // 原来写在 androidTarget() 上的配置，现在统一进 kotlin { android { } }。
    android {
        namespace = "com.memi.domain"
        // Compose 1.13 起要求 API 37.1（minor 版本），旧的 compileSdk = 37 只到 37.0。
        compileSdk {
            version = release(37) {
                minorApiLevel = 1
            }
        }
        minSdk = 26
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        // 单元测试默认关闭，commonTest 要跑必须显式开 host test。
        withHostTestBuilder {}.configure {}
    }
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
