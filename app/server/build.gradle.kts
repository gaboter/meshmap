plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.engine)
            api(projects.journal)
            api(projects.net)
            implementation(libs.serialization.json)
        }
        // Сеть и шифрование на Android и Windows одинаковы.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
            target.dependencies { implementation(libs.okhttp) }
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
