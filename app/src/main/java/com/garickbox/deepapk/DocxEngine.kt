package com.garickbox.deepapk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DocxEngine {
    private const val CH_ID = "deep2run_docs"

    suspend fun buildDocxBytes(ctx: Context, report: ParsedDocReport): ByteArray {
        val tokens = DocxHtmlHelper.tokenizeHtml(report.bodyHtml)
        val images = mutableListOf<Pair<String, ByteArray>>()
        val bodyXml = StringBuilder()
        var i = 0
        var listOrdered = false

        fun attrClass(attrs: String): String =
            Regex("class=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1).orEmpty()

        fun collectUntil(closeTag: String, startIdx: Int): Pair<List<HToken>, Int> {
            val buf = mutableListOf<HToken>()
            var depth = 1
            var k = startIdx
            while (k < tokens.size && depth > 0) {
                val tk = tokens[k]
                if (tk is HToken.Open && tk.tag == closeTag) depth++
                else if (tk is HToken.Close && tk.tag == closeTag) {
                    depth--
                    if (depth == 0) return buf to (k + 1)
                }
                buf.add(tk); k++
            }
            return buf to k
        }

        while (i < tokens.size) {
            when (val tk = tokens[i]) {
                is HToken.Svg -> {
                    val png = DocxRunsAndSvg.renderSvgToPng(ctx, tk.markup)
                    if (png != null) {
                        val imgNum = images.size + 1
                        val rId = "rIdImg$imgNum"
                        images.add("word/media/image$imgNum.png" to png)
                        bodyXml.append(DocxRunsAndSvg.inlineDrawingParagraph(imgNum, rId))
                    } else {
                        bodyXml.append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:ind w:firstLine=\"0\"/></w:pPr><w:r><w:t>[Рисунок: ${DocxHtmlHelper.xmlEsc(tk.caption.ifBlank { "схема" })}]</w:t></w:r></w:p>")
                    }
                    i++
                }
                is HToken.Open -> {
                    val cls = attrClass(tk.attrs)
                    when (tk.tag) {
                        "div" -> if (Regex("\\bpagebreak\\b").containsMatchIn(cls)) {
                            bodyXml.append("<w:p><w:pPr><w:rPr><w:sz w:val=\"2\"/><w:szCs w:val=\"2\"/></w:rPr></w:pPr><w:r><w:rPr><w:sz w:val=\"2\"/><w:szCs w:val=\"2\"/></w:rPr><w:br w:type=\"page\"/></w:r></w:p>")
                            val (_, next) = collectUntil("div", i + 1); i = next
                        } else i++
                        "h1", "h2", "h3" -> {
                            val (inner, next) = collectUntil(tk.tag, i + 1)
                            val jc = if (tk.tag == "h3" && !cls.contains("center")) "left" else "center"
                            val runs = DocxRunsAndSvg.inlineRunsFromTokens(inner, "28", forceBold = true, forceCaps = (tk.tag == "h1"))
                            bodyXml.append("<w:p><w:pPr><w:keepNext/><w:jc w:val=\"$jc\"/><w:spacing w:before=\"240\" w:after=\"120\"/><w:ind w:firstLine=\"0\"/></w:pPr>$runs</w:p>")
                            i = next
                        }
                        "p" -> {
                            val (inner, next) = collectUntil("p", i + 1)
                            val svgs = inner.filterIsInstance<HToken.Svg>()
                            if (svgs.isNotEmpty()) {
                                svgs.forEach { s ->
                                    val png = DocxRunsAndSvg.renderSvgToPng(ctx, s.markup)
                                    if (png != null) {
                                        val imgNum = images.size + 1
                                        images.add("word/media/image$imgNum.png" to png)
                                        bodyXml.append(DocxRunsAndSvg.inlineDrawingParagraph(imgNum, "rIdImg$imgNum"))
                                    }
                                }
                            } else {
                                val isNoInd = cls.contains("noind") || cls.contains("center") || cls.contains("right") || cls.contains("formula")
                                val jc = when {
                                    cls.contains("center") || cls.contains("formula") -> "center"
                                    cls.contains("right") -> "right"
                                    else -> "left"
                                }
                                val ind = if (isNoInd) "0" else "709"
                                val runs = DocxRunsAndSvg.inlineRunsFromTokens(inner)
                                bodyXml.append("<w:p><w:pPr><w:ind w:firstLine=\"$ind\"/><w:jc w:val=\"$jc\"/></w:pPr>$runs</w:p>")
                            }
                            i = next
                        }
                        "ul", "ol" -> { listOrdered = tk.tag == "ol"; i++ }
                        "li" -> {
                            val (inner, next) = collectUntil("li", i + 1)
                            val numId = if (listOrdered) "1" else "2"
                            val runs = DocxRunsAndSvg.inlineRunsFromTokens(inner)
                            bodyXml.append("<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"$numId\"/></w:numPr><w:ind w:left=\"1080\" w:hanging=\"360\"/><w:jc w:val=\"left\"/></w:pPr>$runs</w:p>")
                            i = next
                        }
                        "table" -> {
                            val (inner, next) = collectUntil("table", i + 1)
                            bodyXml.append(DocxTableAndPackage.buildTableXml(inner)); i = next
                        }
                        "pre" -> {
                            val (inner, next) = collectUntil("pre", i + 1)
                            val sb = StringBuilder()
                            inner.forEach { t2 ->
                                when (t2) {
                                    is HToken.Text -> sb.append(DocxHtmlHelper.unescapeHtml(t2.text))
                                    is HToken.Open -> if (t2.tag == "br") sb.append("\n")
                                    else -> {}
                                }
                            }
                            sb.toString().replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { line ->
                                val runText = line.replace("\t", "    ").ifEmpty { " " }
                                bodyXml.append(
                                    "<w:p><w:pPr><w:ind w:firstLine=\"0\" w:left=\"360\"/><w:jc w:val=\"left\"/><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F5F5F5\"/></w:pPr>" +
                                        "<w:r><w:rPr><w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr>" +
                                        "<w:t xml:space=\"preserve\">${DocxHtmlHelper.xmlEsc(runText)}</w:t></w:r></w:p>"
                                )
                            }
                            i = next
                        }
                        else -> i++
                    }
                }
                else -> i++
            }
        }
        return DocxTableAndPackage.packageOoxmlZip(bodyXml.toString(), images)
    }

    fun extractStandaloneHtmlPage(content: String): Pair<String, String>? {
        val rx = Regex("```(?:html|htm)\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        for (m in rx.findAll(content)) {
            val code = m.groupValues[1].trim()
            if (code.contains("<!doctype", ignoreCase = true) || code.contains("<html", ignoreCase = true) || code.contains("<body", ignoreCase = true)) {
                val t = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(code)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Работа" }
                return t to code
            }
        }
        return null
    }

    fun saveHtmlSilently(ctx: Context, title: String, html: String): File? = try {
        val base = title.replace(Regex("[^\\wа-яА-ЯёЁ._-]"), "_").trim('_').take(50).ifBlank { "document" }
        val hash = (html.hashCode() and 0xFFFF).toString(16)
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        File(dir, "${base}_$hash.html").apply { writeText(html, Charsets.UTF_8) }
    } catch (_: Exception) { null }

    fun openHtmlInBrowser(ctx: Context, title: String, html: String) {
        val f = saveHtmlSilently(ctx, title, html) ?: return
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/html")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(Intent.createChooser(i, "Открыть в браузере"))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Нет браузера для открытия HTML: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun buildPreviewHtml(report: ParsedDocReport): String {
        if (report.rawSource.contains("<!doctype", ignoreCase = true) || report.rawSource.contains("<html", ignoreCase = true)) return report.rawSource
        val safeTitle = report.title.replace("<", "&lt;").replace(">", "&gt;")
        return """<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$safeTitle</title>
<style>:root{--page-w:210mm;}html,body{margin:0;padding:0;background:#e8eaed;font-family:'Times New Roman',Times,serif;}
.toolbar{position:sticky;top:0;z-index:100;background:#1f3a5f;color:#fff;padding:10px 14px;display:flex;flex-wrap:wrap;gap:8px;align-items:center;font-family:Arial,sans-serif;}
.toolbar .ttl{font-size:13px;font-weight:600;margin-right:auto;}
.toolbar button{font-size:12px;font-weight:600;padding:8px 12px;border:none;border-radius:6px;background:#4a90d9;color:#fff;cursor:pointer;}
.sheet{max-width:var(--page-w);margin:14px auto 50px;background:#fff;box-shadow:0 4px 24px rgba(0,0,0,.18);padding:20mm 15mm 20mm 30mm;box-sizing:border-box;}
#doc{font-family:'Times New Roman',Times,serif;font-size:14pt;line-height:1.5;color:#000;}
#doc p{margin:0;text-indent:1.25cm;text-align:left;line-height:1.5;}#doc p.noind{text-indent:0;}#doc p.center{text-indent:0;text-align:center;}#doc p.right{text-indent:0;text-align:right;}
#doc p.formula{text-indent:0;text-align:center;font-style:italic;margin:6pt 0;}
#doc h1,#doc h2{font-size:14pt;font-weight:bold;text-align:center;text-indent:0;margin:12pt 0 8pt;text-transform:uppercase;}
#doc h3{font-size:14pt;font-weight:bold;text-align:left;text-indent:0;margin:10pt 0 6pt;}
#doc ul,#doc ol{margin:0;padding-left:2.2cm;}#doc table{border-collapse:collapse;width:100%;font-size:11pt;margin:8pt 0;}
#doc th,#doc td{border:1px solid #000;padding:3pt 4pt;vertical-align:top;}#doc th,#doc td.c{text-align:center;}
.pagebreak{page-break-before:always;break-before:page;}.fill{background:#fff3a0;padding:0 2px;}.ans{font-weight:bold;}
@media print{.toolbar{display:none!important;}body{background:#fff;}.sheet{margin:0;box-shadow:none;padding:0;}@page{size:A4;margin:20mm 15mm 20mm 30mm;}}</style></head>
<body><div class="toolbar"><span class="ttl">$safeTitle</span><button onclick="window.print()">🖨 PDF / Печать</button></div>
<div class="sheet"><div id="doc">${report.bodyHtml}</div></div></body></html>"""
    }

    suspend fun saveExportAndNotify(ctx: Context, fileName: String, mime: String, bytes: ByteArray): Uri? = withContext(Dispatchers.IO) {
        try {
            val safeName = fileName.replace(Regex("[^\\wа-яА-ЯёЁ._-]"), "_").take(80)
            var openUri: Uri? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                openUri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (openUri != null) ctx.contentResolver.openOutputStream(openUri)?.use { it.write(bytes) }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                File(dir, safeName).writeBytes(bytes)
            }
            val expDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val cacheFile = File(expDir, safeName).apply { writeBytes(bytes) }
            val shareUri = openUri ?: FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", cacheFile)
            withContext(Dispatchers.Main) {
                Toast.makeText(ctx, "Сохранено в Загрузки: $safeName", Toast.LENGTH_LONG).show()
                postDocNotification(ctx, safeName, shareUri, mime)
            }
            shareUri
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { Toast.makeText(ctx, "Ошибка сохранения: ${e.message}", Toast.LENGTH_LONG).show() }
            null
        }
    }

    private fun postDocNotification(ctx: Context, title: String, uri: Uri, mime: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CH_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(CH_ID, "Документы deep3run", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val openIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pi = PendingIntent.getActivity(ctx, title.hashCode(), openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CH_ID).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Файл готов: $title")
                .setContentText("Нажмите, чтобы открыть документ").setContentIntent(pi).setAutoCancel(true).build()
            nm.notify(title.hashCode(), n)
        } catch (_: Throwable) {}
    }

    fun openUri(ctx: Context, uri: Uri, mime: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(Intent.createChooser(i, "Открыть документ"))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Нет приложения для открытия: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
