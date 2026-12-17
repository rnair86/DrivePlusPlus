plugins {
    id("dpp.quarkus-service")
}

dependencies {
    implementation(project(":dpp-commons"))
    implementation(project(":dpp-outbox"))
    implementation("io.quarkus:quarkus-scheduler")
    testImplementation("io.mockk:mockk:1.14.11")
}

// The framework-import test reads these sources directly. An unused import does not
// change the class file, so the test task would stay UP-TO-DATE without this input.
tasks.test {
    inputs
        .files(
            fileTree("src/main/kotlin/org/rnair/driveplusplus/appointmentservice/core") { include("**/*.kt") },
            fileTree("src/main/kotlin/org/rnair/driveplusplus/appointmentservice/application") { include("**/*.kt") },
        ).withPropertyName("frameworkImportSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
