package com.yogi.scan

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Home: scan or import, and every scanned document. */
class MainActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.BG
        val sv = ScrollView(this)
        sv.setBackgroundColor(C.BG)
        col = vbox()
        col.setPadding(0, dp(28), 0, dp(30))
        sv.addView(col)
        setContentView(sv)
        // photos shared to Yogi Scan from the gallery or WhatsApp
        val shared = when (intent?.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)?.let { arrayListOf(it.toString()) }
            Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.map { it.toString() }?.let { ArrayList(it) }
            else -> null
        }
        if (!shared.isNullOrEmpty()) Capture.edit(this, shared, null)
    }

    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun draw() {
        col.removeAllViews()
        col.addView(label("Yogi Scan", 30f, C.TEXT, true).apply { setPadding(dp(20), dp(4), dp(20), 0) })
        col.addView(label("Papers to clean PDFs, right on your phone", 13f, C.SUB).apply { setPadding(dp(20), 0, dp(20), dp(12)) })
        val big = card(0xFF15302A.toInt())
        big.addView(label("📷", 40f).apply { gravity = Gravity.CENTER })
        big.addView(label("Scan a document", 18f, C.TEXT, true).apply { gravity = Gravity.CENTER })
        big.addView(label("Citizenship, certificates, bills, forms, notes…", 13f, C.SUB).apply { gravity = Gravity.CENTER })
        big.setPadding(dp(16), dp(22), dp(16), dp(22))
        big.setOnClickListener { Capture.start(this, 1) }
        col.addView(big)
        col.addView(button("🖼  Import photos", C.CARD2, C.TEXT) { Capture.pickPhotos(this, 2) }.lin(l = dp(14), r = dp(14), t = dp(4), b = dp(8)))

        val docs = Docs.all()
        if (docs.isEmpty()) {
            col.addView(label("Tips: put the paper on a darker table, fill the photo with it, and avoid strong shadows. " +
                "Yogi Scan finds the edges, straightens the page and makes the text crisp.", 13f, C.SUB).apply { setPadding(dp(22), dp(14), dp(22), 0) })
            return
        }
        col.addView(label("DOCUMENTS · ${docs.size}", 12f, C.SUB, true).apply { setPadding(dp(22), dp(14), dp(22), dp(4)) })
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        for (d in docs) {
            val c = card()
            val r = hbox()
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.background = rounded(0xFFFFFFFF.toInt(), dpf(8f))
            iv.clipToOutline = true
            r.addView(iv, LinearLayout.LayoutParams(dp(56), dp(76)))
            if (d.pages.isNotEmpty()) {
                val f = d.page(this, 0)
                Thread {
                    val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 8 })
                    h.post { if (b != null) iv.setImageBitmap(b) }
                }.start()
            }
            val mid = vbox()
            mid.addView(label(d.name, 16f, C.TEXT, true).apply { maxLines = 2 })
            mid.addView(label("${d.pages.size} page" + (if (d.pages.size == 1) "" else "s") + " · " + fmt.format(Date(d.created)), 12f, C.SUB))
            r.addView(mid.lin(0, WRAP, 1f, l = dp(14)))
            r.addView(label("›", 22f, C.SUB))
            c.addView(r)
            c.setOnClickListener { startActivity(Intent(this, DocActivity::class.java).putExtra("id", d.id)) }
            col.addView(c)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK) return
        when (req) {
            1 -> Capture.last()?.let { Capture.edit(this, arrayListOf(Uri.fromFile(it).toString()), null) }
            2 -> Capture.edit(this, Capture.urisFrom(data), null)
        }
    }
}
