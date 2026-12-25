plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.qr)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.kotlin.test)
    }
}
