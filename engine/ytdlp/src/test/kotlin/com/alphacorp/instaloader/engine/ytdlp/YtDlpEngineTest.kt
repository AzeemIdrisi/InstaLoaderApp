package com.alphacorp.instaloader.engine.ytdlp

import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.TargetPreview
import com.alphacorp.instaloader.core.model.TargetType
import com.alphacorp.instaloader.core.python.PythonEngineRunner
import com.alphacorp.instaloader.core.python.SessionCheck
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpEngineTest {

    private val runner = FakeRunner()
    private val engine = YtDlpEngine(runner)

    @Test
    fun supportsOnlySingleItemsStoriesAndLinks() {
        val supported = TargetType.entries.filter(engine.capabilities::supports)
        assertEquals(listOf(TargetType.POST, TargetType.REEL, TargetType.STORY, TargetType.LINK), supported)
        assertFalse(engine.capabilities.photos)
    }

    @Test
    fun onlyStoriesNeedLogin() {
        assertTrue(engine.capabilities.needsLogin(TargetType.STORY))
        assertFalse(engine.capabilities.needsLogin(TargetType.REEL))
    }

    @Test
    fun runsTheYtDlpAdapter() = runTest {
        val request = DownloadRequest(
            jobId = 1,
            target = DownloadTarget.Reel("ABCDE"),
            choices = DownloadChoices(),
            options = DownloadOptions(),
            outputDir = "/tmp",
            tempDir = "/private",
        )
        assertEquals(listOf(EngineEvent.Finished(Counts(saved = 1))), engine.download(request).toList())
        assertEquals("1.0", engine.version()?.version)
        assertEquals(setOf(EngineId.YT_DLP), runner.engines.toSet())
    }

    @Test
    fun doesNotResolveUnsupportedTargets() = runTest {
        assertNull(engine.resolve(DownloadTarget.Profile("alice"), session = null))
        assertTrue(runner.engines.isEmpty())
        assertEquals(TargetType.POST, engine.resolve(DownloadTarget.Post("ABCDE"), session = null)?.type)
    }

    private class FakeRunner : PythonEngineRunner {
        val engines = mutableListOf<EngineId>()

        override fun run(engine: EngineId, request: DownloadRequest): Flow<EngineEvent> {
            engines += engine
            return flowOf(EngineEvent.Finished(Counts(saved = 1)))
        }

        override suspend fun resolve(engine: EngineId, target: DownloadTarget, session: Session?): TargetPreview {
            engines += engine
            return TargetPreview(target.type)
        }

        override suspend fun version(engine: EngineId): EngineVersion {
            engines += engine
            return EngineVersion("1.0", builtIn = true)
        }

        override suspend fun validateFilter(expression: String, story: Boolean): String? = null

        override suspend fun whoAmI(session: Session): SessionCheck = SessionCheck.Unknown
    }
}
