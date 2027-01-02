import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// CI 에서 VERSION_CODE / VERSION_NAME 을 넘겨준다 (로컬 빌드는 기본값)
val ciVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
val ciVersionName = System.getenv("VERSION_NAME") ?: "0.1.0-dev"
// 앱 내 업데이트 확인에 쓰는 GitHub 저장소 (Actions 가 자동으로 넣어줌 → 저장소 이름을 바꿔도 다음 빌드부터 따라감)
val githubRepo = System.getenv("GITHUB_REPOSITORY") ?: "wlee41044-ux/wlee41044-ux-arca-downloader"

android {
    namespace = "io.github.arcadownloader"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.arcadownloader"
        minSdk = 26
        targetSdk = 35
        versionCode = ciVersionCode
        versionName = ciVersionName
        // ONNX Runtime 이 커서 실제 휴대폰용만 넣음 (에뮬레이터용 x86 은 뺌)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        buildConfigField("Boolean", "IS_TEST", "false")
    }

    signingConfigs {
        // 개인용 앱이라 고정 키스토어를 저장소에 포함한다.
        // 항상 같은 키로 서명되므로 새 버전을 기존 앱 위에 덮어 설치할 수 있다.
        create("shared") {
            storeFile = rootProject.file("keystore/arca-downloader.jks")
            storePassword = "arcadownloader"
            keyAlias = "arca"
            keyPassword = "arcadownloader"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
        // 시험판: 기존 앱과 따로 설치 (applicationId 뒤에 .test, 이름 "아카 다운로더 테스트", 데이터도 따로)
        create("beta") {
            initWith(getByName("release"))
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            buildConfigField("Boolean", "IS_TEST", "true")
            matchingFallbacks += listOf("release")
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

    sourceSets {
        // DB 마이그레이션 테스트(Robolectric)가 예전 스키마(JSON)를 읽을 수 있게 debug 에만 넣음
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware"); it.maxHeapSize = "4g"; it.testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.video)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.okhttp)
    implementation(libs.play.services.auth)
    implementation(libs.kotlinx.coroutines.play.services)
    // 한국어 없는 만화 찾기: 폰 안 글자 인식 (모델은 Play 서비스가 받아 둠)
    implementation(libs.mlkit.text.korean)
    implementation(libs.mlkit.text.japanese)
    // 자동 역식: 말풍선 찾기·만화 글자 읽기 모델 실행, 번역기 키가 없을 때 쓰는 폰 안 번역
    implementation(libs.onnxruntime)
    implementation(libs.mlkit.translate)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
