package vn.transvideo.y700

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File
import java.util.Base64

class AsrBridgeService : Service() {
    private var server: AsrHttpServer? = null
    private var recognizer: OfflineRecognizer? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(77, notification())
        try {
            val modelDir = File(filesDir, "models/sensevoice")
            val model = File(modelDir, "model.int8.onnx")
            val tokens = File(modelDir, "tokens.txt")
            check(model.exists() && tokens.exists()) { "Thiếu model.int8.onnx hoặc tokens.txt" }
            val modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(model = model.absolutePath, language = "zh", useInverseTextNormalization = true),
                tokens = tokens.absolutePath,
                numThreads = 4,
                provider = "cpu",
            )
            recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = modelConfig))
            server = AsrHttpServer().also { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
        } catch (e: Exception) {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        server?.stop(); server = null
        recognizer?.release(); recognizer = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("tv_asr", "TransVideo ASR", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(): Notification {
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "tv_asr")
            .setContentTitle("TransVideo SenseVoice đang chạy")
            .setContentText("ASR nội bộ chỉ lắng nghe trên thiết bị này")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
        else @Suppress("DEPRECATION") Notification.Builder(this)
            .setContentTitle("TransVideo SenseVoice đang chạy")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
    }

    private inner class AsrHttpServer : NanoHTTPD("127.0.0.1", 8765) {
        override fun serve(session: IHTTPSession): Response {
            val headers = mapOf("Access-Control-Allow-Origin" to "*", "Access-Control-Allow-Methods" to "POST, OPTIONS", "Access-Control-Allow-Headers" to "Content-Type")
            if (session.method == Method.OPTIONS) return newFixedLengthResponse(Response.Status.OK, "text/plain", "").apply { headers.forEach { (k,v) -> addHeader(k,v) } }
            if (session.uri == "/health") return json(JSONObject().put("ok", true).put("engine", "SenseVoice Small"), headers)
            if (session.method != Method.POST || session.uri != "/v1/asr") return json(JSONObject().put("error", "not found"), headers, Response.Status.NOT_FOUND)
            return try {
                val tmp = HashMap<String, String>()
                session.parseBody(tmp)
                val req = JSONObject(tmp["postData"] ?: "{}")
                val b64 = req.optString("audioB64")
                require(b64.isNotBlank()) { "Thiếu audioB64" }
                val wav = Base64.getDecoder().decode(b64)
                val (samples, rate) = decodePcmWav(wav)
                val rec = recognizer ?: error("Recognizer chưa khởi tạo; kiểm tra model")
                val stream = rec.createStream()
                stream.acceptWaveform(samples, rate)
                rec.decode(stream)
                val result = rec.getResult(stream)
                stream.release()
                val segs = tokensToSegments(result.tokens, result.timestamps, samples.size.toFloat() / rate)
                json(JSONObject().put("ok", true).put("language", result.lang.ifBlank { "zh" }).put("text", result.text).put("segments", segs).put("merged_segments", segs), headers)
            } catch (e: Exception) {
                json(JSONObject().put("ok", false).put("error", e.message ?: "ASR error"), headers, Response.Status.INTERNAL_ERROR)
            }
        }

        private fun json(obj: JSONObject, headers: Map<String, String>, status: Response.IStatus = Response.Status.OK): Response {
            return newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString()).apply { headers.forEach { (k,v) -> addHeader(k,v) } }
        }
    }

    private fun tokensToSegments(tokens: Array<String>, times: FloatArray, duration: Float): JSONArray {
        val out = JSONArray()
        if (tokens.isEmpty()) return out
        if (times.size != tokens.size) {
            val text = tokens.joinToString("").trim()
            if (text.isNotEmpty()) out.put(JSONObject().put("start", 0).put("end", duration).put("text", text))
            return out
        }
        var buf = StringBuilder(); var start = -1f; var last = 0f
        fun flush() {
            val text = buf.toString().replace("▁", " ").trim()
            if (text.isNotEmpty()) out.put(JSONObject().put("start", start.coerceAtLeast(0f)).put("end", last.coerceAtLeast(start + 0.15f)).put("text", text))
            buf = StringBuilder(); start = -1f
        }
        for (i in tokens.indices) {
            val token = tokens[i]
            val t = times[i].coerceAtLeast(0f)
            if (start < 0f) start = t
            if (start >= 0f && t - last > 1.1f && buf.isNotEmpty()) flush().also { start = t }
            buf.append(token)
            last = t + 0.12f
            if (token.any { it in "。！？!?；;，," } || buf.length >= 18) flush()
        }
        if (buf.isNotEmpty()) flush()
        return out
    }

    private fun decodePcmWav(bytes: ByteArray): Pair<FloatArray, Int> {
        require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "Audio phải là WAV PCM" }
        var offset = 12; var dataOffset = -1; var dataSize = 0; var sampleRate = 16000; var bits = 16; var channels = 1
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4)
            val size = u32(bytes, offset + 4).toInt().coerceAtLeast(0)
            if (id == "fmt ") { channels = u16(bytes, offset + 10); sampleRate = u32(bytes, offset + 12).toInt(); bits = u16(bytes, offset + 22) }
            if (id == "data") { dataOffset = offset + 8; dataSize = minOf(size, bytes.size - dataOffset); break }
            offset += 8 + size + (size and 1)
        }
        require(dataOffset >= 0 && bits == 16 && channels in 1..2) { "Chỉ hỗ trợ WAV PCM 16-bit mono/stereo" }
        val count = dataSize / (2 * channels); val out = FloatArray(count)
        for (i in 0 until count) {
            var sum = 0f
            for (c in 0 until channels) { val p = dataOffset + (i * channels + c) * 2; val v = ((bytes[p + 1].toInt() shl 8) or (bytes[p].toInt() and 0xff)).toShort(); sum += v / 32768f }
            out[i] = sum / channels
        }
        return out to sampleRate
    }
    private fun u16(b: ByteArray, p: Int) = (b[p].toInt() and 255) or ((b[p+1].toInt() and 255) shl 8)
    private fun u32(b: ByteArray, p: Int) = (b[p].toLong() and 255) or ((b[p+1].toLong() and 255) shl 8) or ((b[p+2].toLong() and 255) shl 16) or ((b[p+3].toLong() and 255) shl 24)
}
