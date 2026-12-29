package com.heab1920.ava
import android.content.*
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.*
import androidx.core.content.FileProvider
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Export {
    fun paragraphs(words: List<Word>): List<Pair<Double, String>> {
        val out = mutableListOf<Pair<Double, String>>(); val sb = StringBuilder(); var start = words.firstOrNull()?.start ?: 0.0
        for (w in words) {
            if (w.text.contains("\n")) {
                if (sb.isNotBlank()) out += start to sb.toString().trim()
                sb.clear(); start = w.end; continue
            }
            if (sb.isEmpty()) start = w.start
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(w.text)
            if (w.end - start >= 30) { out += start to sb.toString().trim(); sb.clear() }
        }
        if (sb.isNotBlank()) out += start to sb.toString().trim()
        return out
    }
    // Locale.ROOT: on a Persian phone the default locale writes Persian digits, which breaks SRT timecodes.
    fun fmt(sec: Double): String { val s = sec.toInt(); return if (s >= 3600) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s/3600,(s%3600)/60,s%60) else String.format(java.util.Locale.ROOT, "%02d:%02d", s/60,s%60) }
    private fun srtTime(sec: Double): String { val ms = (sec*1000).toLong(); return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d,%03d", ms/3600000,(ms%3600000)/60000,(ms%60000)/1000,ms%1000) }
    fun srt(words: List<Word>): String {
        val cues = mutableListOf<Triple<Double,Double,String>>(); val sb = StringBuilder(); var st = 0.0; var en = 0.0
        for (w in words) { if (w.text.contains("\n")) continue; if (sb.isEmpty()) st = w.start; if (sb.isNotEmpty()) sb.append(' '); sb.append(w.text); en = w.end
            if (en - st >= 6 || sb.length > 90) { cues += Triple(st,en,sb.toString()); sb.clear() } }
        if (sb.isNotEmpty()) cues += Triple(st,en,sb.toString())
        return cues.mapIndexed { i,c -> "${i+1}\n${srtTime(c.first)} --> ${srtTime(c.second)}\n${c.third}\n" }.joinToString("\n")
    }
    private fun esc(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    fun docx(item: HistoryItem): ByteArray {
        val paras = paragraphs(item.words).joinToString("") { (t, txt) ->
            """<w:p><w:pPr><w:bidi/><w:jc w:val="right"/></w:pPr><w:r><w:rPr><w:rtl/><w:sz w:val="26"/></w:rPr><w:t xml:space="preserve">[${fmt(t)}] ${esc(txt)}</w:t></w:r></w:p>"""
        }
        val doc = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="36"/><w:color w:val="0B5FFF"/></w:rPr><w:t>AVA — Persian Voice to Text</w:t></w:r></w:p><w:p><w:pPr><w:bidi/><w:jc w:val="right"/></w:pPr><w:r><w:rPr><w:rtl/></w:rPr><w:t>${esc(item.name)}</w:t></w:r></w:p>$paras</w:body></w:document>"""
        val types = """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        val bos = ByteArrayOutputStream(); ZipOutputStream(bos).use { z ->
            fun add(name: String, data: String) { z.putNextEntry(ZipEntry(name)); z.write(data.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            add("[Content_Types].xml", types); add("_rels/.rels", rels); add("word/document.xml", doc)
        }
        return bos.toByteArray()
    }
    fun pdf(item: HistoryItem): ByteArray {
        val doc = PdfDocument(); val w = 595; val h = 842; val margin = 48
        val title = Paint().apply { color = Color.rgb(11,95,255); textSize = 20f; isFakeBoldText = true }
        val paint = TextPaint().apply { color = Color.BLACK; textSize = 14f }
        val lines = mutableListOf<String>()
        for ((t, txt) in paragraphs(item.words)) lines += "[${fmt(t)}] $txt"
        var pageNum = 1; var y = margin + 40
        var page = doc.startPage(PdfDocument.PageInfo.Builder(w,h,pageNum).create())
        page.canvas.drawText("AVA — Persian Voice to Text", margin.toFloat(), margin.toFloat(), title)
        for (line in lines) {
            val layout = StaticLayout.Builder.obtain(line, 0, line.length, paint, w - margin*2)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.3f).build()
            if (y + layout.height > h - margin) { doc.finishPage(page); pageNum++; y = margin
                page = doc.startPage(PdfDocument.PageInfo.Builder(w,h,pageNum).create()) }
            page.canvas.save(); page.canvas.translate(margin.toFloat(), y.toFloat()); layout.draw(page.canvas); page.canvas.restore()
            y += layout.height + 14
        }
        doc.finishPage(page)
        val bos = ByteArrayOutputStream(); doc.writeTo(bos); doc.close(); return bos.toByteArray()
    }
    fun ext(kind: String): String = when (kind) { "docx" -> "docx"; "pdf" -> "pdf"; "srt" -> "srt"; else -> "txt" }
    fun bytes(item: HistoryItem, kind: String): Triple<ByteArray, String, String> = when (kind) {
        "docx" -> Triple(docx(item), "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        "pdf" -> Triple(pdf(item), "pdf", "application/pdf")
        "srt" -> Triple(srt(item.words).toByteArray(), "srt", "application/x-subrip")
        else -> Triple(item.text.toByteArray(), "txt", "text/plain")
    }
    fun share(ctx: Context, item: HistoryItem, kind: String) {
        val base = item.name.substringBeforeLast('.').ifBlank { "ava" }
        val (bytes, ext, mime) = bytes(item, kind)
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, "$base.$ext"); f.writeBytes(bytes)
        val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, item.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(intent, "Export as ${ext.uppercase()}"))
    }
}
