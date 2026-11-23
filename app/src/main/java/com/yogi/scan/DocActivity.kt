package com.yogi.scan

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider

/** One document: its pages, and saving or sharing it as a PDF. */
class DocActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var col: LinearLayout
    private lateinit var doc: Doc

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        val d = Docs.get(intent.getStringExtra("id") ?: "")
        if (d == null) { finish(); return }
        doc = d
        val sv = ScrollView(this)
        sv.setBackgroundColor(C.BG)
        col = vbox()
        col.setPadding(0, dp(28), 0, dp(30))
        sv.addView(col)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        Docs.get(doc.id)?.let { doc = it }
        draw()
    }

    private fun draw() {
        col.removeAllViews()
        val head = hbox()
        head.setPadding(dp(8), dp(4), dp(16), dp(4))
        head.addView(label("‹", 30f, C.TEXT, true).apply { setPadding(dp(12), 0, dp(12), 0); setOnClickListener { finish() } })
        val t = label(doc.name, 20f, C.TEXT, true).apply { maxLines = 2 }
        t.setOnClickListener { rename() }
        head.addView(t.lin(0, WRAP, 1f))
        head.addView(label("✎", 20f, C.SUB).apply { setPadding(dp(10), dp(4), dp(6), dp(4)); setOnClickListener { rename() } })
        col.addView(head)
        col.addView(label("${doc.pages.size} page" + (if (doc.pages.size == 1) "" else "s"), 13f, C.SUB).apply { setPadding(dp(22), 0, 0, dp(10)) })

        val acts = hbox()
        acts.setPadding(dp(14), 0, dp(14), dp(8))
        acts.addView(button("⬇ Save PDF") { export() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(8) })
        acts.addView(button("📤 Share", C.CARD2, C.TEXT) { share() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(acts)
        val more = hbox()
        more.setPadding(dp(14), 0, dp(14), dp(10))
        more.addView(button("📷 Add page", C.CARD2, C.TEXT) { Capture.start(this, 1) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(8) })
        more.addView(button("🖼 Add photos", C.CARD2, C.TEXT) { Capture.pickPhotos(this, 2) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        col.addView(more)

        val w = resources.displayMetrics.widthPixels - dp(28)
        for (i in doc.pages.indices) {
            val c = card()
            val top = hbox()
            top.addView(label("Page ${i + 1}", 14f, C.TEXT, true).lin(0, WRAP, 1f))
            if (i > 0) top.addView(small("↑") { move(i, -1) })
            if (i < doc.pages.size - 1) top.addView(small("↓") { move(i, 1) })
            top.addView(small("↻") { rotate(i) })
            top.addView(small("🗑") { removePage(i) })
            c.addView(top)
            val iv = ImageView(this)
            iv.adjustViewBounds = true
            iv.setBackgroundColor(Color.WHITE)
            c.addView(iv, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            val f = doc.page(this, i)
            Thread {
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                val b = BitmapFactory.decodeFile(f.path, o)
                h.post { if (b != null) iv.setImageBitmap(b) }
            }.start()
            iv.setOnClickListener { view(i) }
            col.addView(c)
        }
        col.addView(button("Delete document", C.CARD2, C.RED) {
            AlertDialog.Builder(this).setTitle("Delete “${doc.name}”?").setMessage("Its pages are deleted from Yogi Scan. PDFs you saved stay.")
                .setPositiveButton("Delete") { _, _ -> Docs.delete(this, doc); finish() }
                .setNegativeButton("Cancel", null).show()
        }.lin(l = dp(14), r = dp(14), t = dp(14)))
    }

    private fun small(t: String, f: () -> Unit) = label(t, 18f, C.SUB).apply {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        setOnClickListener { f() }
    }

    private fun move(i: Int, by: Int) {
        val j = i + by
        if (j !in doc.pages.indices) return
        val p = doc.pages.removeAt(i)
        doc.pages.add(j, p)
        Docs.save(doc)
        draw()
    }

    private fun rotate(i: Int) {
        val f = doc.page(this, i)
        Thread {
            val b = BitmapFactory.decodeFile(f.path)
            if (b != null) Engine.save(Engine.rotate(b, 90), f)
            h.post { draw() }
        }.start()
    }

    private fun removePage(i: Int) {
        AlertDialog.Builder(this).setTitle("Delete page ${i + 1}?").setPositiveButton("Delete") { _, _ ->
            doc.page(this, i).delete()
            doc.pages.removeAt(i)
            if (doc.pages.isEmpty()) { Docs.delete(this, doc); finish(); return@setPositiveButton }
            Docs.save(doc)
            draw()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun view(i: Int) {
        val f = doc.page(this, i)
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(this, "$packageName.provider", f), "image/jpeg")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Exception) {
        }
    }

    private fun rename() {
        val e = EditText(this).apply { setText(doc.name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS; selectAll() }
        AlertDialog.Builder(this).setTitle("Name").setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) })
            .setPositiveButton("Save") { _, _ ->
                val n = e.text.toString().trim()
                if (n.isNotEmpty()) { doc.name = n; Docs.save(doc); draw() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun export() {
        toast("Making the PDF…")
        Thread {
            val r = try { "Saved to " + Docs.exportPdf(this, doc) } catch (e: Throwable) { "Couldn't save: " + (e.message ?: "error") }
            h.post { AlertDialog.Builder(this).setMessage(r).setPositiveButton("OK", null).show() }
        }.start()
    }

    private fun share() {
        AlertDialog.Builder(this).setTitle("Share as").setItems(arrayOf("📄 PDF", "🖼 Pictures (${doc.pages.size})")) { _, w ->
            if (w == 0) Thread {
                val f = try { Docs.sharePdf(this, doc) } catch (_: Throwable) { null }
                h.post {
                    if (f == null) { toast("Couldn't make the PDF"); return@post }
                    val u = FileProvider.getUriForFile(this, "$packageName.provider", f)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, u)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share PDF"))
                }
            }.start() else {
                val uris = ArrayList<Uri>(doc.pages.indices.map { FileProvider.getUriForFile(this, "$packageName.provider", doc.page(this, it)) })
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg")
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share pictures"))
            }
        }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        when (req) {
            1 -> Capture.last()?.let { Capture.edit(this, arrayListOf(Uri.fromFile(it).toString()), doc.id) }
            2 -> Capture.edit(this, Capture.urisFrom(data), doc.id)
        }
    }

    @Suppress("unused")
    private val g = Gravity.CENTER
}
