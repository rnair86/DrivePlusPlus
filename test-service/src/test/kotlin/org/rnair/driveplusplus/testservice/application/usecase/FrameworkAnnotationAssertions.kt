package org.rnair.driveplusplus.testservice.application.usecase

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path

private val frameworkPackages =
    listOf(
        listOf("jakarta"),
        listOf("io", "quarkus"),
        listOf("org", "eclipse", "microprofile"),
        listOf("io", "smallrye"),
        listOf("org", "hibernate"),
    )

private data class Identifier(
    val text: String,
    val start: Int,
    val end: Int,
)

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

fun frameworkReferenceLines(source: String): List<String> {
    val stripped = stripCommentsAndLiterals(source)
    val lines = mutableListOf<String>()
    var index = 0
    while (index < stripped.length) {
        val token = identifierAt(stripped, index)
        if (token == null) {
            index++
            continue
        }
        val prefixEnd = frameworkPrefixEnd(stripped, token)
        if (prefixEnd == null) {
            index = token.end
            continue
        }
        lines += source.lineSequence().elementAt(lineIndexAt(stripped, token.start)).trim()
        index = prefixEnd
    }
    return lines.distinct()
}

private fun identifierAt(
    source: String,
    start: Int,
): Identifier? {
    if (start >= source.length) return null
    if (source[start] == '`') {
        val end = source.indexOf('`', start + 1)
        if (end < 0) return null
        val text = source.substring(start + 1, end)
        if (text.contains('\n') || text.contains('\r')) return null
        return Identifier(text, start, end + 1)
    }
    if (!source[start].isJavaIdentifierStart()) return null
    var end = start + 1
    while (end < source.length && source[end].isJavaIdentifierPart()) end++
    return Identifier(source.substring(start, end), start, end)
}

private fun frameworkPrefixEnd(
    source: String,
    first: Identifier,
): Int? {
    for (segments in frameworkPackages) {
        if (first.text != segments[0]) continue
        var position = first.end
        var matched = true
        for (segment in segments.drop(1)) {
            position = skipWhitespace(source, position)
            if (position >= source.length || source[position] != '.') {
                matched = false
                break
            }
            position = skipWhitespace(source, position + 1)
            val next = identifierAt(source, position)
            if (next == null || next.text != segment) {
                matched = false
                break
            }
            position = next.end
        }
        if (!matched) continue
        position = skipWhitespace(source, position)
        if (position < source.length && source[position] == '.') return position + 1
    }
    return null
}

private fun skipWhitespace(
    source: String,
    start: Int,
): Int {
    var index = start
    while (index < source.length && source[index].isWhitespace()) index++
    return index
}

private fun lineIndexAt(
    source: String,
    offset: Int,
): Int {
    var line = 0
    var index = 0
    while (index < offset && index < source.length) {
        when (source[index]) {
            '\r' -> {
                line++
                if (index + 1 < source.length && source[index + 1] == '\n') index++
            }

            '\n' -> {
                line++
            }
        }
        index++
    }
    return line
}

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
            source[i] == '`' -> {
                val end = source.indexOf('`', i + 1)
                val interior = if (end > i) source.substring(i + 1, end) else ""
                if (end > i && !interior.contains('\n') && !interior.contains('\r')) {
                    out.append(source, i, end + 1)
                    i = end + 1
                } else {
                    out.append(source[i++])
                }
            }

            source[i] == '\'' -> {
                i = consumeChar(source, i, out)
            }

            source.startsWith("//", i) -> {
                var end = i + 2
                while (end < source.length && source[end] != '\n' && source[end] != '\r') end++
                blank(out, source, i, end)
                i = end
            }

            source.startsWith("/*", i) -> {
                i = consumeBlock(source, i, out)
            }

            else -> {
                val opening = openingAt(source, i)
                if (opening != null) {
                    i = consumeString(source, opening, out)
                } else if (stopAtTemplateBrace && source[i] == '{') {
                    braceDepth++
                    out.append(source[i++])
                } else {
                    out.append(source[i++])
                }
            }
        }
    }
    return i
}

private data class StringOpening(
    val openStart: Int,
    val contentStart: Int,
    val triple: Boolean,
    val prefix: Int,
)

private fun openingAt(
    source: String,
    start: Int,
): StringOpening? {
    var quotes = start
    var dollars = 0
    if (source[start] == '$') {
        while (quotes < source.length && source[quotes] == '$') {
            dollars++
            quotes++
        }
        if (quotes >= source.length || source[quotes] != '"') return null
    } else if (source[start] != '"') {
        return null
    }
    val triple = source.startsWith("\"\"\"", quotes)
    val quoteLength = if (triple) 3 else 1
    return StringOpening(start, quotes + quoteLength, triple, if (dollars == 0) 1 else dollars)
}

private fun consumeString(
    source: String,
    opening: StringOpening,
    out: StringBuilder,
): Int {
    var i = opening.contentStart
    blank(out, source, opening.openStart, i)
    while (i < source.length) {
        if (!opening.triple && source[i] == '\\' && i + 1 < source.length) {
            blank(out, source, i, i + 2)
            i += 2
            continue
        }
        if (opening.triple && source[i] == '"') {
            var end = i
            while (end < source.length && source[end] == '"') end++
            if (end - i >= 3) {
                blank(out, source, i, end)
                return end
            }
            blank(out, source, i, end)
            i = end
            continue
        }
        if (!opening.triple && source[i] == '"') {
            blank(out, source, i, i + 1)
            return i + 1
        }
        if (source[i] == '$') {
            var end = i
            while (end < source.length && source[end] == '$') end++
            if (end - i >= opening.prefix && end < source.length && source[end] == '{') {
                blank(out, source, i, end + 1)
                i = scan(source, end + 1, out, stopAtTemplateBrace = true)
                if (i < source.length && source[i] == '}') {
                    blank(out, source, i, i + 1)
                    i++
                }
                continue
            }
            blank(out, source, i, end)
            i = end
            continue
        }
        out.append(if (source[i] == '\n' || source[i] == '\r') source[i] else ' ')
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
        out.append(if (source[i] == '\n' || source[i] == '\r') source[i] else ' ')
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
        out.append(if (source[index] == '\n' || source[index] == '\r') source[index] else ' ')
    }
}
