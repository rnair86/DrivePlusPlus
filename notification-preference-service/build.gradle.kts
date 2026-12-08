plugins {
    id("dpp.quarkus-service")
}

dependencies {
    implementation(project(":dpp-commons"))
    implementation(project(":dpp-outbox"))
    testImplementation("io.mockk:mockk:1.14.11")
}
