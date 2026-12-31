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
        // Шифрование и дорога мимо VPN на Android и Windows одинаковы.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/java/kotlin") }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}
