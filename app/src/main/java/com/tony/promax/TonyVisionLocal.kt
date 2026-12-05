package com.tony.promax

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** On-device (offline) scene analysis with ML Kit: object detection + image labeling + text reading. */
object TonyVisionLocal {
    @Volatile var last: ByteArray? = null
    @Volatile var lastAt = 0L
    private val pool = Executors.newSingleThreadExecutor()

    fun feed(jpg: ByteArray) { last = jpg; lastAt = System.currentTimeMillis() }

    fun describe(): String {
        val jpg = last ?: return "ERROR: ابھی کوئی کیمرہ فریم نہیں ہے، کیمرہ آن کریں"
        return try {
            pool.submit(java.util.concurrent.Callable { analyze(jpg) }).get(25, TimeUnit.SECONDS)
        } catch (e: Exception) { "ERROR: تصویر کا تجزیہ نہیں ہو سکا" }
    }

    private fun analyze(jpg: ByteArray): String {
        val bmp: Bitmap = BitmapFactory.decodeByteArray(jpg, 0, jpg.size) ?: return "ERROR: تصویر پڑھی نہیں جا سکی"
        val img = InputImage.fromBitmap(bmp, 0)
        val objs = LinkedHashSet<String>()
        val labels = LinkedHashSet<String>()
        var text = ""
        try {
            val det = ObjectDetection.getClient(ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE).enableMultipleObjects().enableClassification().build())
            for (o in Tasks.await(det.process(img), 10, TimeUnit.SECONDS)) {
                val l = o.labels.maxByOrNull { it.confidence }
                objs.add(if (l != null) l.text else "object")
            }
        } catch (e: Exception) { }
        try {
            val lab = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build())
            for (l in Tasks.await(lab.process(img), 10, TimeUnit.SECONDS).take(8)) labels.add(l.text)
        } catch (e: Exception) { }
        try {
            val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            text = Tasks.await(rec.process(img), 10, TimeUnit.SECONDS).text.trim().replace("\n", " ")
        } catch (e: Exception) { }
        val sb = StringBuilder()
        if (objs.isNotEmpty()) sb.append("Objects: ").append(objs.joinToString(", ")).append(". ")
        if (labels.isNotEmpty()) sb.append("Scene: ").append(labels.joinToString(", ")).append(". ")
        if (text.isNotEmpty()) sb.append("Text: ").append(text.take(200)).append(". ")
        return if (sb.isEmpty()) "کچھ واضح نظر نہیں آیا" else "مجھے نظر آ رہا ہے۔ $sb"
    }
}
