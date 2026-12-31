plugins {
    id("meshmap.compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.design)
            api(projects.geo)
            api(projects.atlas)
            implementation(projects.files)
            implementation(libs.compose.resources)
            implementation(libs.compose.backhandler)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            // Та же версия, что у приложения: backhandler просит старую.
            implementation(libs.androidx.activity)
            implementation(libs.maplibre)
            implementation(libs.okhttp)
            implementation(libs.coroutines.android)
        }
        iosMain.dependencies {
            implementation(libs.serialization.json)
        }
    }
}

val prepareMapStyle = tasks.register<PrepareMapStyle>("prepareMapStyle") {
    description = "Готовит стиль карты для приложения"
    source = layout.settingsDirectory.dir("../map/dist")
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(prepareMapStyle, PrepareMapStyle::output)
}

// Для iPhone файлы забирает Xcode, адреса asset://map/… ведут в само приложение.
tasks.register<PrepareMapStyle>("prepareIosMap") {
    description = "Готовит стиль, значки и буквы карты для iPhone"
    source = layout.settingsDirectory.dir("../map/dist")
    glyphs = layout.projectDirectory.dir("src/androidMain/assets/map/glyphs")
    output = layout.settingsDirectory.dir("ios/Generated")
}

compose.resources {
    packageOfResClass = "app.meshmap.map.resources"
}

tasks.register("prepareIosMap")
