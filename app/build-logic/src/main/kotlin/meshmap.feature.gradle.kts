// Набор экранов. Экраны знают только интерфейсы, а не Bluetooth или GPS.
plugins {
    id("meshmap.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(project(":design"))
        implementation(project(":engine"))
        implementation(project(":preferences"))
        implementation(project(":session"))
        implementation(libs.library("lifecycle-viewmodel"))
        implementation(libs.library("navigation"))
        implementation(libs.library("koin-core"))
        implementation(libs.library("koin-compose"))
    }
}
