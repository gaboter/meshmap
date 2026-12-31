plugins {
    id("meshmap.compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.resources)
            implementation(projects.engine)
            implementation(projects.server)
            api(projects.preferences)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core)
        }
        // Часы и календарь на Android и Windows одни и те же.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        iosTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            // Чтобы проверять жесты на настоящих окнах.
            implementation(compose.desktop.currentOs)
        }
    }
}

compose.resources {
    packageOfResClass = "app.meshmap.design.resources"
}
