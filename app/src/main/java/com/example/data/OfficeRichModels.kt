package com.example.data

import androidx.compose.runtime.Immutable
import java.util.Locale
import kotlin.math.abs

enum class DocAlignment {
    LEFT, CENTER, RIGHT, JUSTIFY
}

enum class DocListType {
    NONE, BULLET, NUMBERED
}

enum class SlideLayoutType {
    TITLE_AND_BODY,
    TITLE_COVER,
    TWO_COLUMNS
}

enum class SlideThemePreset(
    val id: String,
    val label: String,
    val accentHex: Long,
    val bgHex: Long,
    val titleHex: Long,
    val bodyHex: Long,
    val accentRgb: String,
    val bgRgb: String,
    val titleRgb: String,
    val bodyRgb: String
) {
    CORAL(
        id = "coral",
        label = "WPS Coral",
        accentHex = 0xFFD24726,
        bgHex = 0xFFFFFFFF,
        titleHex = 0xFF1A2322,
        bodyHex = 0xFF334140,
        accentRgb = "D24726",
        bgRgb = "FFFFFF",
        titleRgb = "1A2322",
        bodyRgb = "334140"
    ),
    NAVY(
        id = "navy",
        label = "Eksekutif Biru",
        accentHex = 0xFF1E4E8C,
        bgHex = 0xFFF7FAFF,
        titleHex = 0xFF0F2B4C,
        bodyHex = 0xFF283A52,
        accentRgb = "1E4E8C",
        bgRgb = "F7FAFF",
        titleRgb = "0F2B4C",
        bodyRgb = "283A52"
    ),
    EMERALD(
        id = "emerald",
        label = "Modern Hijau",
        accentHex = 0xFF1B7F5C,
        bgHex = 0xFFF5FBF8,
        titleHex = 0xFF0E3D2D,
        bodyHex = 0xFF2A4A3F,
        accentRgb = "1B7F5C",
        bgRgb = "F5FBF8",
        titleRgb = "0E3D2D",
        bodyRgb = "2A4A3F"
    ),
    OBSIDIAN(
        id = "obsidian",
        label = "Gelap Elegan",
        accentHex = 0xFFFFB74D,
        bgHex = 0xFF161B22,
        titleHex = 0xFFF0F6FC,
        bodyHex = 0xFFC9D1D9,
        accentRgb = "FFB74D",
        bgRgb = "161B22",
        titleRgb = "F0F6FC",
        bodyRgb = "C9D1D9"
    ),
    ROYAL(
        id = "royal",
        label = "Ungu Kreatif",
        accentHex = 0xFF6A1B9A,
        bgHex = 0xFFFAF6FD,
        titleHex = 0xFF311047,
        bodyHex = 0xFF473357,
        accentRgb = "6A1B9A",
        bgRgb = "FAF6FD",
        titleRgb = "311047",
        bodyRgb = "473357"
    );

    companion object {
        fun fromId(id: String?): SlideThemePreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CORAL
    }
}

@Immutable
data class DocParagraph(
    val id: Long,
    val text: String = "",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val fontSizeSp: Int = 14,
    val alignment: DocAlignment = DocAlignment.LEFT,
    val headingLevel: Int = 0, // 0 = Normal, 1 = H1, 2 = H2, 3 = H3
    val textColorHex: String? = null, // 6-char hex e.g. "1E6FFF"
    val highlightHex: String? = null, // 6-char hex e.g. "FFF59D"
    val listType: DocListType = DocListType.NONE,
    val isHorizontalRule: Boolean = false
) {
    val effectiveFontSizeSp: Int
        get() = when (headingLevel) {
            1 -> maxOf(fontSizeSp, 22)
            2 -> maxOf(fontSizeSp, 18)
            3 -> maxOf(fontSizeSp, 16)
            else -> fontSizeSp
        }
}

/**
 * Lightweight, safe Excel-compatible formula evaluator for WPS-style Spreadsheets.
 * Supports: SUM, AVERAGE/AVG, MIN, MAX, COUNT, ROUND, ABS, IF, cell refs (A1), ranges (A1:B5),
 * and arithmetic (+, -, *, /, parentheses).
 */
object SpreadsheetFormulaEngine {

    private val rangeRegex = Regex("([A-Za-z]+)(\\d+):([A-Za-z]+)(\\d+)")
    private val cellRefRegex = Regex("\\b([A-Za-z]{1,3})(\\d{1,4})\\b")

