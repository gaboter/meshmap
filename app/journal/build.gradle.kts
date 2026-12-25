plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.serialization.json)
        }
        // Файлы на Android и Windows пишутся одинаково.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
