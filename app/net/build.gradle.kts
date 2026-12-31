plugins {
    id("meshmap.shared")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.okio)
        }
        // OkHttp на Android и Windows один и тот же.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
            target.dependencies { api(libs.okhttp) }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
