plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.filemanager"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.filemanager"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "0.21.0"
    }

    // Assinatura do APK de release: só existe quando o workflow fornece a chave (veja o README)
    val releaseKeystore: String? = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Sem encolher o código: as bibliotecas de rede e de compactação usam reflexão e
            // quebrariam com o R8. O APK fica maior, mas funciona igual ao de teste.
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        compose = true
    }
    packaging {
        jniLibs {
            // O chdman (libchdman.so) é um programa, não uma biblioteca: precisa ser extraído e não
            // pode ser "limpo" para rodar no aparelho
            useLegacyPackaging = true
            keepDebugSymbols += "**/libchdman.so"
        }
        resources {
            // Arquivos de licença repetidos entre as bibliotecas
            excludes += listOf(
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/DEPENDENCIES",
                "/META-INF/INDEX.LIST",
                "/META-INF/versions/**",
                "/META-INF/*.SF",
                "/META-INF/*.DSA",
                "/META-INF/*.RSA",
                "/META-INF/*.EC"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Formatos de compactação: 7z/TAR/GZ/BZ2/XZ (commons-compress + xz) e RAR (junrar)
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
    implementation("com.github.junrar:junrar:7.5.5")
    // ZIP com senha (ZipCrypto/AES) e em volumes
    implementation("net.lingala.zip4j:zip4j:2.11.5")
    // Rede: FTP/FTPS, SFTP, SMB e WebDAV
    implementation("commons-net:commons-net:3.11.1")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // QR code do link local
    implementation("com.google.zxing:core:3.5.3")
    // Assinatura de APK
    implementation("com.android.tools.build:apksig:8.7.3")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
