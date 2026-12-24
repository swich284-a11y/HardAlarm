package com.hardalarm.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

class BarcodeRegisterActivity : AppCompatActivity() {

    private lateinit var appTheme: AppTheme
    private lateinit var previewView: PreviewView
    private lateinit var torchBtn: TextView
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var captured = false
    private var boundCamera: Camera? = null
    private var torchEnabled = false

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else {
            Toast.makeText(this, "Нужно разрешение на камеру", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appTheme = ThemeManager.current(this)
        applyThemeSystemBars(appTheme)

        val frame = FrameLayout(this)
        frame.addView(
            GlowBackground(this, appTheme),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.applySystemBarInsets(dp(20), dp(16), dp(20), dp(24))

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        topRow.addView(TextView(this).apply {
            text = "←"
            setTextColor(appTheme.text)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surface, 14, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
            setOnClickListener { finish() }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(labelCaps("ПРИВЯЗКА ПРЕДМЕТА", appTheme.accent, 10.5f))
        titleCol.addView(TextView(this).apply {
            text = "Наведи на штрих-код или QR"
            setTextColor(appTheme.text)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        })
        topRow.addView(titleCol)

        torchBtn = TextView(this).apply {
            text = "🔦"
            textSize = 18f
            gravity = Gravity.CENTER
            background = roundedDrawable(appTheme.surface, 14, appTheme.stroke, 1)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            visibility = View.GONE
            setOnClickListener {
                torchEnabled = !torchEnabled
                boundCamera?.cameraControl?.enableTorch(torchEnabled)
                background = roundedDrawable(
                    if (torchEnabled) appTheme.accentSoft else appTheme.surface,
                    14,
                    if (torchEnabled) appTheme.accent else appTheme.stroke,
                    1
                )
            }
        }
        topRow.addView(torchBtn)
        root.addView(topRow)

        root.addView(TextView(this).apply {
            text = "Например, тюбик пасты, шампунь или банку кофе — чтобы утром пришлось встать с кровати."
            setTextColor(appTheme.muted)
            textSize = 13f
            setPadding(0, 0, 0, dp(14))
        })

        val previewFrame = FrameLayout(this).apply {
            background = roundedDrawable(appTheme.surface, 24, appTheme.stroke, 2)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            clipRoundedCorners(20)
        }
        previewFrame.addView(previewView)
        root.addView(previewFrame)

        frame.addView(
            root,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(frame)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val scanner = BarcodeScanning.getClient()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor) { imageProxy: ImageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage != null && !captured) {
                        val img = InputImage.fromMediaImage(
                            mediaImage,
                            imageProxy.imageInfo.rotationDegrees
                        )
                        scanner.process(img)
                            .addOnSuccessListener { list ->
                                val raw = list.firstOrNull()?.rawValue?.trim()
                                if (!raw.isNullOrEmpty() && !captured) {
                                    captured = true
                                    runOnUiThread {
                                        val res = Intent().putExtra(EXTRA_SCANNED_CODE, raw)
                                        setResult(RESULT_OK, res)
                                        finish()
                                    }
                                }
                            }
                            .addOnCompleteListener { imageProxy.close() }
                    } else {
                        imageProxy.close()
                    }
                }

                provider.unbindAll()
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                boundCamera = cam
                if (cam.cameraInfo.hasFlashUnit()) {
                    torchBtn.visibility = View.VISIBLE
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Не удалось запустить камеру: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SCANNED_CODE = "extra_scanned_code"
    }
}
