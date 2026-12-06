import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val externalSigningFile = file(
    System.getenv("XINGYUAN_SIGNING_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.android-signing/xingyuan-companion/signing.properties",
)
val repositorySigningFile = rootProject.file("signing.properties")
val releaseSigningFile = when {
    externalSigningFile.isFile -> externalSigningFile
    repositorySigningFile.isFile -> repositorySigningFile
    else -> externalSigningFile
}
val releaseSigning = Properties().apply {
    if (releaseSigningFile.isFile) {
        releaseSigningFile.inputStream().use(::load)
    }
}

fun signingValue(property: String, environment: String): String? =
    releaseSigning.getProperty(property)?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv(environment)?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = signingValue("storeFile", "XINGYUAN_STORE_FILE")
val releaseStorePassword = signingValue("storePassword", "XINGYUAN_STORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "XINGYUAN_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "XINGYUAN_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "com.menglimi.xingyuan"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.menglimi.xingyuan"
        minSdk = 26
        targetSdk = 35
        versionCode = 34
        versionName = "0.4.2"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            manifestPlaceholders["appLabel"] = "手机陪伴终端"
            manifestPlaceholders["cleartextPermitted"] = "false"
            buildConfigField("boolean", "ENABLE_LOCATION_SHARING", "false")
            buildConfigField("boolean", "ENABLE_SCREEN_SHARE", "false")
            buildConfigField("boolean", "PRIVATE_CLEARTEXT_ENABLED", "false")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("lanRelease") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-lan"
            manifestPlaceholders["appLabel"] = "手机陪伴终端"
            manifestPlaceholders["cleartextPermitted"] = "true"
            buildConfigField("boolean", "PRIVATE_CLEARTEXT_ENABLED", "true")
        }
        create("locationLanRelease") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-location-lan"
            manifestPlaceholders["appLabel"] = "手机陪伴终端"
            manifestPlaceholders["cleartextPermitted"] = "true"
            buildConfigField("boolean", "ENABLE_LOCATION_SHARING", "true")
            buildConfigField("boolean", "PRIVATE_CLEARTEXT_ENABLED", "true")
        }
        create("fullLanRelease") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-full-lan"
            manifestPlaceholders["appLabel"] = "手机陪伴终端"
            manifestPlaceholders["cleartextPermitted"] = "true"
            buildConfigField("boolean", "ENABLE_LOCATION_SHARING", "true")
            buildConfigField("boolean", "PRIVATE_CLEARTEXT_ENABLED", "true")
        }
        debug {
            versionNameSuffix = "-debug"
            manifestPlaceholders["appLabel"] = "手机陪伴终端"
            manifestPlaceholders["cleartextPermitted"] = "true"
            buildConfigField("boolean", "ENABLE_LOCATION_SHARING", "true")
            buildConfigField("boolean", "ENABLE_SCREEN_SHARE", "true")
            buildConfigField("boolean", "PRIVATE_CLEARTEXT_ENABLED", "true")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

gradle.taskGraph.whenReady {
    val releaseRequested = allTasks.any { task ->
        task.name.contains("Release", ignoreCase = true) &&
            !task.name.contains("UnitTest", ignoreCase = true)
    }
    if (releaseRequested && !hasReleaseSigning) {
        throw GradleException(
            "Release signing is required. Configure ~/.android-signing/" +
                "xingyuan-companion/signing.properties, android/signing.properties, " +
                "or XINGYUAN_STORE_FILE/XINGYUAN_STORE_PASSWORD/" +
                "XINGYUAN_KEY_ALIAS/XINGYUAN_KEY_PASSWORD.",
        )
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.transition:transition:1.5.1")

    // 视频通话摄像头：CameraX 负责取景、方向跟随与镜头控制（变焦/对焦/曝光/手电）。
    // 固定 1.4.2 —— 1.5+ 起 camera-core 依赖 Kotlin 2.x stdlib，与当前 Kotlin 1.9
    // 编译器的 metadata 版本不兼容（"binary version of its metadata is 2.x"）。
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.lifecycle:lifecycle-runtime:2.8.7")

    testImplementation("junit:junit:4.13.2")
}