    fun evaluateDisplay(rawValue: String, rows: List<List<String>>, depth: Int = 0): String {
        val trimmed = rawValue.trim()
        if (!trimmed.startsWith("=")) return rawValue
        if (depth > 8) return "#REF!"
        val expr = trimmed.substring(1).trim()
        if (expr.isEmpty()) return ""

        return runCatching {
            val result = evalExpression(expr, rows, depth + 1)
            formatResult(result)
        }.getOrElse { "#ERR" }
    }

    fun evaluateNumeric(rawValue: String, rows: List<List<String>>, depth: Int = 0): Double? {
        val display = evaluateDisplay(rawValue, rows, depth)
        return display.replace(",", "").toDoubleOrNull()
    }

    private fun evalExpression(expr: String, rows: List<List<String>>, depth: Int): Any {
        val upper = expr.uppercase(Locale.ROOT)

        // Handle IF(cond, trueVal, falseVal)
        if (upper.startsWith("IF(") && expr.endsWith(")")) {
            val inner = expr.substring(3, expr.length - 1)
            val parts = splitTopLevelArgs(inner)
            if (parts.size >= 2) {
                val cond = evalCondition(parts[0], rows, depth)
                val branch = if (cond) parts[1] else parts.getOrElse(2) { "FALSE" }
                val bTrim = branch.trim()
                return if (bTrim.startsWith("\"") && bTrim.endsWith("\"") && bTrim.length >= 2) {
                    bTrim.substring(1, bTrim.length - 1)
                } else {
                    evalExpression(bTrim, rows, depth)
                }
            }
        }

        // Replace aggregate function calls first: SUM(...), AVERAGE(...), AVG(...), MIN(...), MAX(...), COUNT(...), ABS(...), ROUND(...)
        var expanded = expr
        val fnRegex = Regex("(?i)(SUM|AVERAGE|AVG|MIN|MAX|COUNT|ABS|ROUND)\\(([^()]+)\\)")
        var guard = 0
        while (guard++ < 16) {
            val match = fnRegex.find(expanded) ?: break
            val fnName = match.groupValues[1].uppercase(Locale.ROOT)
            val argBody = match.groupValues[2]
            val value = evalFunction(fnName, argBody, rows, depth)
            expanded = expanded.replaceRange(match.range, value.toString())
        }

        // Substitute single cell references (e.g., A1 -> numeric value or 0)
        val substituted = cellRefRegex.replace(expanded) { m ->
            val col = colLettersToIndex(m.groupValues[1])
            val row = (m.groupValues[2].toIntOrNull() ?: 1) - 1
            val cellRaw = rows.getOrNull(row)?.getOrNull(col).orEmpty()
            val num = evaluateNumeric(cellRaw, rows, depth) ?: 0.0
            num.toString()
        }

        return evalArithmetic(substituted)
    }

    private fun evalFunction(name: String, argBody: String, rows: List<List<String>>, depth: Int): Double {
        val args = splitTopLevelArgs(argBody)
        if (name == "ABS") {
            val v = (evalExpression(args.firstOrNull().orEmpty(), rows, depth) as? Number)?.toDouble() ?: 0.0
            return abs(v)
        }
        if (name == "ROUND") {
            val v = (evalExpression(args.firstOrNull().orEmpty(), rows, depth) as? Number)?.toDouble() ?: 0.0
            val digits = args.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
            val factor = Math.pow(10.0, digits.toDouble())
            return kotlin.math.round(v * factor) / factor
        }

        val values = mutableListOf<Double>()
        for (arg in args) {
            val t = arg.trim()
            val rangeMatch = rangeRegex.matchEntire(t)
            if (rangeMatch != null) {
                val c1 = colLettersToIndex(rangeMatch.groupValues[1])
                val r1 = (rangeMatch.groupValues[2].toIntOrNull() ?: 1) - 1
                val c2 = colLettersToIndex(rangeMatch.groupValues[3])
                val r2 = (rangeMatch.groupValues[4].toIntOrNull() ?: 1) - 1
                val rMin = minOf(r1, r2).coerceAtLeast(0)
                val rMax = maxOf(r1, r2).coerceAtMost(rows.lastIndex)
                val cMin = minOf(c1, c2).coerceAtLeast(0)
                val cMax = maxOf(c1, c2)
                for (r in rMin..rMax) {
                    val row = rows.getOrNull(r) ?: continue
                    for (c in cMin..minOf(cMax, row.lastIndex)) {
                        val raw = row[c]
                        if (raw.isNotBlank()) {
                            evaluateNumeric(raw, rows, depth)?.let { values.add(it) }
                        }
                    }
                }
            } else {
                val singleRef = cellRefRegex.matchEntire(t)
                if (singleRef != null) {
                    val col = colLettersToIndex(singleRef.groupValues[1])
                    val row = (singleRef.groupValues[2].toIntOrNull() ?: 1) - 1
                    val raw = rows.getOrNull(row)?.getOrNull(col).orEmpty()
                    if (raw.isNotBlank()) {
                        evaluateNumeric(raw, rows, depth)?.let { values.add(it) }
                    }
                } else {
                    val v = (evalExpression(t, rows, depth) as? Number)?.toDouble()
                    if (v != null) values.add(v)
                }
            }
        }

        return when (name) {
            "SUM" -> values.sum()
            "AVERAGE", "AVG" -> if (values.isEmpty()) 0.0 else values.average()
            "MIN" -> values.minOrNull() ?: 0.0
            "MAX" -> values.maxOrNull() ?: 0.0
            "COUNT" -> values.size.toDouble()
            else -> 0.0
        }
    }

