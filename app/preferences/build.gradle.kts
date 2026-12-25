plugins {
    id("meshmap.shared")
}

kotlin {
    sourceSets.commonMain.dependencies {
        api(libs.datastore)
        api(projects.geo)
    }
    sourceSets.jvmTest.dependencies {
        implementation(libs.kotlin.test)
    }
}
