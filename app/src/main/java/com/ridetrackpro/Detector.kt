package com.ridetrackpro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Tasks
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/** Kutu koordinatları dik görüntüye göre 0..1 aralığındadır. */
class Found(val label: String, val box: RectF)

/** Telefonda çalışan nesne ve tabela yazısı tanıma. Plakalar bilerek gösterilmez. */
class Detector(context: Context) {
    private val names = (
        "person:Yaya,bicycle:Bisiklet,car:Araba,motorcycle:Motosiklet,airplane:Uçak,bus:Otobüs,train:Tren," +
        "truck:Kamyon,boat:Tekne,traffic light:Trafik ışığı,fire hydrant:Yangın musluğu,stop sign:DUR tabelası," +
        "parking meter:Parkmetre,bench:Bank,bird:Kuş,cat:Kedi,dog:Köpek,horse:At,sheep:Koyun,cow:İnek,elephant:Fil," +
        "bear:Ayı,zebra:Zebra,giraffe:Zürafa,backpack:Sırt çantası,umbrella:Şemsiye,handbag:El çantası,tie:Kravat," +
        "suitcase:Valiz,frisbee:Frizbi,skis:Kayak,snowboard:Snowboard,sports ball:Top,kite:Uçurtma," +
        "baseball bat:Beyzbol sopası,baseball glove:Beyzbol eldiveni,skateboard:Kaykay,surfboard:Sörf tahtası," +
        "tennis racket:Raket,bottle:Şişe,wine glass:Kadeh,cup:Bardak,fork:Çatal,knife:Bıçak,spoon:Kaşık,bowl:Kâse," +
        "banana:Muz,apple:Elma,sandwich:Sandviç,orange:Portakal,broccoli:Brokoli,carrot:Havuç,hot dog:Sosisli," +
        "pizza:Pizza,donut:Donut,cake:Pasta,chair:Sandalye,couch:Koltuk,potted plant:Saksı bitkisi,bed:Yatak," +
        "dining table:Masa,toilet:Klozet,tv:Televizyon,laptop:Dizüstü,mouse:Fare,remote:Kumanda,keyboard:Klavye," +
        "cell phone:Telefon,microwave:Mikrodalga,oven:Fırın,toaster:Tost makinesi,sink:Lavabo," +
        "refrigerator:Buzdolabı,book:Kitap,clock:Saat,vase:Vazo,scissors:Makas,teddy bear:Oyuncak ayı," +
        "hair drier:Saç kurutma,toothbrush:Diş fırçası"
        ).split(",").associate { it.substringBefore(":") to it.substringAfter(":") }

    private val vehicles = setOf("car", "truck", "bus", "motorcycle")
    private val colored = vehicles + setOf("bicycle", "cat", "dog", "bird", "horse", "backpack", "umbrella")
    private val plate = Regex("[0-9O]{2}\\s*[A-Z]{1,3}\\s*[0-9O]{2,5}")

