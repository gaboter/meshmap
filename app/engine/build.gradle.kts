plugins {
    id("meshmap.shared")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.serialization.json)
        }
        // Вызовы ядра одинаковы на Android и на Windows.
        listOf(androidMain, jvmMain).forEach { target ->
            target.configure { kotlin.srcDir("src/jni/kotlin") }
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

val buildCoreForTests = tasks.register<Exec>("buildCoreForTests") {
    description = "Собирает ядро на Rust под этот компьютер"
    workingDir = layout.settingsDirectory.dir("../core").asFile
    commandLine("cargo", "build", "-p", "meshmap-ffi")
}

tasks.withType<Test>().configureEach {
    dependsOn(buildCoreForTests)
    systemProperty("java.library.path", layout.settingsDirectory.dir("../core/target/debug").asFile.path)
}

val buildCore = tasks.register<CargoBuild>("buildCore") {
    description = "Собирает ядро на Rust"
    workspace = layout.settingsDirectory.dir("../core")
    sources.from(workspace.asFileTree.matching { exclude("target/**") })
    targets = mapOf(
        "arm64-v8a" to "aarch64-linux-android",
        "armeabi-v7a" to "armv7-linux-androideabi",
    )
    minSdk = libs.versions.min.sdk.get().toInt()
    ndk = androidComponents.sdkComponents.sdkDirectory.map { it.dir("ndk/${libs.versions.ndk.get()}") }
}

androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(buildCore, CargoBuild::output)
}
