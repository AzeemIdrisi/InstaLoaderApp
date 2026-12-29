package com.alphacorp.instaloader.core.python

import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.ErrorCode
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonProtocolTest {

    @Test
    fun `request contains every key Python reads`() {
        val request = DownloadRequest(
            jobId = 7,
            target = DownloadTarget.Story("natgeo"),
            choices = DownloadChoices(limit = null),
            options = DownloadOptions(),
            outputDir = "/data/job",
            tempDir = "/private",
        )
        val json = PythonJson.parseToJsonElement(
            PythonJson.encodeToString(DownloadRequest.serializer(), request),
        ).jsonObject

        assertEquals(
            setOf("job_id", "target", "choices", "options", "output_dir", "temp_dir", "known_ids", "session"),
            json.keys,
        )
        assertEquals(JsonNull, json["session"])
        val target = json.getValue("target").jsonObject
        assertEquals("story", target.getValue("type").jsonPrimitive.content)
        assertEquals(JsonNull, target["storyId"])
        assertEquals(JsonNull, json.getValue("choices").jsonObject["limit"])
    }

    @Test
    fun `events from Python are decoded and unknown keys ignored`() {
        val event = PythonJson.decodeFromString(
            EngineEvent.serializer(),
            """{"type":"failed","code":"rate_limited","detail":"429","extra":1,
               "counts":{"saved":2,"skipped":0,"failed":1,"total":null}}""",
        )
        assertEquals(EngineEvent.Failed(ErrorCode.RATE_LIMITED, "429", Counts(saved = 2, failed = 1)), event)
    }

    @Test
    fun `only one terminal event passes`() {
        val seen = mutableListOf<EngineEvent>()
        val guard = TerminalGuard(seen::add)
        val counts = Counts(saved = 3)
        guard.send(EngineEvent.Progress(counts))
        guard.send(EngineEvent.Finished(counts))
        guard.send(EngineEvent.Failed(ErrorCode.UNKNOWN))
        guard.send(EngineEvent.Progress(Counts()))

        assertEquals(listOf(EngineEvent.Progress(counts), EngineEvent.Finished(counts)), seen)
        assertEquals(counts, guard.lastCounts)
    }

    @Test
    fun `session answers`() {
        assertEquals(
            SessionCheck.Valid("me", null),
            parseSessionCheck("""{"status":"valid","username":"me","avatar_url":null}"""),
        )
        assertEquals(SessionCheck.Invalid, parseSessionCheck("""{"status":"invalid"}"""))
        assertEquals(SessionCheck.Unknown, parseSessionCheck("""{"status":"unknown"}"""))
        assertTrue(parseSessionCheck("""{"status":"valid"}""") is SessionCheck.Unknown)
    }
}
