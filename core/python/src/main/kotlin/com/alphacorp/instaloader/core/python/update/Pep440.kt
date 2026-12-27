package com.alphacorp.instaloader.core.python.update

/**
 * A PEP 440 version, as far as engine releases need it: epoch, release segments, pre, post and dev
 * parts. Local parts ("+abc") are accepted and ignored.
 */
internal class Pep440Version private constructor(
    val epoch: Long,
    val release: List<Long>,
    private val pre: Pair<Int, Long>?,
    private val post: Long?,
    private val dev: Long?,
) : Comparable<Pep440Version> {

    val isPrerelease: Boolean get() = pre != null || dev != null

    /** Release segments without trailing zeros, so 1.0 and 1.0.0 are the same version. */
    private val trimmedRelease: List<Long> = release.dropLastWhile { it == 0L }

    // A dev release of a final version sorts before every pre-release of it.
    private val preRank: Int
        get() = when {
            pre != null -> pre.first
            post == null && dev != null -> Int.MIN_VALUE
            else -> Int.MAX_VALUE
        }

    override fun compareTo(other: Pep440Version): Int {
        epoch.compareTo(other.epoch).let { if (it != 0) return it }
        for (index in 0 until maxOf(trimmedRelease.size, other.trimmedRelease.size)) {
            val mine = trimmedRelease.getOrElse(index) { 0L }
            val theirs = other.trimmedRelease.getOrElse(index) { 0L }
            mine.compareTo(theirs).let { if (it != 0) return it }
        }
        preRank.compareTo(other.preRank).let { if (it != 0) return it }
        (pre?.second ?: 0L).compareTo(other.pre?.second ?: 0L).let { if (it != 0) return it }
        (post ?: -1L).compareTo(other.post ?: -1L).let { if (it != 0) return it }
        return (dev ?: Long.MAX_VALUE).compareTo(other.dev ?: Long.MAX_VALUE)
    }

    /** True when this version's release starts with [prefix], as in the `==1.2.*` specifier. */
    fun releaseStartsWith(prefixEpoch: Long, prefix: List<Long>): Boolean {
        if (epoch != prefixEpoch) return false
        return prefix.indices.all { release.getOrElse(it) { 0L } == prefix[it] }
    }

    override fun equals(other: Any?): Boolean = other is Pep440Version && compareTo(other) == 0

    override fun hashCode(): Int = listOf(epoch, trimmedRelease, pre, post, dev).hashCode()

    override fun toString(): String = buildString {
        if (epoch != 0L) append(epoch).append('!')
        append(release.joinToString("."))
        pre?.let { append(PRE_NAMES[it.first]).append(it.second) }
        post?.let { append(".post").append(it) }
        dev?.let { append(".dev").append(it) }
    }

    companion object {
        private val PRE_NAMES = listOf("a", "b", "rc")

        private val PATTERN = Regex(
            """v?(?:(\d+)!)?(\d+(?:\.\d+)*)""" +
                """(?:[-_.]?(alpha|beta|preview|pre|a|b|c|rc)[-_.]?(\d*))?""" +
                """(?:-(\d+)|[-_.]?(?:post|rev|r)[-_.]?(\d*))?""" +
                """(?:[-_.]?dev[-_.]?(\d*))?""" +
                """(?:\+[a-z0-9]+(?:[-_.][a-z0-9]+)*)?""",
            RegexOption.IGNORE_CASE,
        )

        fun parse(text: String): Pep440Version? {
            val match = PATTERN.matchEntire(text.trim()) ?: return null
            val groups = match.groups
            val epoch = groups[1]?.value?.let { it.toLongOrNull() ?: return null } ?: 0L
            val release = groups[2]!!.value.split('.').map { it.toLongOrNull() ?: return null }
            val pre = groups[3]?.value?.lowercase()?.let { name ->
                val rank = when (name) {
                    "a", "alpha" -> 0
                    "b", "beta" -> 1
                    else -> 2
                }
                rank to number(groups[4]?.value)
            }
            val isPost = groups[5] != null || groups[6] != null
            val post = if (isPost) number(groups[5]?.value ?: groups[6]?.value) else null
            val dev = groups[7]?.let { number(it.value) }
            return Pep440Version(epoch, release, pre, post, dev)
        }

        private fun number(text: String?): Long = text?.takeIf { it.isNotEmpty() }?.toLongOrNull() ?: 0L

        /** Compares two version strings; falls back to exact text when either is not PEP 440. */
        fun same(first: String, second: String): Boolean {
            val a = parse(first)
            val b = parse(second)
            return if (a != null && b != null) a == b else first.trim() == second.trim()
        }
    }
}

/** A comma-separated list of version clauses such as `>=3.9,<4` or `!=3.0.*`. */
internal class SpecifierSet private constructor(private val clauses: List<Clause>) {

    fun matches(version: Pep440Version): Boolean = clauses.all { it.matches(version) }

    private class Clause(
        private val operator: String,
        private val version: Pep440Version,
        private val wildcard: Boolean,
        private val text: String,
    ) {
        fun matches(candidate: Pep440Version): Boolean = when (operator) {
            "==" -> if (wildcard) candidate.releaseStartsWith(version.epoch, version.release) else candidate == version
            "!=" -> if (wildcard) !candidate.releaseStartsWith(version.epoch, version.release) else candidate != version
            ">=" -> candidate >= version
            "<=" -> candidate <= version
            ">" -> candidate > version
            "<" -> candidate < version
            "~=" -> candidate >= version &&
                candidate.releaseStartsWith(version.epoch, version.release.dropLast(1))
            "===" -> candidate.toString() == text
            else -> false
        }
    }

    companion object {
        private val CLAUSE = Regex("""(~=|===|==|!=|<=|>=|<|>)\s*(\S+)""")

        /** Null when any clause cannot be understood. A blank string matches every version. */
        fun parse(text: String?): SpecifierSet? {
            val trimmed = text?.trim().orEmpty().removeSurrounding("(", ")")
            if (trimmed.isEmpty()) return SpecifierSet(emptyList())
            val clauses = trimmed.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                val match = CLAUSE.matchEntire(part) ?: return null
                val operator = match.groupValues[1]
                var versionText = match.groupValues[2]
                val wildcard = versionText.endsWith(".*")
                if (wildcard) {
                    if (operator != "==" && operator != "!=") return null
                    versionText = versionText.removeSuffix(".*")
                }
                val version = Pep440Version.parse(versionText) ?: return null
                if (operator == "~=" && version.release.size < 2) return null
                Clause(operator, version, wildcard, versionText)
            }
            return SpecifierSet(clauses)
        }

        /** True only when [specifier] is understood and allows [version]. */
        fun allows(specifier: String?, version: Pep440Version): Boolean =
            parse(specifier)?.matches(version) ?: false
    }
}
