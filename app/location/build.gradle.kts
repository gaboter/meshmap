plugins {
    id("meshmap.device")
}

dependencies {
    implementation(projects.geo)
    implementation(projects.journal)
    testImplementation(libs.kotlin.test)
}
