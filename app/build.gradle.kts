plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.malisah.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.malisah.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "2.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        ndk {
            // Neredeyse bütün telefonlar bu iki işlemci türünden birini kullanır
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // Xray çekirdeğinin sadece ülke/IP veritabanı gerekiyor; site listesini APK'ya koyma
    androidResources {
        ignoreAssetsPattern = "!geosite.dat:!geoip-only-cn-private.dat:!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    signingConfigs {
        create("kisisel") {
            storeFile = rootProject.file("keystore/vpn.jks")
            storePassword = "vpnsifre123"
            keyAlias = "vpn"
            keyPassword = "vpnsifre123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("kisisel")
        }
        debug {
            signingConfig = signingConfigs.getByName("kisisel")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.wireguard.android:tunnel:1.0.20230706")
    // Xray çekirdeği (VLESS + REALITY) — CI tarafından indirilir, bkz. .github/workflows/build.yml
    implementation(files("libs/libv2ray.aar"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
}
