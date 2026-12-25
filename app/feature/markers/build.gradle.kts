plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.files)
        implementation(projects.markers)
    }
    sourceSets.jvmTest.dependencies {
        implementation(libs.kotlin.test)
        // Чтобы проверять перетаскивание на настоящем экране.
        implementation(compose.desktop.currentOs)
    }
}
