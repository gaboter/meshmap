plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.meshmap.android"
    compileSdk = libs.versions.compile.sdk.get().toInt()

    defaultConfig {
        applicationId = "app.meshmap"
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.target.sdk.get().toInt()
        // Сборку постарше, чтобы проверить обновление, делают так: -PappVersionCode=1 -PappVersionName=0.1.0
        versionCode = providers.gradleProperty("appVersionCode").orNull?.toInt() ?: 10
        versionName = providers.gradleProperty("appVersionName").getOrElse("1.2.0")
        ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Этим ключом подписано всё, что уже стоит на телефонах. С другим ключом Android обновление не примет,
            // а после удаления приложения пропадут отряды, треки и карты. Файл ключа надо беречь.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin.jvmToolchain(17)

dependencies {
    implementation(projects.engine)
    implementation(projects.bluetooth)
    implementation(projects.location)
    implementation(projects.net)
    implementation(projects.server)
    implementation(projects.journal)
    implementation(projects.update)
    implementation(projects.session)
    implementation(projects.shell)
    implementation(projects.preferences)
    implementation(projects.design)
    implementation(projects.map)
    implementation(projects.files)
    implementation(projects.atlas)
    implementation(projects.markers)
    implementation(projects.feature.entry)
    implementation(projects.feature.game)
    implementation(projects.feature.maps)
    implementation(projects.feature.tracks)
    implementation(projects.feature.markers)
    implementation(projects.feature.settings)
    implementation(projects.feature.server)

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.navigation)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
}
