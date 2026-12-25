// Модуль, который работает с железом Android напрямую.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = moduleNamespace
    compileSdk = libs.int("compile-sdk")
    defaultConfig.minSdk = libs.int("min-sdk")
}

kotlin.jvmToolchain(17)

dependencies {
    implementation(libs.library("coroutines-android"))
    implementation(libs.library("androidx-core"))
}
