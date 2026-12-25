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
        }
        androidMain.dependencies {
            implementation(projects.bluetooth)
            implementation(projects.location)
            implementation(projects.geo)
            implementation(libs.androidx.core)
            implementation(libs.coroutines.android)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
