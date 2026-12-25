// Модуль с общим кодом. Всё, что лежит в commonMain, потом заработает и на iPhone.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    androidLibrary {
        namespace = moduleNamespace
        compileSdk = libs.int("compile-sdk")
        minSdk = libs.int("min-sdk")
    }
    // Windows: только для отладки экранов, см. модуль :preview.
    jvm()
    jvmToolchain(17)
    explicitApiWarning()

    sourceSets.commonMain.dependencies {
        implementation(libs.library("coroutines-core"))
    }
}
