package com.ridetrackpro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector

/** Kutu koordinatları dik görüntüye göre 0..1 aralığındadır. */
class Found(val label: String, val box: RectF)

/** Telefonda çalışan nesne tanıma; görüntü dışarı gönderilmez. */
class Detector(context: Context) {
    private val names = mapOf(
        "person" to "Yaya", "bicycle" to "Bisiklet", "car" to "Araba", "motorcycle" to "Motosiklet",
        "bus" to "Otobüs", "truck" to "Kamyon", "traffic light" to "Trafik ışığı", "stop sign" to "DUR tabelası",
        "dog" to "Köpek", "cat" to "Kedi"
    )

    private val engine = ObjectDetector.createFromOptions(
        context,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("model.tflite").build())
            .setRunningMode(RunningMode.IMAGE)
            .setScoreThreshold(0.45f)
            .setMaxResults(8)
            .build()
    )

    fun detect(frame: ImageProxy): List<Found> {
        val full = frame.toBitmap()
        val crop = frame.cropRect
        val turn = Matrix().apply { postRotate(frame.imageInfo.rotationDegrees.toFloat()) }
        val upright = Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height(), turn, true)
        val width = upright.width.toFloat()
        val height = upright.height.toFloat()
        return engine.detect(BitmapImageBuilder(upright).build()).detections().mapNotNull { d ->
            val name = names[d.categories().firstOrNull()?.categoryName()] ?: return@mapNotNull null
            val b = d.boundingBox()
            Found(name, RectF(b.left / width, b.top / height, b.right / width, b.bottom / height))
        }
    }

    fun close() = engine.close()
}
