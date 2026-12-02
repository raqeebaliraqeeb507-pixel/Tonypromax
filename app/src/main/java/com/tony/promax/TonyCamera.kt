package com.tony.promax

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.io.ByteArrayOutputStream

/** فرنٹ کیمرہ: ہر intervalMs پر ایک چھوٹی (کم ریزولوشن) JPEG تصویر دیتا ہے۔ بیچ میں کیمرہ سٹریم بند رہتا ہے۔ */
class TonyCamera(
    private val ctx: Context,
    private val onFrame: (ByteArray) -> Unit,
    private val onErr: (String) -> Unit
) {
    @Volatile private var running = false
    private var thread: HandlerThread? = null
    private var h: Handler? = null
    private var dev: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var sensor = 270
    private var interval = 4000L
    @Volatile private var wantAt = 0L
    @Volatile private var gotFrame = true

    @SuppressLint("MissingPermission")
    fun start(intervalMs: Long) {
        if (running) return
        running = true
        interval = intervalMs
        val t = HandlerThread("tony-cam")
        t.start()
        thread = t
        val hd = Handler(t.looper)
        h = hd
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_FRONT
            }
            if (id == null) { fail("فرنٹ کیمرہ نہیں ملا"); return }
            val ch = cm.getCameraCharacteristics(id)
            sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.YUV_420_888)
            val size = sizes?.filter { it.width >= 320 }?.minByOrNull { it.width * it.height }
                ?: sizes?.maxByOrNull { it.width * it.height }
            if (size == null) { fail("کیمرے کا سائز نہیں ملا"); return }
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = r
            r.setOnImageAvailableListener({ rd -> onImage(rd) }, hd)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (!running) { camera.close(); return }
                    dev = camera
                    openSession(camera, r)
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); fail("کیمرہ منقطع ہو گیا") }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); fail("کیمرہ خرابی (کوڈ $error)") }
            }, hd)
        } catch (e: Exception) {
            fail("کیمرہ نہیں کھل سکا: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    @Suppress("DEPRECATION")
    private fun openSession(c: CameraDevice, r: ImageReader) {
        try {
            c.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (!running) { s.close(); return }
                    session = s
                    h?.post(tick)
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { fail("کیمرہ سیشن نہیں بن سکا") }
            }, h)
        } catch (e: Exception) {
            fail("کیمرہ سیشن خرابی: " + (e.message ?: ""))
        }
    }

    // ہر وقفے پر 1.5 سیکنڈ کا مختصر سٹریم (روشنی سیٹ ہونے کو 0.7 سیکنڈ)، پھر بند
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                val s = session
                val d = dev
                val r = reader
                if (s != null && d != null && r != null) {
                    val rb = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    rb.addTarget(r.surface)
                    gotFrame = false
                    wantAt = SystemClock.elapsedRealtime() + 700
                    s.setRepeatingRequest(rb.build(), null, h)
                    h?.postDelayed(stopBurst, 1500)
                }
            } catch (e: Exception) {
            }
            h?.postDelayed(this, interval)
        }
    }

    private val stopBurst = Runnable {
        try { session?.stopRepeating() } catch (e: Exception) { }
    }

    private fun onImage(rd: ImageReader) {
        val img = (try { rd.acquireLatestImage() } catch (e: Exception) { null }) ?: return
        try {
            if (!running || gotFrame || SystemClock.elapsedRealtime() < wantAt) return
            gotFrame = true
            val jpg = toJpeg(img)
            if (jpg != null) onFrame(jpg)
        } catch (e: Exception) {
        } finally {
            img.close()
        }
    }

    private fun toJpeg(img: Image): ByteArray? {
        val w = img.width
        val hh = img.height
        val py = img.planes[0]
        val pu = img.planes[1]
        val pv = img.planes[2]
        val nv = ByteArray(w * hh * 3 / 2)
        var pos = 0
        val yb = py.buffer
        for (row in 0 until hh) {
            yb.position(row * py.rowStride)
            yb.get(nv, pos, w)
            pos += w
        }
        val ub = pu.buffer
        val vb = pv.buffer
        for (row in 0 until hh / 2) {
            for (col in 0 until w / 2) {
                nv[pos++] = vb.get(row * pv.rowStride + col * pv.pixelStride)
                nv[pos++] = ub.get(row * pu.rowStride + col * pu.pixelStride)
            }
        }
        val out = ByteArrayOutputStream()
        YuvImage(nv, ImageFormat.NV21, w, hh, null).compressToJpeg(Rect(0, 0, w, hh), 60, out)
        val raw = out.toByteArray()
        if (sensor == 0) return raw
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return raw
        val m = Matrix()
        m.postRotate(sensor.toFloat())
        val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val o2 = ByteArrayOutputStream()
        rot.compress(Bitmap.CompressFormat.JPEG, 60, o2)
        bmp.recycle()
        rot.recycle()
        return o2.toByteArray()
    }

    private fun fail(msg: String) {
        stop()
        onErr(msg)
    }

    fun stop() {
        running = false
        h?.removeCallbacksAndMessages(null)
        try { session?.stopRepeating() } catch (e: Exception) { }
        try { session?.close() } catch (e: Exception) { }
        try { dev?.close() } catch (e: Exception) { }
        try { reader?.close() } catch (e: Exception) { }
        session = null
        dev = null
        reader = null
        try { thread?.quitSafely() } catch (e: Exception) { }
        thread = null
        h = null
    }
}
