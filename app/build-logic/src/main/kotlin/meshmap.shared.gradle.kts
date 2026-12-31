// Модуль с общим кодом. Всё, что лежит в commonMain, потом заработает и на iPhone.
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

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
    // Проверить код для iPhone можно и на Windows, а собрать приложение только на Mac.
    iosArm64()
    iosSimulatorArm64()
    jvmToolchain(17)
    explicitApiWarning()

    sourceSets.commonMain.dependencies {
        implementation(libs.library("coroutines-core"))
    }
}

// Если тест в симуляторе уронит весь процесс, причину видно только в его выводе.
tasks.withType<KotlinNativeTest>().configureEach { testLogging.showStandardStreams = true }
