plugins {
    id("com.gradleup.shadow") version "8.3.5"
    id("qupath-conventions")
}

qupathExtension {
    name = "qupath-adv-tma"
    group = "io.github.aralcimcim"
    version = "0.1.0"
    description = "Review native TMA grids, inspect H&E tissue and correct missing core flags in QuPath"
    automaticModule = "qupath.ext.advtma"
}

dependencies {
    // Provided by the QuPath installation.
    compileOnly(libs.bundles.qupath)
    testImplementation(libs.bundles.qupath)
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.platform)
}

tasks.test {
    useJUnitPlatform()
}
