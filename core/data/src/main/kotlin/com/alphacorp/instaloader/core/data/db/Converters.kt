package com.alphacorp.instaloader.core.data.db

import androidx.room.TypeConverter
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineId
import kotlinx.serialization.json.Json

/** JSON used for values stored in the database. Unknown keys are ignored so old rows stay readable. */
internal val StorageJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Room converters for the model types stored as text. Enums other than [EngineId] use Room's
 * built-in conversion to their constant name.
 */
class Converters {
    @TypeConverter
    fun targetToJson(target: DownloadTarget): String =
        StorageJson.encodeToString(DownloadTarget.serializer(), target)

    @TypeConverter
    fun targetFromJson(json: String): DownloadTarget =
        StorageJson.decodeFromString(DownloadTarget.serializer(), json)

    @TypeConverter
    fun choicesToJson(choices: DownloadChoices): String =
        StorageJson.encodeToString(DownloadChoices.serializer(), choices)

    @TypeConverter
    fun choicesFromJson(json: String): DownloadChoices =
        StorageJson.decodeFromString(DownloadChoices.serializer(), json)

    @TypeConverter
    fun engineToWireName(engine: EngineId): String = engine.wireName

    @TypeConverter
    fun engineFromWireName(name: String): EngineId = EngineId.fromWireName(name)
}
