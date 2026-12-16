package org.rnair.driveplusplus.appointmentservice.application.usecase

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path

fun assertNoFrameworkAnnotations(vararg useCases: Class<*>) {
    val annotations =
        useCases.flatMap { useCase ->
            val members = useCase.declaredConstructors.toList() + useCase.declaredMethods
            val onMembers = members.flatMap { it.declaredAnnotations.toList() + it.parameterAnnotations.flatten() }
            (useCase.declaredAnnotations.toList() + onMembers)
                .map { "${useCase.simpleName} @${it.annotationClass.java.name}" }
        }
    val framework =
        annotations.filter {
            listOf(" @jakarta.", " @io.quarkus.", " @org.eclipse.microprofile.").any(it::contains)
        }
    assertEquals(emptyList<String>(), framework)
}

fun assertCoreAndApplicationSourcesHaveNoFrameworkImports() {
    val forbidden = Regex("""\b(jakarta|io\.quarkus|org\.eclipse\.microprofile|io\.smallrye)\.""")
    val offending =
        listOf("core", "application").flatMap { layer ->
            val files =
                Files.walk(Path.of("src/main/kotlin/org/rnair/driveplusplus/appointmentservice", layer)).use { paths ->
                    paths.filter { it.toString().endsWith(".kt") }.toList()
                }
            assertTrue(files.isNotEmpty(), "no Kotlin sources found in $layer")
            files.flatMap { file ->
                Files.readAllLines(file).filter(forbidden::containsMatchIn).map { "$file: $it" }
            }
        }
    assertTrue(offending.isEmpty(), "framework references found: $offending")
}
