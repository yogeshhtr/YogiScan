package com.yogi.scan

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File

/** Taking a photo with the phone's own camera app (no camera permission needed). */
object Capture {
    fun start(a: Activity, code: Int): File? {
        val f = File(File(a.cacheDir, "shots").also { it.mkdirs() }, "shot_" + System.currentTimeMillis() + ".jpg")
        val uri = FileProvider.getUriForFile(a, a.packageName + ".provider", f)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(i, code)
            Store.setStr("last_shot", f.absolutePath)
            f
        } catch (_: Exception) {
            a.toast("No camera app found")
            null
        }
    }

    /** the photo just taken (survives the app being closed while the camera was open) */
    fun last(): File? = Store.str("last_shot").takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.exists() && it.length() > 0 }

    fun pickPhotos(a: Activity, code: Int) {
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), code)
        } catch (_: Exception) {
            a.toast("No photo picker found")
        }
    }

    fun urisFrom(data: Intent?): ArrayList<String> {
        val out = ArrayList<String>()
        data?.clipData?.let { c -> for (i in 0 until c.itemCount) out.add(c.getItemAt(i).uri.toString()) }
        if (out.isEmpty()) data?.data?.let { out.add(it.toString()) }
        return out
    }

    /** opens the editor for photos; [doc] = add them to that document */
    fun edit(a: Activity, uris: ArrayList<String>, doc: String?) {
        if (uris.isEmpty()) return
        a.startActivity(Intent(a, EditActivity::class.java).putStringArrayListExtra("uris", uris).putExtra("doc", doc))
    }
}

