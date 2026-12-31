plugins {
    id("meshmap.feature")
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Meshmap"
            // Так ресурсы и сам код лежат прямо в приложении, и подписывать отдельно нечего.
            isStatic = true
            // Эти модули видит Swift.
            export(projects.engine)
            export(projects.atlas)
            export(projects.map)
            export(projects.server)
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation(projects.server)
            implementation(projects.update)
            implementation(projects.map)
            implementation(projects.files)
            implementation(projects.atlas)
            implementation(projects.markers)
            implementation(projects.feature.entry)
            implementation(projects.feature.game)
            implementation(projects.feature.maps)
            implementation(projects.feature.tracks)
            implementation(projects.feature.markers)
            implementation(projects.feature.settings)
            implementation(projects.feature.server)
            implementation(libs.compose.backhandler)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity)
        }
        iosMain.dependencies {
            api(projects.engine)
            api(projects.atlas)
            api(projects.map)
            api(projects.server)
            implementation(projects.net)
            implementation(projects.bluetooth)
            implementation(projects.location)
            implementation(projects.journal)
            implementation(projects.geo)
        }
    }
}
