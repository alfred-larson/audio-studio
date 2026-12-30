plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val studioAbis = listOf("arm64-v8a", "x86_64")
val separateApks = providers.gradleProperty("splitApks").orNull.toBoolean()

android {
    namespace = "studio.audio"

    compileSdk = 35

    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "studio.audio"

        minSdk = 26
        targetSdk = 35

        versionCode = 644
        versionName = "6.30.4"

        if (!separateApks) ndk { abiFilters += studioAbis }

        externalNativeBuild {
            cmake {
                cppFlags += listOf(
                    "-std=c++17",
                    "-Wall",
                    "-Wextra",
                    "-fvisibility=hidden"
                )

                arguments += listOf(
                    "-DANDROID_STL=c++_shared"
                )
            }
        }
    }

    // Keep a single APK for local development. Build all three release
    // artifacts from the same sources with -PsplitApks=true.
    splits {
        abi {
            isEnable = separateApks
            reset()
            include(*studioAbis.toTypedArray())
            isUniversalApk = separateApks
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isJniDebuggable = true
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true

            proguardFiles(
                getDefaultProguardFile(
                    "proguard-android-optimize.txt"
                ),
                "proguard-rules.pro"
            )
        }

        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        jniLibs {
            // yt-dlp for Android ships the interpreter data as a ZIP with a .so suffix.
            keepDebugSymbols += "**/libpython.zip.so"
            // Some AARs contain 32-bit libraries even though our audio engine
            // only builds for 64-bit Android. Keep them out of the universal APK.
            excludes += listOf("**/armeabi-v7a/**", "**/x86/**")
            pickFirsts += studioAbis.map { "**/$it/libc++_shared.so" }
            useLegacyPackaging = true
        }

        resources {
            excludes += setOf(
                "/META-INF/AL2.0",
                "/META-INF/LGPL2.1"
            )
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")

    implementation(
        platform(
            "androidx.compose:compose-bom:2025.04.01"
        )
    )

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("com.google.oboe:oboe:1.9.3")
    implementation("dev.chrisbanes.haze:haze:1.5.4")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-datasource:1.6.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation(
        "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1"
    )

    implementation(
        "io.github.maxrave-dev:ffmpeg-kit-audio:6.0.1"
    )

    debugImplementation("androidx.compose.ui:ui-tooling")
}
