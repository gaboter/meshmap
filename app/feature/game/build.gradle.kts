plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.map)
        implementation(projects.atlas)
        implementation(projects.markers)
        implementation(libs.compose.backhandler)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.kotlin.test)
    }
    sourceSets.jvmTest.dependencies {
        // Чтобы нажимать на настоящем экране.
        implementation(compose.desktop.currentOs)
    }
}
