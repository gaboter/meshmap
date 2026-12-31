plugins {
    id("meshmap.compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(projects.design)
            implementation(projects.files)
        }
        // zxing написан на Java, поэтому код с ним общий для Android и Windows.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure {
                kotlin.srcDir("src/zxing/kotlin")
                dependencies { implementation(libs.zxing) }
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity)
            implementation(libs.camera.core)
            implementation(libs.camera.lifecycle)
            implementation(libs.camera.view)
        }
    }
}
