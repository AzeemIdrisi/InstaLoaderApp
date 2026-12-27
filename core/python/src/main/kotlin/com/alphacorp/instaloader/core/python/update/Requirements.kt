package com.alphacorp.instaloader.core.python.update

/** The Python environment the app ships, as seen by PEP 508 environment markers. */
internal data class MarkerEnvironment(val values: Map<String, String>) {

    val pythonVersion: Pep440Version
        get() = Pep440Version.parse(values.getValue("python_full_version"))!!

    companion object {
        fun forPython(fullVersion: String): MarkerEnvironment {
            val majorMinor = fullVersion.split('.').take(2).joinToString(".")
            return MarkerEnvironment(
                mapOf(
                    "python_version" to majorMinor,
                    "python_full_version" to fullVersion,
                    "implementation_name" to "cpython",
                    "implementation_version" to fullVersion,
                    "platform_python_implementation" to "CPython",
                    "os_name" to "posix",
                    "sys_platform" to "android",
                    "platform_system" to "Android",
                    "platform_machine" to "aarch64",
                    "platform_release" to "",
                    "platform_version" to "",
                    // No extras are ever installed, so `extra == "x"` is always false.
                    "extra" to "",
                ),
            )
        }

        /** Must match the `version` in this module's chaquopy block. */
        val Bundled = forPython("3.15.0")
    }
}

internal data class Requirement(
    /** Normalised project name (PEP 503). */
    val name: String,
    val specifier: String,
    val marker: String?,
)

/** Reads `requires_dist` entries and decides which of them the app would have to provide. */
internal object Requirements {

    /** Packages shipped in the APK alongside the engines. Must match this module's pip block. */
    val BUNDLED: Map<String, String> = mapOf(
        "requests" to "2.34.2",
        "urllib3" to "2.8.1",
        "certifi" to "2026.11.20",
        "idna" to "3.22",
        "charset-normalizer" to "3.5.3",
    )

    private val ENTRY = Regex("""\s*([A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?)\s*(?:\[[^\]]*])?\s*(.*)""")
    private val EXTRA_MARKER = Regex("""\bextra\s*==""")

    fun normaliseName(name: String): String = name.lowercase().replace(Regex("[-_.]+"), "-")

    fun parse(entry: String): Requirement? {
        val requirementPart = entry.substringBefore(';')
        val marker = entry.substringAfter(';', "").trim().takeIf { it.isNotEmpty() }
        val match = ENTRY.matchEntire(requirementPart) ?: return null
        return Requirement(normaliseName(match.groupValues[1]), match.groupValues[2].trim(), marker)
    }

    /**
     * Names of the hard dependencies in [requiresDist] that [bundled] does not satisfy. Entries that
     * only apply to an extra or to another platform are ignored; entries that cannot be read are
     * reported as missing so that an update is never installed on a guess.
     */
    fun missing(
        requiresDist: List<String>,
        bundled: Map<String, String> = BUNDLED,
        environment: MarkerEnvironment = MarkerEnvironment.Bundled,
    ): List<String> = requiresDist.mapNotNull { entry ->
        val requirement = parse(entry) ?: return@mapNotNull entry.trim()
        if (!applies(requirement.marker, environment)) return@mapNotNull null
        val shipped = bundled[requirement.name]?.let { Pep440Version.parse(it) }
        // Older metadata writes the versions in parentheses: "requests (>=2.25)".
        val specifier = requirement.specifier.trim().removeSurrounding("(", ")")
        val satisfied = shipped != null && (specifier.isBlank() || SpecifierSet.allows(specifier, shipped))
        requirement.name.takeUnless { satisfied }
    }.distinct()

    fun applies(marker: String?, environment: MarkerEnvironment): Boolean {
        if (marker == null) return true
        return try {
            MarkerParser(marker, environment).evaluate()
        } catch (_: IllegalArgumentException) {
            !EXTRA_MARKER.containsMatchIn(marker)
        }
    }
}

