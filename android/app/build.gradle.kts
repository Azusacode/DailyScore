plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "com.dailyscore.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dailyscore.open"
        minSdk = 26            // Android 8.0：覆盖鸿蒙 2～4、澎湃 OS、MIUI
        targetSdk = 36
        versionCode = 5
        versionName = "0.4.1"
        // 检查更新：读公开仓库的最新 Release（GitHub API 不需要登录）
        buildConfigField("String", "UPDATE_REPO", "\"Azusacode/DailyScore\"")
        // 个人版只提示有新版本，不在线下载（个人版安装包含真实计划，不放到网上）；导出公开版时改为 true
        buildConfigField("boolean", "ONLINE_UPDATE", "true")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.mozilla:rhino:1.7.15")          // 运行 planner-core.js（纯 Java，不依赖谷歌服务）

    val room = "2.7.2"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    kapt("androidx.room:room-compiler:$room")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("androidx.health.connect:connect-client:1.1.0")   // Health Connect 只读；没有此服务的设备自动隐藏健康功能

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")   // JVM 单元测试里替代 Android 的 org.json
}
