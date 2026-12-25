plugins {
    id("meshmap.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.geo)
            api(projects.files)
            implementation(projects.journal)
            implementation(libs.serialization.json)
        }
        // Файлы, архивы и XML на Android и Windows читаются одинаково.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
            target.dependencies { implementation(projects.server) }
        }
        androidMain.dependencies {
            implementation(libs.okhttp)
            implementation(libs.coroutines.android)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            // Рисование картинок на компьютере.
            implementation(compose.desktop.currentOs)
        }
    }
}
