plugins {
    id("dpp.kotlin-library")
    id("org.jetbrains.kotlin.plugin.allopen")
}

// Kotlin classes are final by default. Normal-scoped beans, interceptor-bound methods and classes
// that tests subclass must be open, as in dpp.quarkus-service.
allOpen {
    annotation("jakarta.enterprise.context.ApplicationScoped")
}
