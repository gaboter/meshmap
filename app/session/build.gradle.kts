plugins {
    id("meshmap.shared")
}

kotlin {
    androidLibrary {
        androidResources.enable = true
    }
    sourceSets {
        commonMain.dependencies {
            api(projects.engine)
            api(projects.server)
            api(projects.bluetooth)
            api(projects.location)
        }
        androidMain.dependencies {
            implementation(projects.geo)
            implementation(libs.androidx.core)
            implementation(libs.coroutines.android)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
