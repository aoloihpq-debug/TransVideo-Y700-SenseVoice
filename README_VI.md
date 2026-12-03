# TransVideo – SenseVoice cho Lenovo Y700 Gen 4

Companion Android app cung cấp ASR nội bộ qua `127.0.0.1:8765` để extension TransVideo/Bare có thể gửi WAV và nhận văn bản cùng timestamp.

## Tình trạng gói nguồn

- Có mã nguồn Android Studio/Kotlin trong `app/`.
- ABI được giới hạn ở `arm64-v8a`, hướng tới Lenovo Y700 Gen 4.
- Dùng sherpa-onnx 1.13.5 và NanoHTTPD.
- Chưa kèm model SenseVoice; người dùng phải tải model tương thích và chọn thư mục model trong ứng dụng.
- ZIP đầu vào không chứa thư mục extension TransVideo. Repository này chỉ build companion Android app, không tự tạo extension.
- Đây là mã nguồn thử nghiệm; chưa xác nhận build thành công hoặc chạy ổn định trên thiết bị thật.

## Build APK trên GitHub Actions

Workflow: `.github/workflows/android-apk.yml`.

1. Mở tab **Actions** và chọn **Build TransVideo SenseVoice APK**.
2. Chọn **Run workflow** (hoặc chờ workflow tự chạy sau khi push).
3. Khi workflow thành công, mở lần chạy đó và tải artifact `TransVideo-Y700-SenseVoice-debug-arm64`.

Workflow dùng JDK 17, Gradle 8.9 và Android SDK 35; đầu ra dự kiến là APK debug ARM64. Nếu dependency hoặc API của thư viện thay đổi, workflow có thể thất bại và cần sửa theo log build.

## Build cục bộ

Yêu cầu JDK 17, Android SDK 35 và Gradle 8.9.

```bash
gradle --no-daemon :app:assembleDebug
```

APK dự kiến: `app/build/outputs/apk/debug/app-debug.apk`.

## Cài model SenseVoice

1. Tải model SenseVoice tương thích với sherpa-onnx từ tài liệu chính thức: https://k2-fsa.github.io/sherpa/onnx/sense-voice/index.html
2. Giải nén model, bảo đảm thư mục có `model.int8.onnx` và `tokens.txt`.
3. Mở app và chọn thư mục model. App sao chép hai tệp cần thiết vào vùng lưu trữ riêng.
4. Nhấn **Bật ASR nội bộ**.

Không nhúng model trong APK/repository vì dung lượng lớn và điều kiện phân phối riêng của model.

## API nội bộ

- Health: `GET http://127.0.0.1:8765/health`
- ASR: `POST http://127.0.0.1:8765/v1/asr`

Body JSON:

```json
{
  "audioB64": "<base64 WAV PCM16>",
  "ext": "wav",
  "language": "zh",
  "titleHint": "",
  "sourceUrl": ""
}
```

Response có `text` và `segments` (`start`, `end`, `text`). Audio được xử lý trên thiết bị theo thiết kế hiện tại; cần kiểm thử bảo mật và hành vi thực tế trước khi sử dụng rộng rãi.

## Giới hạn cần biết

- Không có APK build sẵn trong ZIP nguồn.
- Không có model SenseVoice trong ZIP.
- Không có extension TransVideo trong ZIP.
- Chưa kiểm thử tích hợp thực tế với Bare 2.0.10 hoặc video Douyin/Bilibili.
- Workflow GitHub Actions được thêm để thử build; không đồng nghĩa APK đã build thành công. Cần xem log Actions và kiểm thử APK trên Y700.
