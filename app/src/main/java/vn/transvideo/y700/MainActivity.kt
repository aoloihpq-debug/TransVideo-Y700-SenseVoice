package vn.transvideo.y700

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.documentfile.provider.DocumentFile
import java.io.File

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val pickModelFolder = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 16f; text = statusText() }
        val choose = Button(this).apply {
            text = "Chọn thư mục model SenseVoice"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                startActivityForResult(i, pickModelFolder)
            }
        }
        val start = Button(this).apply {
            text = "Bật ASR nội bộ (127.0.0.1:8765)"
            setOnClickListener {
                startForegroundService(Intent(this@MainActivity, AsrBridgeService::class.java))
                status.text = "Đã yêu cầu bật dịch vụ. Kiểm tra model và kết nối từ extension."
            }
        }
        val stop = Button(this).apply {
            text = "Tắt ASR nội bộ"
            setOnClickListener { stopService(Intent(this@MainActivity, AsrBridgeService::class.java)); status.text = "Đã gửi yêu cầu tắt dịch vụ." }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            addView(TextView(this@MainActivity).apply { text = "TransVideo – SenseVoice trên Y700"; textSize = 22f })
            addView(status)
            addView(choose)
            addView(start)
            addView(stop)
        }
        setContentView(layout)
    }

    private fun statusText(): String {
        val dir = File(filesDir, "models/sensevoice")
        val ok = File(dir, "model.int8.onnx").exists() && File(dir, "tokens.txt").exists()
        return if (ok) "Model đã sẵn sàng. Bật dịch vụ ASR để Bare Extension kết nối." else
            "Chưa có model. Tải gói SenseVoice INT8, giải nén rồi chọn thư mục chứa model.int8.onnx và tokens.txt."
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickModelFolder || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val root = DocumentFile.fromTreeUri(this, uri) ?: return
        val dest = File(filesDir, "models/sensevoice").apply { mkdirs() }
        var copied = 0
        fun walk(folder: DocumentFile) {
            folder.listFiles().forEach { f ->
                if (f.isDirectory) walk(f)
                else if (f.name == "model.int8.onnx" || f.name == "tokens.txt") {
                    contentResolver.openInputStream(f.uri)?.use { input -> File(dest, f.name!!).outputStream().use(input::copyTo) }
                    copied++
                }
            }
        }
        walk(root)
        status.text = "Đã nhập $copied file model. " + statusText()
    }
}
