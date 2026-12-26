package com.wumin.codeeditor

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EditorDocumentsTest {
    private class View : DocumentView {
        var text = ""
        var failCapture = false
        private var saved = ""
        private var snapshot: String? = null
        override suspend fun modified() = text != saved
        override suspend fun capture(): String {
            if (failCapture) throw IOException("renderer unavailable")
            snapshot = text
            return text
        }
        override suspend fun finishSave(success: Boolean): Boolean {
            if (success) saved = checkNotNull(snapshot)
            snapshot = null
            return success && text == saved
        }
        override suspend fun replace(text: String, force: Boolean, draft: Boolean): Boolean {
            if (!force && modified()) return false
            this.text = text
            if (!draft) saved = text
            return true
        }
    }

    private val view = View()
    private val files = mutableMapOf("A" to "alpha", "B" to "beta")
    private val saves = mutableListOf<String>()
    private var confirm = true
    private var beforeWrite: suspend () -> Unit = {}
    private var beforeRead: suspend () -> Unit = {}
    private val docs = EditorDocuments("A", view,
        read = { name -> runCatching { beforeRead(); files[name] ?: throw IOException("missing") } },
        write = { name, text -> runCatching { beforeWrite(); files[name] = text } },
        confirm = { confirm },
        onSaved = { saves.add(it) }
    )

    @Test fun switchWaitsForOldFileAndRejectsOverlappingActions() = runBlocking {
        docs.open("A")
        view.text = "edited"
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        beforeWrite = { started.complete(Unit); resume.await() }
        val switching = launch { docs.perform { open("B") } }
        started.await()
        assertEquals("A", docs.path)
        docs.perform { fail("must not overlap") }
        resume.complete(Unit)
        switching.join()
        assertEquals(mapOf("A" to "edited", "B" to "beta"), files)
        assertEquals(listOf("A"), saves)
        assertEquals("B", docs.path)
        assertEquals("beta", view.text)
    }

    @Test fun cancelOrWriteFailureKeepsOriginalDocument() = runBlocking {
        docs.open("A")
        view.text = "edited"
        confirm = false
        assertFalse(docs.open("B"))
        confirm = true
        beforeWrite = { throw IOException("disk full") }
        assertTrue(runCatching { docs.perform { open("B") } }.exceptionOrNull() is IOException)
        assertFalse(docs.busy)
        assertEquals("A", docs.path)
        assertTrue(view.modified())
        assertEquals("alpha", files["A"])
        assertTrue(saves.isEmpty())
    }

    @Test fun cancellingPendingSaveReleasesBusyAndAllowsRetry() = runBlocking {
        docs.open("A")
        view.text = "draft"
        val started = CompletableDeferred<Unit>()
        val waiting = CompletableDeferred<Unit>()
        beforeWrite = { started.complete(Unit); waiting.await() }
        val save = launch { docs.perform { save() } }
        started.await()
        save.cancel()
        save.join()
        assertTrue(save.isCancelled)
        assertFalse(docs.busy)
        assertTrue(view.modified())
        assertEquals("alpha", files["A"])
        assertTrue(saves.isEmpty())

        beforeWrite = {}
        docs.perform { assertTrue(save()) }
        assertEquals("draft", files["A"])
        assertEquals(listOf("A"), saves)
    }

    @Test fun explicitReloadReplacesEditorWithoutWritingDirtyBuffer() = runBlocking {
        docs.open("A")
        view.text = "preview"
        files["A"] = "changed on disk"
        assertTrue(docs.open("A", reload = true))
        assertEquals("changed on disk", view.text)
        assertFalse(view.modified())
        assertTrue(saves.isEmpty())
    }

    @Test fun editsDuringWriteOrReadPreventNavigation() = runBlocking {
        docs.open("A")
        view.text = "one"
        beforeWrite = { view.text = "two" }
        assertTrue(runCatching { docs.open("B") }.isFailure)
        assertEquals("one", files["A"])
        assertEquals("two", view.text)
        assertTrue(saves.isEmpty())
        beforeWrite = {}
        beforeRead = { view.text = "three" }
        assertTrue(runCatching { docs.open("B") }.isFailure)
        assertEquals("two", files["A"])
        assertEquals("three", view.text)
        assertEquals("A", docs.path)
        assertTrue(view.modified())
    }

    @Test fun emptyDocumentIsValidButFailedCaptureCannotTruncateAFile() = runBlocking {
        assertTrue(runCatching { docs.save() }.isFailure)
        docs.open("A")
        view.failCapture = true
        assertTrue(runCatching { docs.save() }.isFailure)
        assertEquals("alpha", files["A"])
        view.failCapture = false
        view.text = ""
        assertTrue(docs.save())
        assertEquals("", files["A"])
    }

    @Test fun failedReadAndDebugPreviewNeverChangeSaveTarget() = runBlocking {
        docs.open("A")
        assertTrue(runCatching { docs.open("missing") }.isFailure)
        assertEquals("A", docs.path)
        assertEquals("alpha", view.text)
        docs.invalidate()
        view.text = "debug preview"
        assertTrue(runCatching { docs.save() }.isFailure)
        assertEquals("alpha", files["A"])
    }
}
