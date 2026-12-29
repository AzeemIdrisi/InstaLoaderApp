package com.alphacorp.instaloader.engine.gallerydl

import com.alphacorp.instaloader.core.model.Counts
import com.alphacorp.instaloader.core.model.DownloadChoices
import com.alphacorp.instaloader.core.model.DownloadOptions
import com.alphacorp.instaloader.core.model.DownloadRequest
import com.alphacorp.instaloader.core.model.DownloadTarget
import com.alphacorp.instaloader.core.model.EngineEvent
import com.alphacorp.instaloader.core.model.EngineId
import com.alphacorp.instaloader.core.model.EngineVersion
import com.alphacorp.instaloader.core.model.ProfileSection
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
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDlEngineTest {

    private val runner = FakeRunner()
    private val engine = GalleryDlEngine(runner)

    @Test
    fun `every target and section needs a login`() {
        TargetType.entries.forEach { type ->
            assertTrue("$type", engine.capabilities.supports(type))
            assertTrue("$type", engine.capabilities.needsLogin(type))
        }
        assertEquals(ProfileSection.entries.toSet(), engine.capabilities.sections)
        assertEquals(ProfileSection.entries.toSet(), engine.capabilities.loginRequiredSections)
    }

    @Test
    fun `calls go to the gallery-dl engine`() = runTest {
        val target = DownloadTarget.Profile("natgeo")
        val request = DownloadRequest(
            jobId = 1,
            target = target,
            choices = DownloadChoices(),
            options = DownloadOptions(),
            outputDir = "/unused",
            tempDir = "/private",
        )

        assertEquals(listOf(EngineEvent.Finished(Counts())), engine.download(request).toList())
        assertEquals("1.2.3", engine.version()?.version)
        assertEquals("natgeo", engine.resolve(target, session = null)?.owner)
        assertEquals(List(3) { EngineId.GALLERY_DL }, runner.engines)
    }

    private class FakeRunner : PythonEngineRunner {
        val engines = mutableListOf<EngineId>()

        override fun run(engine: EngineId, request: DownloadRequest): Flow<EngineEvent> {
            engines += engine
            return flowOf(EngineEvent.Finished(Counts()))
        }

        override suspend fun resolve(engine: EngineId, target: DownloadTarget, session: Session?): TargetPreview {
            engines += engine
            return TargetPreview(type = target.type, owner = "natgeo")
        }

        override suspend fun version(engine: EngineId): EngineVersion {
            engines += engine
            return EngineVersion("1.2.3", builtIn = true)
        }

        override suspend fun validateFilter(expression: String, story: Boolean): String? = null

        override suspend fun whoAmI(session: Session): SessionCheck = SessionCheck.Unknown
    }
}
