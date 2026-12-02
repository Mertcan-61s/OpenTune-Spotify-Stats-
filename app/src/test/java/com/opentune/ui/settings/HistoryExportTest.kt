package com.opentune.ui.settings

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.opentune.data.history.History
import com.opentune.data.history.PlayRecord
import com.opentune.data.history.Wrapped
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HistoryExportTest {
    private val song = PlayRecord("spotify:1", "A, \"title\"", "Artist", playedAt = 123L, listenedMs = 31000L, fromAccount = true)

    @Test fun jsonRestoresExactRowsAndRepeatedImportsKeepOtherHistory() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        History.init(context)
        History.awaitLoaded()
        val existing = song.copy(videoId = "local", playedAt = 321L)
        History.importJson(Json.encodeToJsonElement(ListSerializer(PlayRecord.serializer()), listOf(existing)))
        val archive = ByteArrayOutputStream().also { writeJson(listOf(song, song), it) }
        val decoded = Json.decodeFromString(ListSerializer(PlayRecord.serializer()), archive.toString("UTF-8"))
        assertEquals(listOf(song, song), decoded)
        assertEquals(2, History.mergeArchive(decoded))
        assertEquals(0, History.mergeArchive(decoded))
        assertEquals(listOf(existing, song, song), History.records.value)
    }

    @Test fun csvQuotesFieldsAndLeavesUnknownTimeBlank() {
        val csv = ByteArrayOutputStream().also { writeCsv(listOf(song, song.copy(videoId = "youtube")), it) }.toString("UTF-8")
        assertTrue(csv.contains("\"A, \"\"title\"\"\""))
        assertTrue(csv.contains("\"31000\"\r\n"))
        assertTrue(csv.endsWith(",\"\"\r\n"))
    }

    @Test fun pdfProducesAnAndroidReadableReport() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(context.cacheDir, "listening-test.pdf")
        file.outputStream().use { writeReport(Wrapped.summarize(listOf(song), 0, 200), "Selected period", it) }
        val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
        try { assertEquals(1, renderer.pageCount) } finally { renderer.close() }
    }
}
