package de.fgna.androidllmservice

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ModelStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = ModelStore(context)

    private fun source(name: String, content: String = name): Uri = Uri.parse("content://test/$name").also {
        shadowOf(context.contentResolver).registerInputStream(it, content.byteInputStream())
    }

    @Test
    fun importsSeveralModelsAndActivatesTheLatest() {
        assertNull(store.current())
        val first = store.register(source("a.litertlm"))
        val second = store.register(source("b.litertlm"))
        assertEquals(listOf("a.litertlm", "b.litertlm"), store.all().map { it.displayName })
        assertEquals(second.id, store.current()?.id)
        assertEquals("a.litertlm", File(first.localPath).readText())

        store.activate(first.id)
        assertEquals(first.id, ModelStore(context).current()?.id)

        store.remove(first.id)
        assertFalse(File(first.localPath).exists())
        assertEquals(second.id, store.current()?.id)
    }

    @Test
    fun failedImportKeepsExistingModelAndLeavesNoPartialFile() {
        val existing = store.register(source("a.litertlm"))
        assertTrue(runCatching { store.register(source("notes.txt")) }.isFailure)
        assertTrue(runCatching { store.register(source("empty.litertlm", "")) }.isFailure)
        assertEquals(existing.id, store.current()?.id)
        assertEquals(1, File(existing.localPath).parentFile!!.listFiles()!!.size)
    }

    @Test
    fun interruptedImportIsRemoved() {
        val existing = store.register(source("a.litertlm"))
        File(File(existing.localPath).parentFile, "x.part").writeText("half")
        ModelImports.discardInterrupted(context)
        assertEquals(listOf(File(existing.localPath).name), File(existing.localPath).parentFile!!.list()!!.toList())
    }

    @Test
    fun keepsTheSingleModelFromRelease1() {
        val file = File(context.noBackupFilesDir, "models/model.litertlm")
        file.parentFile!!.mkdirs()
        file.writeText("legacy")
        context.getSharedPreferences("model_store", Context.MODE_PRIVATE).edit()
            .putString("model_name", "gemma.litertlm").commit()
        assertEquals("gemma.litertlm", store.current()?.displayName)
        store.register(source("b.litertlm"))
        assertEquals(setOf("gemma.litertlm", "b.litertlm"), store.all().map { it.displayName }.toSet())
    }

    @Test
    fun renamesWithoutChangingTheId() {
        val first = store.register(source("a.litertlm"))
        val second = store.register(source("b.litertlm"))
        store.rename(first.id, "  Quick helper ")
        assertEquals("Quick helper", ModelStore(context).find(first.id)?.displayName)
        assertEquals(second.id, store.current()?.id)
        store.rename(first.id, "quick HELPER") // Its own name is no conflict.
        listOf("", "  ", "a\nb", "x".repeat(81), "B.litertlm").forEach { name ->
            assertTrue(name, runCatching { store.rename(first.id, name) }.isFailure)
        }
        assertTrue(runCatching { store.rename("missing", "New") }.isFailure)
        assertEquals("quick HELPER", store.find(first.id)?.displayName)
    }

    @Test
    fun rejectsUnknownActivation() {
        assertTrue(runCatching { store.activate("../model") }.isFailure)
    }
}
