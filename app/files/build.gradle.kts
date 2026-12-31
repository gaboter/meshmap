plugins {
    id("meshmap.compose")
}

kotlin {
    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.activity)
            implementation(libs.androidx.core)
        }
        iosMain.dependencies {
            implementation(libs.okio)
        }
        iosTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
