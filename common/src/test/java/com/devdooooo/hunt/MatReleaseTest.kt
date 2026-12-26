package com.devdooooo.hunt

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MatReleaseTest {
    private val slice = Regex("""\bMat\s*\(\s*[\w가-힣]+\s*,\s*(?:org\.opencv\.core\.)?Rect\s*\(|\.submat\s*\(""")

    @Test fun `Mat 조각은 만든 줄에서 놓는다`() {
        val root = File("..").canonicalFile
        val errors = ArrayList<String>()
        for (module in listOf("common", "turnhunt", "elfats")) {
            val dir = File(root, "$module/src/main/java")
            assertTrue("소스 폴더 없음: $dir", dir.isDirectory)
            val files = dir.walkTopDown()
                .filter { it.isFile && it.extension in setOf("kt", "java") }
                .toList()
            assertTrue("소스 파일 없음: $dir", files.isNotEmpty())
            for (file in files) {
                val original = file.readText()
                val lines = original.lines()
                withoutComments(original).lineSequence().forEachIndexed { index, line ->
                    val matches = slice.findAll(line).toList()
                    for ((i, match) in matches.withIndex()) {
                        val end = matches.getOrNull(i + 1)?.range?.first ?: line.length
                        if (!line.substring(match.range.first, end).contains(".releasing")) {
                            errors += "${file.relativeTo(root)}:${index + 1}: ${lines[index].trim()}"
                        }
                    }
                }
            }
        }
        assertTrue("release 누락:\n${errors.joinToString("\n")}", errors.isEmpty())
    }

    private fun withoutComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        var depth = 0
        var quote = ""
        var lineComment = false
        while (i < src.length) {
            val c = src[i]
            when {
                c == '\n' || c == '\r' -> {
                    out.append(c)
                    lineComment = false
                    i++
                }
                lineComment -> i++
                depth > 0 -> {
                    when {
                        src.startsWith("/*", i) -> { depth++; i += 2 }
                        src.startsWith("*/", i) -> { depth--; i += 2 }
                        else -> i++
                    }
                }
                quote.isNotEmpty() -> {
                    when {
                        src.startsWith(quote, i) -> { i += quote.length; quote = "" }
                        quote.length == 1 && c == '\\' && i + 1 < src.length -> i += 2
                        else -> i++
                    }
                }
                src.startsWith("//", i) -> { lineComment = true; i += 2 }
                src.startsWith("/*", i) -> { out.append(' '); depth++; i += 2 }
                src.startsWith("\"\"\"", i) -> { quote = "\"\"\""; i += 3 }
                c == '"' || c == '\'' -> { quote = c.toString(); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}
