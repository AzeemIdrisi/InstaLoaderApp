package com.alphacorp.instaloader.core.data.db

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Compares the statements of each migration with the schemas Room exported, without a device. */
class MigrationTest {

    private fun tables(version: Int): Map<String, JsonObject> {
        val file = File("schemas/${InstaLoaderDatabase::class.java.name}/$version.json")
        return Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
            .getValue("entities").jsonArray.map { it.jsonObject }
            .associateBy { it.getValue("tableName").jsonPrimitive.content }
    }

    private fun columns(table: JsonObject): Set<String> = table.getValue("fields").jsonArray.map { field ->
        val column = field.jsonObject
        listOf("columnName", "affinity", "notNull", "defaultValue")
            .joinToString(" ") { column[it]?.jsonPrimitive?.content.orEmpty() }
    }.toSet()

    @Test
    fun `migration 1 to 2 adds exactly the new columns`() {
        val before = tables(1)
        val after = tables(2)
        val added = MIGRATION_1_2.map { statement ->
            val match = Regex("ALTER TABLE `jobs` ADD COLUMN `(\\w+)` INTEGER NOT NULL DEFAULT 0").matchEntire(statement)!!
            "${match.groupValues[1]} INTEGER true 0"
        }.toSet()

        assertEquals(columns(after.getValue("jobs")), columns(before.getValue("jobs")) + added)
        assertEquals(before.keys, after.keys)
        for (table in before.keys - "jobs") assertEquals(before[table], after[table])
        assertEquals(before.getValue("jobs")["indices"], after.getValue("jobs")["indices"])
    }
}
