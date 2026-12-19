plugins {
    alias(libs.plugins.agp.app)
}

val verName: String by rootProject.extra
val verCode: Int by rootProject.extra

// APK 文件名带上模块名和版本，例如 TimelineUnlocker-v2.8-release.apk
base {
    archivesName.set("TimelineUnlocker-$verName")
}
val releaseStoreFile = providers.environmentVariable("RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }
val requireReleaseSigning = providers.environmentVariable("REQUIRE_RELEASE_SIGNING")
    .map(String::toBoolean)
    .orElse(false)
    .get()

if (requireReleaseSigning && !hasReleaseSigning) {
    error("Release signing is required but one or more RELEASE_* environment variables are missing")
}

android {
    namespace = "io.github.timeline_unlocker.xposed"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.timeline_unlocker.xposed"
        minSdk = 26
        targetSdk = 36
        versionCode = verCode
        versionName = verName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // 裁掉 Material / AndroidX 里没用到的代码和资源，release 包从约 5.5 MB 降到约 2 MB
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// SignatureDocsTest 读取 README 里的版本表，README 改动后测试必须重跑，不能被当成 up-to-date。
tasks.withType<Test>().configureEach {
    inputs.files(rootProject.file("README.md"), rootProject.file("README.en.md"))
        .withPropertyName("readmes")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    // 框架在运行时提供 API 类，不打包
    compileOnly(libs.libxposed.api)
    // 模块 app 侧的框架服务（Remote Preferences）。库本身是纯 Java，不需要 Kotlin 标准库。
    implementation(libs.libxposed.service) {
        exclude(group = "org.jetbrains.kotlin")
    }
    // 设置页 UI（Material 3）
    implementation(libs.material)
    testImplementation(libs.junit)
}
