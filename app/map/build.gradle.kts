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
    }
}

val prepareMapStyle = tasks.register<PrepareMapStyle>("prepareMapStyle") {
    description = "Готовит стиль карты для приложения"
    source = layout.settingsDirectory.dir("../map/dist")
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(prepareMapStyle, PrepareMapStyle::output)
}

compose.resources {
    packageOfResClass = "app.meshmap.map.resources"
}

tasks.register("prepareIosMap")
