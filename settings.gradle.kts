pluginManagement {
    repositories {
        // 国内网络下优先走镜像，失败时仍会回落到官方仓库
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
    }
}

rootProject.name = "Memi"

include(":androidApp")
include(":shared:domain")
include(":shared:platform")
include(":shared:data")
include(":shared:network")
include(":shared:agent")
include(":features:core-ui")
include(":features:chat")
include(":features:life")
include(":features:memory")
include(":features:persona")
include(":features:settings")
include(":features:onboarding")
include(":features:backup")
include(":features:debug")
include(":features:debugbridge")
