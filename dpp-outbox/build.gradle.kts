plugins {
    id("dpp.cdi-library")
}

val quarkusPlatformGroupId: String = project.property("quarkusPlatformGroupId") as String
val quarkusPlatformArtifactId: String = project.property("quarkusPlatformArtifactId") as String
val quarkusPlatformVersion: String = project.property("quarkusPlatformVersion") as String

dependencies {
    implementation(enforcedPlatform("$quarkusPlatformGroupId:$quarkusPlatformArtifactId:$quarkusPlatformVersion"))
    api(project(":dpp-commons"))
    implementation("io.quarkus:quarkus-arc")
    implementation("io.quarkus:quarkus-hibernate-orm")
    implementation("io.quarkus:quarkus-narayana-jta")
    implementation("io.quarkus:quarkus-jackson")
    implementation("io.quarkus:quarkus-messaging-rabbitmq")

    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
