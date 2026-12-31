plugins {
    id("meshmap.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    // Системная SQLite на iPhone собрана без расширений, и библиотека с ней не работает. Поэтому берём ту, что внутри ядра,
    // как и само приложение. Для тестов ядро надо собрать заранее, см. .github/workflows/ios.yml.
    val core = layout.settingsDirectory.dir("../core/target/aarch64-apple-ios-sim/release").asFile
    iosSimulatorArm64().binaries.all { linkerOpts("-L$core", "-lmeshmap") }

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
