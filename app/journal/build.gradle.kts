plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.okio)
            implementation(libs.serialization.json)
        }
        // Падение на Android и Windows ловится одинаково.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
