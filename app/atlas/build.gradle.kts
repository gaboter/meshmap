plugins {
    id("meshmap.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    // Тестам в симуляторе. Приложению то же самое даёт project.yml.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { it.binaries.all { linkerOpts("-lsqlite3") } }

    sourceSets {
        commonMain.dependencies {
            api(projects.geo)
            api(projects.files)
            api(projects.net)
            implementation(projects.journal)
            implementation(projects.server)
            implementation(libs.serialization.json)
        }
        // Архивы и XML на Android и Windows читаются одинаково.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        androidMain.dependencies {
            implementation(libs.okhttp)
            implementation(libs.coroutines.android)
        }
        iosMain.dependencies {
            // База с плитками. На Android она уже есть в системе.
            implementation(libs.sqlite.framework)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            // Рисование картинок на компьютере.
            implementation(compose.desktop.currentOs)
        }
    }
}
