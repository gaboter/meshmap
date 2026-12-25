plugins {
    id("meshmap.feature")
}

kotlin {
    sourceSets.commonMain.dependencies {
        implementation(projects.qr)
        implementation(projects.update)
    }
    sourceSets.jvmTest.dependencies {
        implementation(libs.kotlin.test)
        // Главный поток, без него модель экрана на компьютере не работает.
        implementation(libs.coroutines.swing)
    }
}
