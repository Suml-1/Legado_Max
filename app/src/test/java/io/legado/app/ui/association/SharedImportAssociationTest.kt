package io.legado.app.ui.association

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SharedImportAssociationTest {

    @Test
    fun `shared text extracts exactly one http url for online import`() {
        assertEquals(
            "https://example.com/source.json?group=1",
            extractSharedImportUrl("书源\nhttps://example.com/source.json?group=1")
        )
        assertEquals(
            "HTTP://example.com/source.json",
            extractSharedImportUrl("HTTP://example.com/source.json")
        )
        assertEquals(
            "https://example.com/source.json",
            extractSharedImportUrl("请导入（https://example.com/source.json）。")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Function_(mathematics)",
            extractSharedImportUrl("https://en.wikipedia.org/wiki/Function_(mathematics)")
        )
        assertNull(extractSharedImportUrl("ftp://example.com/source.json"))
        assertNull(extractSharedImportUrl("https://one.example/a https://two.example/b"))
        assertNull(extractSharedImportUrl("https://"))
        assertNull(extractSharedImportUrl("{\"bookSourceUrl\":\"https://source.example\"}"))
    }

    @Test
    fun `share import accepts supported json book and archive mime types`() {
        assertTrue(isSupportedSharedImportMimeType("text/plain"))
        assertTrue(isSupportedSharedImportMimeType("text/*"))
        assertTrue(isSupportedSharedImportMimeType("application/json"))
        assertTrue(isSupportedSharedImportMimeType("APPLICATION/JSON"))
        assertFalse(isSupportedSharedImportMimeType("application/javascript"))
        assertTrue(isSupportedSharedImportMimeType("application/octet-stream"))
        assertTrue(isSupportedSharedImportMimeType("application/epub+zip"))
        assertTrue(isSupportedSharedImportMimeType("application/pdf"))
        assertTrue(isSupportedSharedImportMimeType("application/zip"))
        assertTrue(isSupportedSharedImportMimeType("application/x-zip-compressed"))
        assertFalse(isSupportedSharedImportMimeType("image/png"))
        assertFalse(isSupportedSharedImportMimeType(null))
    }

    @Test
    fun `manifest exposes separate search and import share targets`() {
        val manifest = projectFile("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:name=\".ui.shared.SharedReceiverActivity\""))
        assertTrue(manifest.contains("android:label=\"@string/receiving_shared_label\""))
        assertTrue(manifest.contains("android:label=\"@string/receiving_shared_import_label\""))
        val importFilter = manifest
            .substringAfter("@string/receiving_shared_import_label\">")
            .substringBefore("</intent-filter>")
        assertTrue(importFilter.contains("android.intent.action.SEND"))
        assertTrue(importFilter.contains("android:mimeType=\"text/plain\""))
        assertTrue(importFilter.contains("android:mimeType=\"application/json\""))
        assertTrue(importFilter.contains("android:mimeType=\"application/octet-stream\""))
        assertFalse(importFilter.contains("javascript"))
        val activity = projectFile("src/main/java/io/legado/app/ui/association/FileAssociationActivity.kt")
        assertTrue(activity.contains("Intent.ACTION_SEND"))
        assertTrue(activity.contains("Intent.EXTRA_STREAM"))
        assertTrue(activity.contains("Intent.EXTRA_TEXT"))
    }

    private fun projectFile(path: String): String {
        val file = listOf(File(path), File("app", path)).firstOrNull { it.exists() }
            ?: error("找不到文件: $path")
        return file.readText()
    }
}