    private val engine = ObjectDetector.createFromOptions(
        context,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("model.tflite").build())
            .setRunningMode(RunningMode.IMAGE)
            .setScoreThreshold(0.35f)
            .setMaxResults(15)
            .build()
    )
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var texts: List<Found> = emptyList()
    private var readAt = 0L

    @Volatile var lastFrame: Bitmap? = null

    fun detect(frame: ImageProxy, wantObjects: Boolean, wantSigns: Boolean): List<Found> {
        val full = frame.toBitmap()
        val crop = frame.cropRect
        val turn = Matrix().apply { postRotate(frame.imageInfo.rotationDegrees.toFloat()) }
        val upright = Bitmap.createBitmap(full, crop.left, crop.top, crop.width(), crop.height(), turn, true)
        lastFrame = upright
        val width = upright.width.toFloat()
        val height = upright.height.toFloat()
        val vehicleBoxes = mutableListOf<RectF>()
        val objects = engine.detect(BitmapImageBuilder(upright).build()).detections().mapNotNull { d ->
            val kind = d.categories().firstOrNull()?.categoryName() ?: return@mapNotNull null
            var label = names[kind] ?: return@mapNotNull null
            val b = d.boundingBox()
            if (kind in vehicles) vehicleBoxes.add(RectF(b))
            val isSign = kind == "traffic light" || kind == "stop sign"
            if (if (isSign) !wantSigns else !wantObjects) return@mapNotNull null
            if (kind in colored) color(upright, b)?.let { label = "$it $label" }
            if (kind == "traffic light") light(upright, b)?.let { label = "$label: $it" }
            Found(label, RectF(b.left / width, b.top / height, b.right / width, b.bottom / height))
        }
        val now = SystemClock.elapsedRealtime()
        if (!wantSigns) texts = emptyList()
        if (wantSigns && now - readAt > 1200) {
            readAt = now
            val result = Tasks.await(reader.process(InputImage.fromBitmap(upright, 0)), 3, TimeUnit.SECONDS)
            texts = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                val r = line.boundingBox ?: return@mapNotNull null
                val value = line.text.trim()
                // Araç üzerindeki ve plakaya benzeyen yazılar atlanır
                val onVehicle = vehicleBoxes.any { it.contains(r.exactCenterX(), r.exactCenterY()) }
                if (value.length < 2 || onVehicle || plate.containsMatchIn(value.uppercase())) return@mapNotNull null
                Found("Yazı: $value", RectF(r.left / width, r.top / height, r.right / width, r.bottom / height))
            }.take(6)
        }
        return objects + texts
    }

    /** Kutunun orta bölümünden örnek alır. */
    private fun samples(image: Bitmap, b: RectF, part: Float): List<FloatArray> {
        val result = mutableListOf<FloatArray>()
        for (i in 0..11) for (j in 0..11) {
            val x = (b.centerX() + (i / 11f - 0.5f) * b.width() * part).toInt()
            val y = (b.centerY() + (j / 11f - 0.5f) * b.height() * part).toInt()
            if (x in 0 until image.width && y in 0 until image.height) {
                val hsv = FloatArray(3)
                Color.colorToHSV(image.getPixel(x, y), hsv)
                result.add(hsv)
            }
        }
        return result
    }

    private fun color(image: Bitmap, b: RectF): String? = samples(image, b, 0.5f).groupingBy { (h, s, v) ->
        when {
            v < 0.22f -> "Siyah"
            s < 0.18f && v > 0.7f -> "Beyaz"
            s < 0.18f -> "Gri"
            h < 15 || h >= 340 -> "Kırmızı"
            h < 40 -> if (v < 0.6f) "Kahverengi" else "Turuncu"
            h < 70 -> "Sarı"
            h < 170 -> "Yeşil"
            h < 260 -> "Mavi"
            else -> "Mor"
        }
    }.eachCount().maxByOrNull { it.value }?.key

    private val recent = ArrayDeque<String>()

    /** Kutuyu üç eşit bölüme ayırır; en parlak renkli bölgeye ve bölgenin yerine (üst=kırmızı, orta=sarı, alt=yeşil) bakar. */
    private fun light(image: Bitmap, b: RectF): String? {
        val tall = b.height() > b.width() * 1.3f
        val score = FloatArray(3)
        val n = 24
        for (i in 0 until n) for (j in 0 until n) {
            val x = (b.left + b.width() * (i + 0.5f) / n).toInt()
            val y = (b.top + b.height() * (j + 0.5f) / n).toInt()
            if (x !in 0 until image.width || y !in 0 until image.height) continue
            val hsv = FloatArray(3)
            Color.colorToHSV(image.getPixel(x, y), hsv)
            if (hsv[1] < 0.45f || hsv[2] < 0.75f) continue
            val h = hsv[0]
            val kind = when {
                h < 22 || h >= 335 -> 0
                h < 68 -> 1
                h in 80f..190f -> 2
                else -> continue
            }
            val slot = if (tall) (j * 3 / n).coerceAtMost(2) else (i * 3 / n).coerceAtMost(2)
            // Renk ile yerin uyuşması güveni artırır
            score[kind] += if (slot == kind) 1.5f else 1f
        }
        val best = score.indices.maxByOrNull { score[it] } ?: return null
        val now = if (score[best] >= 4) listOf("KIRMIZI", "SARI", "YEŞİL")[best] else ""
        recent.addLast(now)
        if (recent.size > 5) recent.removeFirst()
        val vote = recent.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return if (vote.value >= 3) "${vote.key.lowercase()} yanıyor (tahmin)" else null
    }

    fun close() {
        engine.close()
        reader.close()
    }
}

private operator fun FloatArray.component1() = this[0]
private operator fun FloatArray.component2() = this[1]
private operator fun FloatArray.component3() = this[2]
