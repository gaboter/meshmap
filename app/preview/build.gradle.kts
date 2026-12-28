plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    application
}

kotlin.jvmToolchain(17)

application.mainClass = "app.meshmap.preview.MainKt"

dependencies {
    implementation(projects.engine)
    implementation(projects.session)
    implementation(projects.preferences)
    implementation(projects.design)
    implementation(projects.map)
    implementation(projects.files)
    implementation(projects.atlas)
    implementation(projects.markers)
    implementation(projects.update)
    implementation(projects.feature.entry)
    implementation(projects.feature.game)
    implementation(projects.feature.maps)
    implementation(projects.feature.tracks)
    implementation(projects.feature.markers)
    implementation(projects.feature.settings)
    implementation(projects.feature.server)
    implementation(compose.desktop.currentOs)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.coroutines.swing)
    testImplementation(libs.kotlin.test)
}
