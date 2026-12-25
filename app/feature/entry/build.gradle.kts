plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.qr)
        implementation(libs.compose.resources)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.kotlin.test)
    }
}

compose.resources {
    packageOfResClass = "app.meshmap.feature.entry.resources"
}