/** Recursive-descent evaluator for PEP 508 markers: `a == "b" and (c < "d" or e in "f")`. */
private class MarkerParser(marker: String, private val environment: MarkerEnvironment) {

    private val tokens = tokenise(marker)
    private var position = 0

    fun evaluate(): Boolean {
        val result = or()
        require(position == tokens.size) { "unexpected text after marker" }
        return result
    }

    private fun or(): Boolean {
        var result = and()
        while (peekWord("or")) {
            position++
            // Both sides are always parsed so the position stays right; `||` on values only.
            val right = and()
            result = result || right
        }
        return result
    }

    private fun and(): Boolean {
        var result = atom()
        while (peekWord("and")) {
            position++
            val right = atom()
            result = result && right
        }
        return result
    }

    private fun atom(): Boolean {
        val token = next()
        if (token is Token.Symbol && token.text == "(") {
            val result = or()
            val close = next()
            require(close is Token.Symbol && close.text == ")") { "missing )" }
            return result
        }
        val left = operand(token)
        val operator = operator()
        val right = operand(next())
        return compare(left, operator, right)
    }

    private fun operator(): String {
        val token = next()
        if (token is Token.Symbol && token.text in OPERATORS) return token.text
        if (token is Token.Word && token.text == "in") return "in"
        if (token is Token.Word && token.text == "not" && peekWord("in")) {
            position++
            return "not in"
        }
        throw IllegalArgumentException("unknown operator")
    }

    private fun operand(token: Token): String = when (token) {
        is Token.Quoted -> token.text
        is Token.Word -> environment.values[token.text.replace('.', '_')]
            ?: throw IllegalArgumentException("unknown variable ${token.text}")
        is Token.Symbol -> throw IllegalArgumentException("unexpected ${token.text}")
    }

    private fun compare(left: String, operator: String, right: String): Boolean {
        when (operator) {
            "in" -> return left in right
            "not in" -> return left !in right
        }
        val leftVersion = Pep440Version.parse(left)
        val specifier = SpecifierSet.parse("$operator$right")
        if (leftVersion != null && specifier != null) return specifier.matches(leftVersion)
        return when (operator) {
            "==", "===" -> left == right
            "!=" -> left != right
            "<" -> left < right
            "<=" -> left <= right
            ">" -> left > right
            ">=" -> left >= right
            else -> throw IllegalArgumentException("operator $operator needs versions")
        }
    }

    private fun peekWord(word: String): Boolean =
        (tokens.getOrNull(position) as? Token.Word)?.text == word

    private fun next(): Token =
        tokens.getOrNull(position++) ?: throw IllegalArgumentException("marker ended early")

    private sealed interface Token {
        data class Quoted(val text: String) : Token
        data class Word(val text: String) : Token
        data class Symbol(val text: String) : Token
    }

    private companion object {
        val OPERATORS = setOf("==", "!=", "<", "<=", ">", ">=", "~=", "===")
        val TOKEN = Regex("""\s*(?:"([^"]*)"|'([^']*)'|([A-Za-z_][A-Za-z0-9_.]*)|(===|==|!=|<=|>=|~=|<|>|\(|\)))""")

        fun tokenise(marker: String): List<Token> {
            val tokens = mutableListOf<Token>()
            var index = 0
            val text = marker.trimEnd()
            while (index < text.length) {
                val match = TOKEN.matchAt(text, index) ?: throw IllegalArgumentException("bad marker")
                tokens += when {
                    match.groups[1] != null -> Token.Quoted(match.groupValues[1])
                    match.groups[2] != null -> Token.Quoted(match.groupValues[2])
                    match.groups[3] != null -> Token.Word(match.groupValues[3])
                    else -> Token.Symbol(match.groupValues[4])
                }
                index = match.range.last + 1
            }
            return tokens
        }
    }
}
