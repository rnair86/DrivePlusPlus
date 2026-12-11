plugins {
    id("dpp.quarkus-service")
}

dependencies {
    implementation(project(":dpp-commons"))
    // The broker test needs course-service use cases only; its outbox publisher would clash with ours.
    testImplementation(project(":course-service")) { exclude(module = "dpp-outbox") }
    testImplementation("io.mockk:mockk:1.14.11")
}