    private fun evalCondition(cond: String, rows: List<List<String>>, depth: Int): Boolean {
        val ops = listOf(">=", "<=", "!=", "<>", ">", "<", "=")
        for (op in ops) {
            val idx = cond.indexOf(op)
            if (idx > 0) {
                val left = (evalExpression(cond.substring(0, idx).trim(), rows, depth) as? Number)?.toDouble() ?: 0.0
                val right = (evalExpression(cond.substring(idx + op.length).trim(), rows, depth) as? Number)?.toDouble() ?: 0.0
                return when (op) {
                    ">=" -> left >= right
                    "<=" -> left <= right
                    "!=", "<>" -> left != right
                    ">" -> left > right
                    "<" -> left < right
                    "=" -> left == right
                    else -> false
                }
            }
        }
        return false
    }

    private fun splitTopLevelArgs(input: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var paren = 0
        var inQuote = false
        for (ch in input) {
            when {
                ch == '"' -> {
                    inQuote = !inQuote
                    cur.append(ch)
                }
                !inQuote && ch == '(' -> {
                    paren++
                    cur.append(ch)
                }
                !inQuote && ch == ')' -> {
                    paren--
                    cur.append(ch)
                }
                !inQuote && paren == 0 && (ch == ',' || ch == ';') -> {
                    out.add(cur.toString().trim())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toString().trim())
        return out
    }

    private fun colLettersToIndex(letters: String): Int {
        var col = 0
        for (ch in letters.uppercase(Locale.ROOT)) {
            if (ch in 'A'..'Z') col = col * 26 + (ch - 'A' + 1)
        }
        return (col - 1).coerceAtLeast(0)
    }

    // Simple recursive-descent arithmetic parser: +, -, *, /, unary -, parentheses
    private class ArithmeticParser(private val s: String) {
        private var pos = 0

        fun parseExpr(): Double {
            var x = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += parseTerm() }
                    '-' -> { pos++; x -= parseTerm() }
                    else -> break
                }
            }
            return x
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parseFactor() }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        if (d == 0.0) error("DIV/0")
                        x /= d
                    }
                    else -> break
                }
            }
            return x
        }

        private fun parseFactor(): Double {
            if (pos < s.length && s[pos] == '+') { pos++; return parseFactor() }
            if (pos < s.length && s[pos] == '-') { pos++; return -parseFactor() }
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = parseExpr()
                if (pos < s.length && s[pos] == ')') pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) error("Invalid token")
            return s.substring(start, pos).toDouble()
        }
    }

    private fun evalArithmetic(input: String): Double {
        return ArithmeticParser(input.replace(" ", "")).parseExpr()
    }

    private fun formatResult(value: Any): String {
        if (value is String) return value
        val d = (value as? Number)?.toDouble() ?: return value.toString()
        if (d.isNaN() || d.isInfinite()) return "#NUM!"
        return if (d == d.toLong().toDouble()) {
            d.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')
        }
    }
}
