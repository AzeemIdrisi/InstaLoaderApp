package com.alphacorp.instaloader.feature.settings

import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.EngineId

/** Settings that not every engine honours. */
enum class EngineOption { PHOTOS, CAPTIONS, COMMENTS, LOCATION, POST_DETAILS, FILTERS }

/** Options an engine ignores are shown disabled, so nobody wonders why a switch has no effect. */
fun EngineId.honours(option: EngineOption): Boolean = when (this) {
    EngineId.INSTALOADER -> true
    EngineId.GALLERY_DL -> option == EngineOption.PHOTOS
    EngineId.YT_DLP -> option == EngineOption.CAPTIONS || option == EngineOption.POST_DETAILS
}

enum class FileNamePreset(val template: String) {
    DATE_TIME(DownloadOptions.FILE_DATE_TIME),
    ACCOUNT_DATE(DownloadOptions.FILE_ACCOUNT_DATE),
}

/** The preset a template matches, or null when it was edited by hand. */
fun fileNamePreset(template: String): FileNamePreset? =
    FileNamePreset.entries.firstOrNull { it.template == template }

/** Placeholders every engine understands. */
private val FILE_FIELDS = setOf("date_utc", "owner_username", "shortcode")
private val FOLDER_FIELDS = setOf("target")
private val PLACEHOLDER = Regex("""\{([^{}]*)\}""")

sealed interface TemplateProblem {
    data class UnknownField(val field: String) : TemplateProblem
    data object BadCharacters : TemplateProblem
    data object NotUnique : TemplateProblem
}

fun checkFileTemplate(template: String): TemplateProblem? {
    checkFields(template, FILE_FIELDS)?.let { return it }
    // Without one of these every file would get the same name.
    if ("{date_utc}" !in template && "{shortcode}" !in template) return TemplateProblem.NotUnique
    return if ('/' in template) TemplateProblem.BadCharacters else null
}

fun checkFolderTemplate(template: String): TemplateProblem? {
    checkFields(template, FOLDER_FIELDS)?.let { return it }
    return if (template.split('/').any { it == ".." }) TemplateProblem.BadCharacters else null
}

private fun checkFields(template: String, known: Set<String>): TemplateProblem? {
    PLACEHOLDER.findAll(template).map { it.groupValues[1] }.firstOrNull { it !in known }
        ?.let { return TemplateProblem.UnknownField(it) }
    val rest = PLACEHOLDER.replace(template, "")
    return if (rest.any { it in "{}\\:*?\"<>|" }) TemplateProblem.BadCharacters else null
}

/** What a template turns into, shown live while editing. */
fun fileExample(template: String): String =
    template.replace("{date_utc}", "2026-12-27_10-32-05")
        .replace("{owner_username}", "natgeo")
        .replace("{shortcode}", "DAbc123xyz") + ".jpg"
