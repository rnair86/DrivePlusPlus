package org.rnair.driveplusplus.courseservice.application.usecase

import org.junit.jupiter.api.Assertions.assertEquals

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
