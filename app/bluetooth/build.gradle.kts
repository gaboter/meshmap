plugins {
    id("meshmap.shared")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.journal)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core)
            implementation(libs.coroutines.android)
        }
    }
}
