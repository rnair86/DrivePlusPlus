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
    scan(source, 0, out, stopAtTemplateBrace = false)
    return out.toString()
}

private fun scan(
    source: String,
    start: Int,
    out: StringBuilder,
    stopAtTemplateBrace: Boolean,
): Int {
    var i = start
    var braceDepth = 0
    while (i < source.length) {
        if (stopAtTemplateBrace && source[i] == '}') {
            if (braceDepth == 0) return i
            braceDepth--
            out.append(source[i++])
            continue
        }
        when {
            source.startsWith("\"\"\"", i) -> {
                i = consumeString(source, i, triple = true, out)
            }

            source[i] == '"' -> {
                i = consumeString(source, i, triple = false, out)
            }

            source[i] == '\'' -> {
                i = consumeChar(source, i, out)
            }

            source.startsWith("//", i) -> {
                i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
            }

            source.startsWith("/*", i) -> {
                i = consumeBlock(source, i, out)
            }

            stopAtTemplateBrace && source[i] == '{' -> {
                braceDepth++
                out.append(source[i++])
            }

            else -> {
                out.append(source[i++])
            }
        }
    }
    return i
}

private fun consumeString(
    source: String,
    start: Int,
    triple: Boolean,
    out: StringBuilder,
): Int {
    val quote = if (triple) "\"\"\"" else "\""
    var i = start + quote.length
    blank(out, source, start, i)
    while (i < source.length) {
        if (!triple && source[i] == '\\' && i + 1 < source.length) {
            blank(out, source, i, i + 2)
            i += 2
            continue
        }
        if (source.startsWith(quote, i)) {
            blank(out, source, i, i + quote.length)
            return i + quote.length
        }
        if (source[i] == '$' && i + 1 < source.length && source[i + 1] == '{') {
            blank(out, source, i, i + 2)
            i = scan(source, i + 2, out, stopAtTemplateBrace = true)
            if (i < source.length && source[i] == '}') {
                blank(out, source, i, i + 1)
                i++
            }
            continue
        }
        out.append(if (source[i] == '\n') '\n' else ' ')
        i++
    }
    return i
}

private fun consumeChar(
    source: String,
    start: Int,
    out: StringBuilder,
): Int {
    var i = start + 1
    if (i < source.length && source[i] == '\\') {
        i++
        if (i < source.length && source[i] == 'u') {
            i = minOf(source.length, i + 5)
        } else if (i < source.length) {
            i++
        }
    } else if (i < source.length) {
        i++
    }
    if (i < source.length && source[i] == '\'') i++
    blank(out, source, start, i)
    return i
}

private fun consumeBlock(
    source: String,
    start: Int,
    out: StringBuilder,
): Int {
    var depth = 1
    var i = start + 2
    blank(out, source, start, i)
    while (i < source.length && depth > 0) {
        if (source.startsWith("/*", i)) {
            depth++
            blank(out, source, i, i + 2)
            i += 2
            continue
        }
        if (source.startsWith("*/", i)) {
            depth--
            blank(out, source, i, i + 2)
            i += 2
            continue
        }
        out.append(if (source[i] == '\n') '\n' else ' ')
        i++
    }
    return i
}

private fun blank(
    out: StringBuilder,
    source: String,
    start: Int,
    end: Int,
) {
    for (index in start until end) {
        out.append(if (source[index] == '\n') '\n' else ' ')
    }
}
