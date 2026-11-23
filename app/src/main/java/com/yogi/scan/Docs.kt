package com.yogi.scan

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A scanned document: a name and its pages (JPEG files, in order). */
class Doc(val id: String, var name: String, val created: Long, val pages: MutableList<String>) {
    fun dir(ctx: Context) = File(File(ctx.filesDir, "docs"), id)
    fun page(ctx: Context, i: Int) = File(dir(ctx), pages[i])
    fun json(): JSONObject = JSONObject().put("id", id).put("n", name).put("c", created).put("p", JSONArray(pages))

    companion object {
        fun from(o: JSONObject) = Doc(o.optString("id"), o.optString("n"), o.optLong("c"),
            (o.optJSONArray("p") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) }.toMutableList() })
    }
}

object Docs {
    fun all(): List<Doc> = try {
        JSONArray(Store.str("docs", "[]")).let { a -> (0 until a.length()).map { Doc.from(a.getJSONObject(it)) } }
    } catch (_: Exception) { emptyList() }

    private fun saveAll(list: List<Doc>) {
        val a = JSONArray()
        for (d in list) a.put(d.json())
        Store.setStr("docs", a.toString())
    }

    fun get(id: String): Doc? = all().firstOrNull { it.id == id }

    fun save(d: Doc) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == d.id }
        if (i >= 0) list[i] = d else list.add(0, d)
        saveAll(list)
    }

    fun delete(ctx: Context, d: Doc) {
        d.dir(ctx).deleteRecursively()
        saveAll(all().filter { it.id != d.id })
    }

    fun create(): Doc {
        val now = System.currentTimeMillis()
        return Doc(now.toString(36), "Scan " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(now)), now, ArrayList())
    }

    /** Adds a finished page picture to the document (creates it on the first page). */
    fun addPage(ctx: Context, d: Doc, picture: File): Doc {
        val name = "p" + System.currentTimeMillis().toString(36) + ".jpg"
        val dst = File(d.dir(ctx), name)
        dst.parentFile?.mkdirs()
        if (!picture.renameTo(dst)) { picture.copyTo(dst, true); picture.delete() }
        d.pages.add(name)
        save(d)
        return d
    }

    // ------------------------------------------------------------------ PDF

    /** A4 PDF, each page fitted with a small margin. Writes to [out]. */
    fun writePdf(ctx: Context, d: Doc, out: OutputStream) {
        val pdf = PdfDocument()
        try {
            val pw = 595
            val ph = 842
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            for ((i, _) in d.pages.withIndex()) {
                val f = d.page(ctx, i)
                // about 200 dpi on A4 keeps the PDF small but sharp
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 2340) s *= 2
                val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: continue
                val landscape = b.width > b.height
                val info = PdfDocument.PageInfo.Builder(if (landscape) ph else pw, if (landscape) pw else ph, i + 1).create()
                val page = pdf.startPage(info)
                val c = page.canvas
                c.drawColor(Color.WHITE)
                val m = 14f
                val aw = info.pageWidth - 2 * m
                val ah = info.pageHeight - 2 * m
                val k = minOf(aw / b.width, ah / b.height)
                val dw = b.width * k
                val dh = b.height * k
                val left = (info.pageWidth - dw) / 2
                val top = (info.pageHeight - dh) / 2
                c.drawBitmap(b, null, android.graphics.RectF(left, top, left + dw, top + dh), paint)
                pdf.finishPage(page)
                b.recycle()
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    fun safeName(d: Doc) = d.name.replace(Regex("[\\\\/:*?\"<>|]"), "-").trim().ifEmpty { "Scan" }

    /** Saves the PDF to Downloads/Yogi Scan (Android 10+) or the app's Documents folder. Returns where. */
    fun exportPdf(ctx: Context, d: Doc): String {
        val name = safeName(d) + ".pdf"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Yogi Scan")
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("Can't save")
            ctx.contentResolver.openOutputStream(uri)?.use { writePdf(ctx, d, it) }
            return "Downloads/Yogi Scan/$name"
        }
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Yogi Scan").also { it.mkdirs() }
        val f = File(dir, name)
        f.outputStream().use { writePdf(ctx, d, it) }
        return f.absolutePath
    }

    /** A temporary copy for sharing. */
    fun sharePdf(ctx: Context, d: Doc): File {
        val f = File(File(ctx.cacheDir, "share").also { it.mkdirs() }, safeName(d) + ".pdf")
        f.outputStream().use { writePdf(ctx, d, it) }
        return f
    }

    @Suppress("unused")
    private val unused = Rect()
}
