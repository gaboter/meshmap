plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets.commonMain.dependencies {
        api(libs.datastore)
        api(projects.engine)
        api(projects.geo)
        implementation(libs.serialization.json)
    }
    sourceSets.jvmTest.dependencies {
        implementation(libs.kotlin.test)
    }
}
