package com.opentune.ui.settings

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.opentune.data.history.History
import com.opentune.data.history.PlayRecord
import com.opentune.data.history.Wrapped
import com.opentune.ui.share.ShareCard
import com.opentune.ui.wrapped.WrappedPoster
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.Json

private val archiveJson = Json { ignoreUnknownKeys = true }

private enum class Format(val mime: String) {
    JSON("application/json"), CSV("text/csv"), ZIP("application/zip"), PNG("image/png"), PDF("application/pdf")
}

@Composable
private fun Choice(label: String, selected: String, choices: List<String>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label · $selected") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(choice) }, onClick = { select(choice); open = false })
            }
        }
    }
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Composable
internal fun HistoryExportPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()
    var period by rememberSaveable { mutableStateOf("All history") }
    var from by rememberSaveable { mutableStateOf(today.toString()) }
    var to by rememberSaveable { mutableStateOf(today.toString()) }
    var format by rememberSaveable { mutableStateOf(Format.JSON) }
    var status by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val loaded by History.loaded.collectAsState()
    val bounds = remember(period, from, to) {
        runCatching {
            val zone = ZoneId.systemDefault()
            val first = when (period) {
                "All history" -> LocalDate.of(1970, 1, 1)
                "Month" -> LocalDate.parse(from).withDayOfMonth(1)
                "Year" -> LocalDate.parse(from).withDayOfYear(1)
                else -> LocalDate.parse(from)
            }
            val after = when (period) {
                "All history" -> LocalDate.of(9999, 1, 1)
                "Month" -> first.plusMonths(1)
                "Year" -> first.plusYears(1)
                else -> LocalDate.parse(to).plusDays(1)
            }
            require(after > first)
            first.atStartOfDay(zone).toInstant().toEpochMilli() until after.atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }
    val title = when (period) {
        "Month" -> from.take(7)
        "Year" -> from.take(4)
        "Custom range" -> "$from – $to"
        else -> "All history"
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) { uri ->
        if (uri == null || bounds == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = runCatching {
                withContext(Dispatchers.IO) {
                    val rows = History.records.value.filter { it.playedAt in bounds }
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination")
                    output.use { stream ->
                        when (format) {
                            Format.JSON -> writeJson(rows, stream)
                            Format.CSV -> writeCsv(rows, stream)
                            Format.ZIP -> ZipOutputStream(stream).use { zip ->
                                zip.putNextEntry(ZipEntry("history.json"))
                                writeJson(rows, zip)
                                zip.closeEntry()
                                zip.putNextEntry(ZipEntry("history.csv"))
                                writeCsv(rows, zip)
                                zip.closeEntry()
                            }
                            Format.PNG, Format.PDF -> {
                                val end = if (period == "All history") System.currentTimeMillis() else bounds.last
                                val summary = Wrapped.summarize(rows, bounds.first, end)
                                if (format == Format.PDF) writeReport(summary, title, stream) else {
                                    val artist = summary.topArtists.firstOrNull()?.thumbnailUrl?.let { ShareCard.loadImage(context, it, 400) }
                                    val covers = summary.topSongs.map { song -> song.thumbnailUrl?.let { ShareCard.loadImage(context, it, 400) } }
                                    val bitmap = WrappedPoster.draw(summary, title, artist, covers)
                                    try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) } finally { bitmap.recycle() }
                                }
                            }
                        }
                    }
                    "Saved ${format.name} · ${rows.size} listens"
                }
            }.getOrElse { "Export failed · ${it.localizedMessage}" }
            busy = false
        }
    }
    val source = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = runCatching {
                val count = withContext(Dispatchers.IO) {
                    val rows = context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                        archiveJson.decodeToSequence(input, PlayRecord.serializer()).take(100_001).toList()
                    } ?: error("Cannot read file")
                    History.mergeArchive(rows)
                }
                "Added $count listens from OpenTune JSON"
            }.getOrElse { "Import failed · ${it.localizedMessage}" }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Download listening statistics", style = MaterialTheme.typography.titleMedium)
        Choice("Period", period, listOf("All history", "Month", "Year", "Custom range")) { period = it }
        if (period != "All history") {
            OutlinedTextField(value = from, onValueChange = { from = it }, singleLine = true,
                label = { Text(if (period == "Custom range") "Start date · YYYY-MM-DD" else "Date in period · YYYY-MM-DD") })
            if (period == "Custom range") OutlinedTextField(value = to, onValueChange = { to = it },
                singleLine = true, label = { Text("End date (inclusive) · YYYY-MM-DD") })
            if (bounds == null) Text("Enter a valid date range.")
        }
        Choice("File", format.name, Format.entries.map { it.name }) { format = Format.valueOf(it) }
        Text(when (format) {
            Format.JSON -> "Listening history with original track details. Import it again below."
            Format.CSV -> "One row per listen. Missing measured times are left blank."
            Format.ZIP -> "Compressed JSON history and CSV table."
            Format.PNG -> "Shareable listening summary card."
            Format.PDF -> "Listening totals and top songs and artists."
        })
        Button(enabled = loaded && !busy && bounds != null, onClick = {
            destination.launch("OpenTune-$title.${format.name.lowercase()}")
        }) { Text("Save statistics") }
        OutlinedButton(enabled = loaded && !busy, onClick = { source.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
            Text("Import OpenTune history JSON")
        }
        if (busy) LinearProgressIndicator()
        if (status.isNotEmpty()) Text(status)
    }
}

internal fun writeJson(rows: List<PlayRecord>, out: OutputStream) {
    val writer = out.bufferedWriter()
    writer.write("[")
    rows.forEachIndexed { i, row ->
        if (i > 0) writer.write(",")
        writer.write(archiveJson.encodeToString(PlayRecord.serializer(), row))
    }
    writer.write("]")
    writer.flush()
}

internal fun writeCsv(rows: List<PlayRecord>, out: OutputStream) {
    val writer = out.bufferedWriter()
    writer.write("played_at_utc,track_id,title,artist,album,measured_ms\r\n")
    fun cell(value: String): String {
        val safe = if (value.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
    rows.forEach { row ->
        val measured = Wrapped.listenedMs(row).takeIf { it > 0 }?.toString().orEmpty()
        writer.write(listOf(Instant.ofEpochMilli(row.playedAt).toString(), row.videoId, row.title,
            row.artist, row.albumName.orEmpty(), measured).joinToString(",", transform = ::cell))
        writer.write("\r\n")
    }
    writer.flush()
}

internal fun writeReport(s: Wrapped.Summary, title: String, out: OutputStream) {
    val doc = PdfDocument()
    try {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
        var y = 54f
        fun line(text: String, size: Float = 14f) {
            paint.textSize = size
            val fitted = android.text.TextUtils.ellipsize(text, paint, 510f, android.text.TextUtils.TruncateAt.END)
            page.canvas.drawText(fitted.toString(), 40f, y, paint)
            y += size + 10
        }
        line("OpenTune · Listening report", 26f)
        line(title, 20f)
        line("${s.plays} plays · ${s.songs} songs · ${s.artists} artists")
        line(if (s.measuredPlays == 0) "Listening time unavailable" else "${s.minutes} measured minutes · ${s.measuredPlays} timed plays")
        line("Longest streak · ${s.streakDays} days")
        line("Top songs", 20f)
        s.topSongs.forEach { line("${it.plays} × ${it.title} — ${it.subtitle}") }
        line("Top artists", 20f)
        s.topArtists.forEach { line("${it.plays} × ${it.title}") }
        doc.finishPage(page)
        doc.writeTo(out)
    } finally {
        doc.close()
    }
}
