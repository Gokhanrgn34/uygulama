package com.ridetrackpro

import android.Manifest
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.media.ToneGenerator
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.util.Rational
import android.view.Surface
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.effects.OverlayEffect
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.min

/** Kamera görüntüsünün sol üst köşesine sürüş bilgilerini yazarak video kaydeder. */
class VideoActivity : ComponentActivity() {
    private class Info(val speed: String, val distance: String, val small: List<String>)

    @Volatile private var found: List<Found> = emptyList()
    @Volatile private var arrow: Pair<Float, String>? = null
    @Volatile private var vision = true
    @Volatile private var signs = true
    @Volatile private var eventUntil = 0L
    private val lastWarn = HashMap<String, Long>()
    private var speech: TextToSpeech? = null
    private var tone: ToneGenerator? = null

    /** Aynı uyarı 15 saniyede bir verilir. */
    private fun checkSigns(list: List<Found>) {
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        if (!ui.getBoolean("signWarn", true) || TrackingService.ride == null) return
        if (ui.getBoolean("warnStop", true) && list.any { it.label == "DUR tabelası" }) warn("stop", "DUR tabelası")
        if (ui.getBoolean("warnRed", true) && list.any { it.label.contains("kırmızı yanıyor") }) warn("red", "Kırmızı ışık")
        if (ui.getBoolean("warnLimit", true)) {
            val sign = list.mapNotNull { Regex("^Yazı: *(\\d{2,3}) *$").find(it.label)?.groupValues?.get(1)?.toIntOrNull() }
                .firstOrNull { it in 20..120 && it % 10 == 0 }
            if (sign != null && TrackingService.speedKmh > sign + 3) warn("limit", "Hız sınırı $sign, sınırı aşıyorsunuz")
        }
    }

