plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.journal)
            implementation(libs.serialization.json)
        }
        // Сеть и файлы на Android и Windows одинаковы.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
            target.dependencies { implementation(libs.okhttp) }
        }
        androidMain.dependencies {
            implementation(libs.androidx.core)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
