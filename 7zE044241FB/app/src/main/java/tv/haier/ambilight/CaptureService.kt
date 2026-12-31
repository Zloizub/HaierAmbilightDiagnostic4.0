package tv.haier.ambilight

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {
    companion object {
        const val ACTION_START = "tv.haier.ambilight.START"
        const val ACTION_FREEZE = "tv.haier.ambilight.FREEZE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL = "haier_capture"
        private const val W = 160
        private const val H = 90
        private const val LEDS = 138
    }
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val frozen = AtomicBoolean(true)
    private val lock = Any()
    private var latestPixels: IntArray? = null
    private var latestRgb: ByteArray? = null
    private var latestAvg = 0
    private var frameCount = 0
    private var fpsStart = System.currentTimeMillis()
    @Volatile private var fps = 0

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Screen capture test", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_FREEZE -> {
                frozen.set(true)
                saveSnapshot()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                frozen.set(false)
                startForeground(78, notification())
                val data = getData(intent) ?: run { stopSelf(); return START_NOT_STICKY }
                try {
                    val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projection = mgr.getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, 0), data)
                    projection?.registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() { frozen.set(true); saveSnapshot(); stopSelf() }
                    }, Handler(mainLooper))
                    startReader()
                } catch (_: Exception) { stopSelf() }
            }
            else -> {
                frozen.set(true)
                saveSnapshot()
            }
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun getData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_RESULT_DATA)

    private fun startReader() {
        worker = HandlerThread("HaierCapture").also { it.start() }
        handler = Handler(worker!!.looper)
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
        reader!!.setOnImageAvailableListener({ ir ->
            val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            img.use {
                if (!frozen.get()) {
                    try {
                        val pixels = toPixels(it)
                        val rgb = sampleZones(it)
                        var sum = 0L
                        for (c in pixels) sum += ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3
                        synchronized(lock) {
                            latestPixels = pixels
                            latestRgb = rgb
                            latestAvg = (sum / pixels.size).toInt()
                        }
                        frameCount++
                        val now = System.currentTimeMillis()
                        if (now - fpsStart >= 1000) {
                            fps = frameCount
                            frameCount = 0
                            fpsStart = now
                        }
                    } catch (_: Exception) {}
                }
            }
        }, handler)
        display = projection?.createVirtualDisplay(
            "HaierAmbilightDiagnostic", W, H, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
    }

    private fun saveSnapshot() {
        val pixels: IntArray
        val rgb: ByteArray
        val avg: Int
        synchronized(lock) {
            pixels = latestPixels?.copyOf() ?: return
            rgb = latestRgb?.copyOf() ?: return
            avg = latestAvg
        }
        try {
            val bitmap = Bitmap.createBitmap(pixels, W, H, Bitmap.Config.ARGB_8888)
            val imageFile = File(cacheDir, "ambilight_snapshot.png")
            FileOutputStream(imageFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 85, it) }
            bitmap.recycle()
            File(cacheDir, "ambilight_snapshot.rgb").writeBytes(rgb)
            val black = avg < 3
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            File(cacheDir, "ambilight_snapshot.txt").writeText("${fps}|${if (black) 1 else 0}|$time|$avg")
        } catch (_: Exception) {}
    }

    private fun toPixels(image: Image): IntArray {
        val p=image.planes[0]; val b=p.buffer
        val out=IntArray(W*H)
        for(y in 0 until H) for(x in 0 until W) {
            val o=y*p.rowStride+x*p.pixelStride
            if(o+2<b.limit()) {
                val r=b.get(o).toInt() and 255
                val g=b.get(o+1).toInt() and 255
                val bl=b.get(o+2).toInt() and 255
                out[y*W+x]=(0xff shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        return out
    }

    private fun sampleZones(image: Image): ByteArray {
        val p=image.planes[0]; val b=p.buffer
        val out=ByteArray(LEDS*3)
        val sides=listOf(Zone(44,0),Zone(25,1),Zone(44,2),Zone(25,3))
        var k=0
        for(z in sides) for(i in 0 until z.count) {
            val c=average(b,p.pixelStride,p.rowStride,z.side,i,z.count)
            out[k++]=c[0].toByte(); out[k++]=c[1].toByte(); out[k++]=c[2].toByte()
        }
        return out
    }
    private data class Zone(val count:Int,val side:Int)
    private fun average(b:ByteBuffer,ps:Int,rs:Int,side:Int,i:Int,count:Int):IntArray {
        val dx=W/5; val dy=H/5; val horizontal=side==0||side==2
        val start=i*(if(horizontal) W else H)/count
        val end=max(start+1,(i+1)*(if(horizontal) W else H)/count)
        val x0:Int;val x1:Int;val y0:Int;val y1:Int
        when(side) {
            0->{x0=start;x1=min(W,end);y0=0;y1=dy}
            1->{x0=W-dx;x1=W;y0=start;y1=min(H,end)}
            2->{x0=W-min(W,end);x1=W-start;y0=H-dy;y1=H}
            else->{x0=0;x1=dx;y0=H-min(H,end);y1=H-start}
        }
        var r=0L;var g=0L;var bl=0L;var n=0L;var y=y0
        while(y<y1){var x=x0;while(x<x1){
            val o=y*rs+x*ps
            if(o+2<b.limit()){r+=b.get(o).toInt() and 255;g+=b.get(o+1).toInt() and 255;bl+=b.get(o+2).toInt() and 255;n++}
            x+=3
        };y+=3}
        return if(n==0L) intArrayOf(0,0,0) else intArrayOf((r/n).toInt(),(g/n).toInt(),(bl/n).toInt())
    }

    private fun notification(): Notification {
        val n=if(Build.VERSION.SDK_INT>=26) Notification.Builder(this,CHANNEL) else Notification.Builder(this)
        return n.setContentTitle("Haier Ambilight test 0.4")
            .setContentText("Лёгкий захват; сохранение кадра только при возврате")
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
    }
    override fun onDestroy() {
        display?.release(); reader?.close(); projection?.stop(); worker?.quitSafely()
        super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
}
