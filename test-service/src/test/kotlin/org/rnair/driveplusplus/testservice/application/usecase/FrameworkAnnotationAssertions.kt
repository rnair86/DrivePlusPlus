package org.rnair.driveplusplus.testservice.application.usecase

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path

private val forbiddenFramework =
    Regex("""\b(jakarta|io\.quarkus|org\.eclipse\.microprofile|io\.smallrye|org\.hibernate)\.""")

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
            listOf(" @jakarta.", " @io.quarkus.", " @org.eclipse.microprofile.", " @org.hibernate.").any(it::contains)
        }
    assertEquals(emptyList<String>(), framework)
}

fun frameworkReferenceLines(source: String): List<String> =
    stripCommentsAndLiterals(source)
        .lineSequence()
        .map { it.trim() }
        .filter(forbiddenFramework::containsMatchIn)
        .toList()

fun assertCoreAndApplicationSourcesHaveNoFrameworkImports() {
    val offending =
        listOf("core", "application").flatMap { layer ->
            val files =
                Files.walk(Path.of("src/main/kotlin/org/rnair/driveplusplus/testservice", layer)).use { paths ->
                    paths.filter { it.toString().endsWith(".kt") }.toList()
                }
            assertTrue(files.isNotEmpty(), "no Kotlin sources found in $layer")
            files.flatMap { file ->
                frameworkReferenceLines(Files.readString(file)).map { "$file: $it" }
            }
        }
    assertTrue(offending.isEmpty(), "framework references found: $offending")
}

private fun stripCommentsAndLiterals(source: String): String {
    val out = StringBuilder(source.length)
    var i = 0
    while (i < source.length) {
        when {
            source.startsWith("\"\"\"", i) -> i = blankUntil(out, source, i, closingTripleQuote(source, i + 3))
            source[i] == '"' -> i = blankUntil(out, source, i, closingString(source, i + 1))
            source.startsWith("//", i) -> i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
            source.startsWith("/*", i) -> i = blankUntil(out, source, i, closingBlockComment(source, i + 2))
            else -> out.append(source[i++])
        }
    }
    return out.toString()
}

private fun closingTripleQuote(
    source: String,
    from: Int,
): Int {
    val end = source.indexOf("\"\"\"", from)
    return if (end < 0) source.length else end + 3
}

private fun closingString(
    source: String,
    from: Int,
): Int {
    var j = from
    while (j < source.length) {
        if (source[j] == '\\') {
            j += 2
            continue
        }
        if (source[j] == '"') return j + 1
        j++
    }
    return source.length
}

private fun closingBlockComment(
    source: String,
    from: Int,
): Int {
    val end = source.indexOf("*/", from)
    return if (end < 0) source.length else end + 2
}

private fun blankUntil(
    out: StringBuilder,
    source: String,
    start: Int,
    end: Int,
): Int {
    for (index in start until end) {
        out.append(if (source[index] == '\n') '\n' else ' ')
    }
    return end
}
