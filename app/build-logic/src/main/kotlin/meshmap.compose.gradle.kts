// Общий модуль с интерфейсом на Compose.
plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    androidLibrary {
        androidResources.enable = true
    }
    sourceSets.commonMain.dependencies {
        implementation(libs.library("compose-runtime"))
        implementation(libs.library("compose-foundation"))
        implementation(libs.library("compose-ui"))
        implementation(libs.library("lifecycle-runtime"))
    }
}
