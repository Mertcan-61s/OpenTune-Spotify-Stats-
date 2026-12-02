package com.opentune.ui.settings

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.opentune.data.history.PlayRecord
import com.opentune.data.history.Wrapped
import com.opentune.ui.wrapped.WrappedPoster
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryReportDeviceTest {
    @Test fun readsTheExportedPdfAndStoryImage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val song = PlayRecord("spotify:1", "Track", "Artist", playedAt = 123L, listenedMs = 61000L, fromAccount = true)
        val summary = Wrapped.summarize(listOf(song), 0, 200)
        val file = File.createTempFile("listening", ".pdf", context.cacheDir)
        try {
            file.outputStream().use { writeReport(summary, "November 2026", it) }
            val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
            try { assertEquals(1, renderer.pageCount) } finally { renderer.close() }
        } finally { file.delete() }
        val bitmap = WrappedPoster.draw(summary, "November 2026", null, emptyList())
        val png = ByteArrayOutputStream()
        try { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png)) } finally { bitmap.recycle() }
        val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val bytes = png.toByteArray()
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
        assertEquals(1080, info.outWidth)
        assertEquals(1920, info.outHeight)
    }
}