/** Step 1: place the corners. Step 2: choose how the page looks. Then save, or add another page. */
class EditActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var uris = ArrayList<String>()
    private var index = 0
    private var docId: String? = null
    private var photo: Bitmap? = null
    private var corners: MutableList<PointF> = ArrayList()
    private var flat: Bitmap? = null
    private var shown: Bitmap? = null
    private var filterNo = Store.int("filter", 1)
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        setContentView(root)
        uris = intent.getStringArrayListExtra("uris") ?: ArrayList()
        docId = intent.getStringExtra("doc")
        if (uris.isEmpty()) { finish(); return }
        loadCurrent()
    }

    private fun waiting(msg: String) {
        root.removeAllViews()
        root.addView(label(msg, 15f, C.SUB).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun loadCurrent() {
        waiting("Finding the page…")
        val u = Uri.parse(uris[index])
        Thread {
            val b = try { Engine.load(this, u) } catch (_: Throwable) { null }
            val c = b?.let { try { Engine.detect(it) } catch (_: Throwable) { Engine.inset(it.width, it.height) } }
            h.post {
                if (b == null || c == null) { toast("Can't open this picture"); next(); return@post }
                photo = b
                corners = c.toMutableList()
                cropScreen()
            }
        }.start()
    }

    private fun bar(): LinearLayout = hbox().apply {
        setBackgroundColor(0xEE0E1214.toInt())
        setPadding(dp(8), dp(10), dp(8), dp(22))
    }

    private fun tool(icon: String, name: String, f: () -> Unit): View = vbox().apply {
        gravity = Gravity.CENTER
        addView(label(icon, 20f, Color.WHITE).apply { gravity = Gravity.CENTER })
        addView(label(name, 11f, C.SUB).apply { gravity = Gravity.CENTER })
        setPadding(dp(6), dp(4), dp(6), dp(4))
        setOnClickListener { if (!busy) f() }
    }

    private fun heading(t: String): TextView = label(t, 16f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(34), 0, dp(8))
        setBackgroundColor(0xEE0E1214.toInt())
    }

    // ===================================================================== step 1: corners

    private fun cropScreen() {
        root.removeAllViews()
        val col = vbox()
        col.addView(heading(if (uris.size > 1) "Page ${index + 1} of ${uris.size} · drag the corners" else "Drag the corners to the page edges"))
        val cv = CropView(this)
        cv.bitmap = photo
        cv.corners = corners
        col.addView(cv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val b = bar()
        b.addView(tool("↺", "Rotate") {
            val p = photo ?: return@tool
            photo = Engine.rotate(p, 90)
            photo?.let { corners = Engine.detect(it).toMutableList() }
            cropScreen()
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(tool("⛶", "Whole photo") {
            val p = photo ?: return@tool
            corners = mutableListOf(PointF(0f, 0f), PointF(p.width.toFloat(), 0f), PointF(p.width.toFloat(), p.height.toFloat()), PointF(0f, p.height.toFloat()))
            cv.corners = corners
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(tool("✨", "Auto") {
            val p = photo ?: return@tool
            corners = Engine.detect(p).toMutableList()
            cv.corners = corners
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(button("Next  ›") { corners = cv.corners; straighten() }, LinearLayout.LayoutParams(0, WRAP, 1.4f).apply { leftMargin = dp(8) })
        col.addView(b)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ===================================================================== step 2: look

    private fun straighten() {
        val p = photo ?: return
        waiting("Straightening…")
        busy = true
        Thread {
            val f = try { Engine.warp(p, corners) } catch (_: Throwable) { null }
            h.post {
                busy = false
                if (f == null) { toast("Not enough memory for this photo"); cropScreen(); return@post }
                flat?.recycle()
                flat = f
                lookScreen()
                applyFilter(filterNo)
            }
        }.start()
    }

    private lateinit var preview: ImageView
    private lateinit var chips: LinearLayout

    private fun lookScreen() {
        root.removeAllViews()
        val col = vbox()
        col.addView(heading("Choose a look"))
        preview = ImageView(this)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER
        preview.setPadding(dp(14), dp(8), dp(14), dp(8))
        col.addView(preview, LinearLayout.LayoutParams(MATCH, 0, 1f))
        chips = hbox()
        chips.setPadding(dp(12), dp(6), dp(12), 0)
        drawChips()
        col.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setBackgroundColor(0xEE0E1214.toInt()); addView(chips) })
        val b = bar()
        b.addView(tool("‹", "Corners") { cropScreen() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(tool("↺", "Rotate") {
            val f = flat ?: return@tool
            flat = Engine.rotate(f, 90)
            applyFilter(filterNo)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(tool("＋", if (index < uris.size - 1) "Next page" else "Add page") { save(addMore = true) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        b.addView(button("✓  Save") { save(addMore = false) }, LinearLayout.LayoutParams(0, WRAP, 1.4f).apply { leftMargin = dp(8) })
        col.addView(b)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun drawChips() {
        chips.removeAllViews()
        for ((i, n) in Engine.FILTERS.withIndex()) chips.addView(chip(n, i == filterNo) { applyFilter(i) })
    }

    private fun applyFilter(i: Int) {
        val f = flat ?: return
        filterNo = i
        Store.setInt("filter", i)
        drawChips()
        busy = true
        preview.alpha = 0.5f
        Thread {
            val out = try { Engine.filter(f, i) } catch (_: Throwable) { f }
            h.post {
                busy = false
                preview.alpha = 1f
                if (shown != null && shown !== flat && shown !== out) shown?.recycle()
                shown = out
                preview.setImageBitmap(out)
            }
        }.start()
    }

    // ===================================================================== saving

    private fun save(addMore: Boolean) {
        val out = shown ?: return
        busy = true
        waiting("Saving…")
        Thread {
            val tmp = File(cacheDir, "page_" + System.currentTimeMillis() + ".jpg")
            Engine.save(out, tmp)
            val d = docId?.let { Docs.get(it) } ?: Docs.create()
            Docs.addPage(this, d, tmp)
            docId = d.id
            h.post {
                busy = false
                when {
                    index < uris.size - 1 -> { index++; loadCurrent() }
                    addMore -> Capture.start(this, 1)
                    else -> finishWith(d.id)
                }
            }
        }.start()
    }

    private fun next() {
        if (index < uris.size - 1) { index++; loadCurrent() } else docId?.let { finishWith(it) } ?: finish()
    }

    private fun finishWith(id: String) {
        startActivity(Intent(this, DocActivity::class.java).putExtra("id", id))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 1) return
        val f = Capture.last()
        if (res == RESULT_OK && f != null) {
            uris = arrayListOf(Uri.fromFile(f).toString())
            index = 0
            loadCurrent()
        } else docId?.let { finishWith(it) } ?: finish()
    }
}
