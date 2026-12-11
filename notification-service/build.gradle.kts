plugins {
    id("dpp.quarkus-service")
}

sourceSets.named("test") {
    resources.srcDir(rootProject.layout.projectDirectory.dir("contracts"))
}

dependencies {
    implementation(project(":dpp-commons"))
    testImplementation("io.mockk:mockk:1.14.11")
}
