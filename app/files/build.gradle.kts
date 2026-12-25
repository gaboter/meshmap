plugins {
    id("meshmap.compose")
}

kotlin {
    sourceSets.androidMain.dependencies {
        implementation(libs.androidx.activity)
        implementation(libs.androidx.core)
    }
}
