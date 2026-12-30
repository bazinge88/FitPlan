plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp") version "2.2.10-2.0.2"
}

android {
    namespace = "com.suyi.fit"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.suyi.fit"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "3.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseStore = providers.environmentVariable("FIT_KEYSTORE").orNull
    val sideload = providers.gradleProperty("fitSideload").orNull == "true"
    if (!sideload && !releaseStore.isNullOrBlank()) {
        signingConfigs.create("production") {
            storeFile = rootProject.file(releaseStore)
            storePassword = providers.environmentVariable("FIT_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("FIT_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("FIT_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            // R8：压缩代码与资源，减少 dex/代码常驻内存与安装包体积（不改变任何界面）。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 本地侧载交付：沿用 v1 的 debug keystore，保证 APK 可直接覆盖安装。
            signingConfig = if (sideload) signingConfigs.getByName("debug")
                else signingConfigs.findByName("production")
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
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets {
        // 供 Robolectric 单测中的 MigrationTestHelper 读取 Room schema JSON（仅 debug，不打进 release 包）
        getByName("debug").assets.directories.add("$projectDir/schemas")
    }

    androidResources {
        noCompress += "task"
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}


ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.core:core-splashscreen:1.2.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")

    implementation("androidx.compose.ui:ui:1.11.4")
    implementation("androidx.compose.ui:ui-graphics:1.11.4")
    implementation("androidx.compose.ui:ui-tooling-preview:1.11.4")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.material3:material3:1.4.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // CameraX + 端侧离线姿态识别（P3 视频动作分析）
    val cameraxVersion = "1.5.3"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-video:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.mediapipe:tasks-vision:0.10.35")

    debugImplementation("androidx.compose.ui:ui-tooling:1.11.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.room:room-testing:2.8.5")
    testImplementation("org.robolectric:robolectric:4.16")
}
