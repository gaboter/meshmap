plugins {
    id("meshmap.shared")
}

kotlin {
    androidLibrary {
        withHostTest {}
    }
    sourceSets {
        commonMain.dependencies {
            implementation(projects.geo)
            implementation(projects.journal)
            api(libs.okio)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core)
            implementation(libs.coroutines.android)
        }
        named("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
