plugins {
    id("dpp.kotlin-library")
}

val quarkusPlatformGroupId: String = project.property("quarkusPlatformGroupId") as String
val quarkusPlatformArtifactId: String = project.property("quarkusPlatformArtifactId") as String
val quarkusPlatformVersion: String = project.property("quarkusPlatformVersion") as String

dependencies {
    testImplementation(enforcedPlatform("$quarkusPlatformGroupId:$quarkusPlatformArtifactId:$quarkusPlatformVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(libs.jackson.module.kotlin)
}

tasks.test {
    enabled = false
}

tasks.register<Test>("e2eTest") {
    description = "Cross-service smoke tests against a running local stack."
    group = "verification"
    testClassesDirs =
        sourceSets
            .named("test")
            .get()
            .output.classesDirs
    classpath = sourceSets.named("test").get().runtimeClasspath
    useJUnitPlatform()
    doNotTrackState("Tests depend on the running local stack")
    systemProperty("e2e.userUrl", e2eProperty("e2e.userUrl", "http://localhost:11080"))
    systemProperty("e2e.courseUrl", e2eProperty("e2e.courseUrl", "http://localhost:11081"))
    systemProperty("e2e.paymentUrl", e2eProperty("e2e.paymentUrl", "http://localhost:11084"))
    systemProperty("e2e.notificationUrl", e2eProperty("e2e.notificationUrl", "http://localhost:11086"))
    systemProperty("e2e.adminEmail", e2eProperty("e2e.adminEmail", ""))
    systemProperty("e2e.adminPassword", e2eProperty("e2e.adminPassword", ""))
}

fun e2eProperty(
    name: String,
    default: String,
): String = (findProperty(name) as String?) ?: default