    private fun warn(key: String, message: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - (lastWarn[key] ?: -20_000L) < 15_000) return
        lastWarn[key] = now
        handler.post {
            if (tone == null) tone = runCatching { ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 100) }.getOrNull()
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
            if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("warnSpeak", true)) {
                if (speech == null) speech = TextToSpeech(this) { s ->
                    if (s == TextToSpeech.SUCCESS) { speech?.language = Locale("tr", "TR"); speech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "w") }
                } else speech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "w")
            }
            toast("⚠ $message")
        }
    }
    private val analyzer = Executors.newSingleThreadExecutor()
    private var detector: Detector? = null

    @Volatile private var info = Info("0 km/sa", "0.00 km", emptyList())
    private val handler = Handler(Looper.getMainLooper())
    private val drawThread = HandlerThread("overlay")
    private var effect: OverlayEffect? = null
    private var capture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private lateinit var preview: PreviewView
    private lateinit var button: Button

    private val refresh = object : Runnable {
        override fun run() {
            info = snapshot()
            arrow = Destination.guide(this@VideoActivity)?.let { g ->
                g.first?.let { it to Destination.distanceText(g.second) }
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun snapshot(): Info {
        val clock = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).format(Date())
        val r = TrackingService.ride ?: return Info("-- km/sa", "Sürüş kaydı kapalı", listOf(clock))
        fun n(v: Double, d: Int = 1) = String.format(Locale.US, "%.${d}f", v)
        val s = r.seconds
        val small = mutableListOf(
            "Süre " + String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60),
            "Ort ${n(r.avgKmh)}  •  Maks ${n(r.maxKmh)} km/sa"
        )
        TrackingService.altitude?.let { small.add("Rakım ${n(it, 0)} m  •  Tırmanış ${n(r.ascent, 0)} m") }
        TrackingService.slope?.let { small.add("Eğim %${n(it)}") }
        small.add(clock)
        if (android.os.SystemClock.elapsedRealtime() < eventUntil) {
            val here = r.points.lastOrNull()
            small.add("● OLAY ANI" + (here?.let { String.format(Locale.US, "  %.5f, %.5f", it.lat, it.lon) } ?: ""))
        }
        val fresh = android.os.SystemClock.elapsedRealtime() - TrackingService.fixAt <= 5000
        val speed = if (fresh) n(TrackingService.speedKmh, 0) else "--"
        return Info("$speed km/sa", "${n(r.meters / 1000, 2)} km", small)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        drawThread.start()
        val root = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview)
        button = Button(this).apply {
            text = "KAYDI BAŞLAT"
            isEnabled = false
            setOnClickListener { toggle() }
        }
        val bottom = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bottom.bottomMargin = (48 * resources.displayMetrics.density).toInt()
        root.addView(button, bottom)
        val ride = Button(this)
        fun label() { ride.text = if (TrackingService.ride == null) "SÜRÜŞÜ BAŞLAT" else "SÜRÜŞÜ BİTİR" }
        fun send(action: String) {
            val intent = Intent(this, TrackingService::class.java).setAction(action)
            if (action == TrackingService.START) startForegroundService(intent) else startService(intent)
            handler.postDelayed({ label() }, 500)
        }
        ride.setOnClickListener {
            if (TrackingService.ride != null) {
                AlertDialog.Builder(this).setMessage("Sürüş bitirilip kaydedilsin mi?")
                    .setPositiveButton("Bitir") { _, _ -> send(TrackingService.STOP) }
                    .setNegativeButton("Devam et", null).show()
            } else if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
                toast("Konum izni için sürüşü önce SÜRÜŞ ekranından başlatın")
            } else send(TrackingService.START)
        }
        label()
        val top = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        top.bottomMargin = (110 * resources.displayMetrics.density).toInt()
        root.addView(ride, top)
        val eye = Button(this).apply { text = "NESNE TANIMA: AÇIK" }
        eye.setOnClickListener {
            vision = !vision
            found = emptyList()
            eye.text = if (vision) "NESNE TANIMA: AÇIK" else "NESNE TANIMA: KAPALI"
        }
        val corner = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        corner.topMargin = (40 * resources.displayMetrics.density).toInt()
        val board = Button(this).apply { text = "LEVHA/IŞIK: AÇIK" }
        board.setOnClickListener {
            signs = !signs
            found = emptyList()
            board.text = if (signs) "LEVHA/IŞIK: AÇIK" else "LEVHA/IŞIK: KAPALI"
        }
        val incident = Button(this).apply {
            text = "OLAY ANI"
            setTextColor(Color.RED)
            setOnClickListener { saveIncident() }
        }
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(eye)
            addView(board)
            addView(incident)
        }
        root.addView(menu, corner)
        setContentView(root)

        val wanted = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT <= 28) wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val missing = wanted.filter { !granted(it) }
        if (missing.isEmpty()) startCamera() else requestPermissions(missing.toTypedArray(), 1)
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    @Deprecated("Basit izin akışı")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val storageOk = Build.VERSION.SDK_INT > 28 || granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (granted(Manifest.permission.CAMERA) && storageOk) startCamera()
        else { toast("Video için kamera izni gerekli"); finish() }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val view = Preview.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                            .build()
                    ).build()
                view.setSurfaceProvider(preview.surfaceProvider)
                val recorder = Recorder.Builder()
                    .setAspectRatio(AspectRatio.RATIO_16_9)
                    .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
                    .build()
                val video = VideoCapture.withOutput(recorder)
                val overlay = OverlayEffect(
                    CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE, 0, Handler(drawThread.looper)
                ) { toast("Yazı katmanında hata") }
                overlay.setOnDrawListener { frame ->
                    val canvas = frame.overlayCanvas
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    // Tampon yan duruyor olabilir: çizimi son videoda dik olacak şekilde döndür
                    val crop = frame.cropRect
                    val turned = frame.rotationDegrees % 180 != 0
                    val width = (if (turned) crop.height() else crop.width()).toFloat()
                    val height = (if (turned) crop.width() else crop.height()).toFloat()
                    val matrix = Matrix()
                    matrix.postTranslate(-width / 2, -height / 2)
                    matrix.postRotate(-frame.rotationDegrees.toFloat())
                    matrix.postTranslate(crop.exactCenterX(), crop.exactCenterY())
                    canvas.setMatrix(matrix)
                    drawFound(canvas, width, height)
                    drawArrow(canvas, width, height)
                    drawInfo(canvas, min(width, height))
                    true
                }
                val port = ViewPort.Builder(Rational(9, 16), Surface.ROTATION_0).build()
                val group = UseCaseGroup.Builder().setViewPort(port).addUseCase(view).addUseCase(video).addEffect(overlay).build()
                val analysis = ImageAnalysis.Builder()
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                            .build()
                    ).build()
                analysis.setAnalyzer(analyzer) { frame ->
                    try {
                        if (vision || signs) {
                            val engine = detector ?: Detector(applicationContext).also { detector = it }
                            val result = engine.detect(frame, vision, signs)
                            found = result
                            checkSigns(result)
                        } else {
                            found = emptyList()
                        }
                    } catch (e: Throwable) {
                        signs = false
                        vision = false
                        found = emptyList()
                        handler.post { toast("Nesne tanıma bu telefonda çalışmadı: ${e.javaClass.simpleName}") }
                    } finally {
                        frame.close()
                    }
                }
                provider.unbindAll()
                val withVision = UseCaseGroup.Builder().setViewPort(port).addUseCase(view)
                    .addUseCase(video).addUseCase(analysis).addEffect(overlay).build()
                try {
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, withVision)
                } catch (e: IllegalArgumentException) {
                    // Bazı telefonlar üç akışı birden desteklemez: tanıma olmadan devam et
                    provider.unbindAll()
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
                    toast("Bu telefonda nesne tanıma kullanılamıyor")
                }
                effect = overlay
                capture = video
                button.isEnabled = true
            } catch (e: Exception) {
                toast("Kamera açılamadı: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun drawFound(canvas: Canvas, width: Float, height: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = width * 0.035f
        for (item in found) {
            val b = RectF(item.box.left * width, item.box.top * height, item.box.right * width, item.box.bottom * height)
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#22FFD400")
            canvas.drawRect(b, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = width * 0.005f
            paint.color = Color.parseColor("#FFD400")
            canvas.drawRect(b, paint)
            paint.style = Paint.Style.FILL
            val x = b.left.coerceIn(0f, maxOf(0f, width - paint.measureText(item.label)))
            val y = maxOf(b.top - width * 0.012f, paint.textSize)
            paint.color = Color.parseColor("#99000000")
            canvas.drawRect(x, y - paint.textSize, x + paint.measureText(item.label), y + paint.textSize * 0.25f, paint)
            paint.color = Color.parseColor("#FFD400")
            canvas.drawText(item.label, x, y, paint)
        }
    }

    private fun drawArrow(canvas: Canvas, width: Float, height: Float) {
        val (angle, distance) = arrow ?: return
        val size = width * 0.11f
        val x = width / 2
        val y = height * 0.68f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val shape = Path().apply {
            moveTo(0f, -size)
            lineTo(size * 0.75f, size * 0.7f)
            lineTo(0f, size * 0.3f)
            lineTo(-size * 0.75f, size * 0.7f)
            close()
        }
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        paint.color = Color.parseColor("#DD3E8BFF")
        canvas.drawPath(shape, paint)
        canvas.restore()
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = width * 0.045f
        paint.setShadowLayer(6f, 0f, 0f, Color.BLACK)
        canvas.drawText("Hedef $distance (kuş uçuşu)", x, y + size * 1.6f, paint)
    }

    private fun saveIncident() {
        eventUntil = android.os.SystemClock.elapsedRealtime() + 10_000
        val image = preview.bitmap ?: return toast("Fotoğraf alınamadı")
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "olay-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/RideTrackPro")
        }
        val ok = runCatching {
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }.isSuccess
        toast(if (ok) "Olay fotoğrafı galeriye kaydedildi" else "Fotoğraf kaydedilemedi")
    }

    private fun drawInfo(canvas: Canvas, base: Float) {
        val now = info
        val big = base * 0.075f
        val little = base * 0.032f
        val pad = base * 0.03f
        val margin = base * 0.012f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Kutu genişliği en uzun satıra göre ölçülür, yazı dışarı taşmaz
        paint.textSize = big
        var widest = maxOf(paint.measureText(now.speed), paint.measureText(now.distance))
        paint.textSize = little
        for (line in now.small) widest = maxOf(widest, paint.measureText(line))
        paint.color = Color.parseColor("#88000000")
        val boxHeight = pad * 2 + big * 2.3f + now.small.size * little * 1.35f
        canvas.translate(margin, margin)
        canvas.drawRoundRect(RectF(0f, 0f, widest + pad * 2, boxHeight), pad, pad, paint)
        paint.color = Color.WHITE
        var y = pad * 0.5f + big
        paint.textSize = big
        canvas.drawText(now.speed, pad, y, paint)
        y += big * 1.1f
        paint.color = Color.parseColor("#7FB2FF")
        paint.textSize = if (now.small.size > 1) big else little * 1.4f
        canvas.drawText(now.distance, pad, y, paint)
        paint.color = Color.WHITE
        paint.textSize = little
        y += little * 0.5f
        for (line in now.small) {
            y += little * 1.35f
            canvas.drawText(line, pad, y, paint)
        }
    }

    private fun toggle() {
        recording?.let { it.stop(); recording = null; return }
        val video = capture ?: return
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ridetrack-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RideTrackPro")
        }
        val options = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values).build()
        try {
            var pending = video.output.prepareRecording(this, options)
            if (granted(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
            recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    recording = null
                    button.text = "KAYDI BAŞLAT"
                    toast(if (event.hasError()) "Video kaydında hata (${event.error})" else "Video galeriye kaydedildi")
                }
            }
            button.text = "KAYDI BİTİR"
        } catch (e: SecurityException) {
            toast("İzin eksik: ${e.message}")
        }
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        recording?.stop()
        recording = null
        super.onPause()
    }

    override fun onDestroy() {
        effect?.close()
        analyzer.execute { detector?.close() }
        analyzer.shutdown()
        speech?.shutdown()
        tone?.release()
        drawThread.quitSafely()
        super.onDestroy()
    }
}
