package tv.haier.ambilight

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private lateinit var metrics: TextView
    private val cells = ArrayList<android.view.View>()
    private val requestCapture = 4104

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 12, 20, 12)
        }
        root.addView(TextView(this).apply {
            text = "HAIER AMBILIGHT — ТЕСТ 0.4"
            textSize = 21f
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Облегчённый режим: кадры обрабатываются в памяти, без записи PNG во время видео."
            textSize = 13f
            setPadding(0, 5, 0, 8)
        })
        preview = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        metrics = TextView(this).apply { text = "Нет сохранённого кадра"; textSize = 14f }
        root.addView(metrics)
        status = TextView(this).apply {
            text = "Нажми «Начать тест»"
            textSize = 14f
            setPadding(0, 4, 0, 8)
        }
        root.addView(status)

        val grid = GridLayout(this).apply { columnCount = 23; rowCount = 6 }
        repeat(138) {
            val v = android.view.View(this).apply {
                background = GradientDrawable().apply { setColor(Color.DKGRAY); cornerRadius = 5f }
            }
            cells.add(v)
            grid.addView(v, GridLayout.LayoutParams().apply {
                width = 0; height = 10
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(2, 2, 2, 2)
            })
        }
        root.addView(grid)

        root.addView(Button(this).apply {
            text = "Начать новый тест"
            setOnClickListener {
                val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(mgr.createScreenCaptureIntent(), requestCapture)
            }
        })
        root.addView(Button(this).apply {
            text = "Показать последний сохранённый кадр"
            setOnClickListener { showSavedFrame() }
        })
        root.addView(Button(this).apply {
            text = "Остановить захват"
            setOnClickListener { stopService(Intent(this@MainActivity, CaptureService::class.java)); status.text = "Захват остановлен" }
        })
        setContentView(root)
        showSavedFrame()
    }

    override fun onStart() {
        super.onStart()
        // Returning from YouTube freezes capture and writes only one final snapshot.
        startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_FREEZE))
        window.decorView.postDelayed({ showSavedFrame() }, 500)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.ACTION_START
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(i)
            status.text = "Захват запущен. Нажми Home и открой YouTube."
        } else if (requestCode == requestCapture) status.text = "Разрешение не предоставлено"
    }

    private fun showSavedFrame() {
        val image = File(cacheDir, "ambilight_snapshot.png")
        val rgbFile = File(cacheDir, "ambilight_snapshot.rgb")
        val metaFile = File(cacheDir, "ambilight_snapshot.txt")
        if (!image.exists() || !rgbFile.exists() || !metaFile.exists()) return
        try {
            BitmapFactory.decodeFile(image.absolutePath)?.let { preview.setImageBitmap(it) }
            val rgb = rgbFile.readBytes()
            for (i in 0 until minOf(138, cells.size)) {
                if (i * 3 + 2 >= rgb.size) break
                val r = rgb[i * 3].toInt() and 255
                val g = rgb[i * 3 + 1].toInt() and 255
                val b = rgb[i * 3 + 2].toInt() and 255
                cells[i].background = GradientDrawable().apply {
                    setColor(Color.rgb(r, g, b)); cornerRadius = 5f
                }
            }
            val m = metaFile.readText().split("|")
            val fps = m.getOrNull(0) ?: "?"
            val black = m.getOrNull(1) == "1"
            val time = m.getOrNull(2) ?: "?"
            val avg = m.getOrNull(3) ?: "?"
            metrics.text = "FPS перед остановкой: $fps • Средняя яркость: $avg • Кадр: $time"
            status.text = if (black) "Сохранён почти чёрный кадр." else "Сохранён не чёрный кадр. Проверь, что на нём видео YouTube."
            status.setTextColor(if (black) Color.rgb(255,170,60) else Color.rgb(90,210,120))
        } catch (e: Exception) {
            status.text = "Ошибка чтения результата: ${e.message}"
        }
    }
}
