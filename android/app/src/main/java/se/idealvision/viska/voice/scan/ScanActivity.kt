package se.idealvision.viska.voice.scan

import se.idealvision.viska.voice.R
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import se.idealvision.viska.voice.settings.PairActivity
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen QR scanner for pairing. Uses CameraX for preview/analysis and ZXing (pure Java, no Google
 * Play Services) for decoding. The first code that parses as a pairing link stops the camera and opens
 * [PairActivity] with the link, exactly like the deep link. Decoded content is never logged.
 */
class ScanActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private lateinit var previewView: PreviewView
    private lateinit var messageView: TextView
    private lateinit var torchButton: Button
    private lateinit var executor: ExecutorService
    private var camera: Camera? = null
    private var provider: ProcessCameraProvider? = null
    private val finished = AtomicBoolean(false)
    private var torchOn = false
    private var lastDecodeMs = 0L

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else showDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newSingleThreadExecutor()
        enableEdgeToEdge()
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        // Edge-to-edge is enforced on Android 15+: keep the message and buttons clear of the system bars.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        if (hasCamera()) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    override fun onDestroy() {
        provider?.unbindAll()
        executor.shutdown()
        super.onDestroy()
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showDenied() {
        root.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        col.addView(TextView(this).apply {
            text = getString(R.string.scanner_denied)
            setTextColor(Color.WHITE)
            textSize = 16f
        })
        col.addView(Button(this).apply {
            text = getString(R.string.open_app_settings)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        })
        col.addView(Button(this).apply { text = getString(R.string.cancel); setOnClickListener { finish() } })
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun onRestart() {
        super.onRestart()
        // Back from app settings with the permission granted.
        if (hasCamera() && camera == null) startCamera()
    }

    private fun buildScannerUi() {
        root.removeAllViews()
        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        root.addView(FrameOverlay(this), FrameLayout.LayoutParams(-1, -1))

        val hint = TextView(this).apply {
            text = getString(R.string.scanner_hint)
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            setPadding(dp(24), dp(48), dp(24), 0)
        }
        root.addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        messageView = TextView(this).apply {
            text = getString(R.string.scanner_not_pairing)
            setTextColor(Color.WHITE)
            setBackgroundColor(0xE6A3242F.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = View.GONE
        }
        root.addView(messageView, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(120) })

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        torchButton = Button(this).apply {
            text = getString(R.string.flashlight)
            isEnabled = false
            setOnClickListener {
                torchOn = !torchOn
                camera?.cameraControl?.enableTorch(torchOn)
                text = if (torchOn) getString(R.string.flashlight_on) else getString(R.string.flashlight)
            }
        }
        bar.addView(torchButton)
        bar.addView(Button(this).apply { text = getString(R.string.cancel); setOnClickListener { finish() } })
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun startCamera() {
        buildScannerUi()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = try { future.get() } catch (e: Exception) { showError(); return@addListener }
            provider = p
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                        ).build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(executor) { analyse(it) }
            try {
                p.unbindAll()
                camera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                torchButton.isEnabled = camera?.cameraInfo?.hasFlashUnit() == true
            } catch (e: Exception) {
                showError()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun showError() {
        android.widget.Toast.makeText(this, getString(R.string.camera_start_failed), android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    /** Runs on the analysis thread. Decodes at most about six frames per second. */
    private fun analyse(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (finished.get() || now - lastDecodeMs < DECODE_INTERVAL_MS) return
            lastDecodeMs = now
            val plane = image.planes[0]
            val w = image.width
            val h = image.height
            val buf = plane.buffer
            val stride = plane.rowStride
            val y = ByteArray(buf.remaining())
            buf.get(y)
            val text = QrDecoder.decode(y, w, h, stride) ?: return
            when (val r = QrDecoder.classify(text)) {
                is QrDecoder.Result.Pairing -> if (finished.compareAndSet(false, true)) {
                    runOnUiThread { onPairingFound(r.raw) }
                }
                QrDecoder.Result.NotPairing -> runOnUiThread { showNotPairing() }
            }
        } finally {
            image.close()
        }
    }

    private fun showNotPairing() {
        messageView.visibility = View.VISIBLE
        messageView.removeCallbacks(hideMessage)
        messageView.postDelayed(hideMessage, 2500)
    }

    private val hideMessage = Runnable { messageView.visibility = View.GONE }

    private fun onPairingFound(raw: String) {
        provider?.unbindAll()
        camera = null
        vibrate()
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(raw), this, PairActivity::class.java))
        finish()
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        v?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    companion object {
        private const val DECODE_INTERVAL_MS = 150L
    }
}

/** Dimmed background with a clear square window marking where to hold the code. */
private class FrameOverlay(context: Context) : View(context) {
    private val dim = Paint().apply { color = 0x88000000.toInt() }
    private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFA4B16.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f * resources.displayMetrics.density
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onDraw(canvas: Canvas) {
        val side = minOf(width, height) * 0.7f
        val r = RectF((width - side) / 2, (height - side) / 2, (width + side) / 2, (height + side) / 2)
        val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        canvas.drawRoundRect(r, 24f, 24f, clear)
        canvas.restoreToCount(save)
        canvas.drawRoundRect(r, 24f, 24f, stroke)
    }
}
