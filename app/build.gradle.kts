plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.localmind"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.localmind"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "0.7.1"

        resourceConfigurations += listOf("zh", "en")

        // 只带 arm64-v8a：目标机型是 ARM64，32 位没有意义且会让包体翻倍
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        viewBinding = true
    }

    // native 库不在 Gradle 里编译（ARM64 主机没有可用的 NDK clang / ninja），
    // 由 scripts/build-native.sh 预编译后放进 src/main/jniLibs/。
    // .gguf 已经是压缩过的量化权重，再压一遍只会让解压变慢
    androidResources {
        noCompress += "gguf"
    }

    // 目标机型是手机，ChromeOS 的 x86_64 ABI 提示与本项目无关
    lint {
        disable += setOf("ChromeOsAbiSupport", "TypographyDashes")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    testImplementation("junit:junit:4.13.2")
}
