plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:${libs.versions.junit5.get()}"))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}
