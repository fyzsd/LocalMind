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
        versionCode = 15
        versionName = "0.5.3"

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
    testImplementation("junit:junit:4.13.2")
}
