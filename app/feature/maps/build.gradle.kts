plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.map)
        implementation(projects.atlas)
    }
    sourceSets.commonTest.dependencies {
        implementation(libs.kotlin.test)
    }
    sourceSets.jvmTest.dependencies {
        // Главный поток, без него модель экрана на компьютере не работает.
        implementation(libs.coroutines.swing)
    }
}
