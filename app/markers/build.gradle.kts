plugins {
    id("meshmap.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.engine)
            implementation(projects.design)
            api(projects.files)
            implementation(libs.serialization.json)
        }
        // Файлы на Android и Windows читаются одинаково.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            // Рисование картинок на компьютере.
            implementation(compose.desktop.currentOs)
        }
    }
}
