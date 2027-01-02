import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 签名信息从 local.properties 读取（该文件不入库，已在 .gitignore 中排除）。
// 需要的键：RELEASE_STORE_FILE / RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
val keystoreProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "dev.tinymcserver.app"
    compileSdk = 34

    signingConfigs {
        create("release") {
            storeFile = keystoreProps.getProperty("RELEASE_STORE_FILE")?.let { file(it) } ?: file("release.keystore")
            storePassword = keystoreProps.getProperty("RELEASE_STORE_PASSWORD") ?: ""
            keyAlias = keystoreProps.getProperty("RELEASE_KEY_ALIAS") ?: ""
            keyPassword = keystoreProps.getProperty("RELEASE_KEY_PASSWORD") ?: ""
        }
    }

    defaultConfig {
        // 元の TinyMCServer とも、以前の TinyMC Personal とも別のアプリとして入る。公開後は変えない（変えるとデータを引き継げない）
        applicationId = "io.github.beru10096067.anyonemc"
        minSdk = 26
        // 关键：Android 10+ 中 targetSdk>=29 的应用被禁止 exec 私有目录内的文件（W^X）。
        // JRE 必须从私有目录执行 java，因此保持 targetSdk=28 走兼容域（Termux 同款方案）。
        targetSdk = 28
        versionCode = 17
        versionName = "1.0.0-beta17"
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        release {
            // 使っていないコードと画像を外す。名前は変えないので、落ちたときの記録はそのまま読める
            isMinifyEnabled = true
            isShrinkResources = true
            // 没有配置密钥时退回调试签名，保证 clone 下来就能构建
            signingConfig = signingConfigs.getByName(
                if (keystoreProps.getProperty("RELEASE_STORE_FILE") != null) "release" else "debug"
            )
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }

    androidResources {
        noCompress += listOf("jar", "zip")
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
}

// 地形の計算と、計算の使い回しの部品はコミットしないので、作り忘れた APK を配らないようにする
tasks.matching { it.name == "assembleRelease" }.configureEach {
    val parts = listOf("libterrain.so", "terrain-probe", "terrain.jar", "phone-memo.jar").map { file("src/main/assets/agent/$it") }
    doFirst { check(parts.all { it.isFile }) { "先に NDK=… tools/terrain/build.sh と tools/phone-agent/memo/build.sh を実行してください" } }
}
