# PureTube

Ứng dụng Android Native xem YouTube không quảng cáo dành cho nhu cầu cá nhân và nhóm nhỏ, kết hợp **WebView** (duyệt nội dung, tìm kiếm, đăng nhập tài khoản Google trực tiếp không cần MicroG) với **AndroidX Media3** (trình phát video gốc mượt, nhẹ và hỗ trợ tốc độ cao).

[![Latest Release](https://img.shields.io/github/v/release/Thinhalex1211/PureTube?label=Download%20APK&style=for-the-badge)](https://github.com/Thinhalex1211/PureTube/releases/latest)
![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026--35)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-100%25-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)

---

## Tính năng chính

- **Kiến trúc lai (Hybrid):** Duyệt `m.youtube.com` và đăng nhập tài khoản Google trực tiếp trong WebView (không cần cài MicroG), tự động bắt liên kết video để mở trên trình phát Native.
- **Chặn quảng cáo & ẩn thành phần rác:** Lọc quảng cáo ngay từ tầng mạng (`shouldInterceptRequest`), ẩn banner/hộp thoại "Mở bằng ứng dụng YouTube", kèm công tắc tùy chọn **Ẩn tab & mục Shorts**.
- **Trình phát Native (`AndroidX Media3`):**
  - Ghép luồng hình HD/Full HD/4K và âm thanh gốc (`MergingMediaSource`), ưu tiên codec giải mã phần cứng, hỗ trợ cả luồng gộp dự phòng và livestream (HLS).
  - **Tốc độ phát 1x – 8x:** Hỗ trợ đầy đủ các mốc `1x, 1.5x, 2x, 3x, 4x, 5x, 6x, 7x, 8x` giữ ổn định cao độ giọng nói; đổi độ phân giải vẫn giữ đúng mốc thời gian và tốc độ hiện tại.
  - **Bố cục chuẩn YouTube:** Khung video 16:9 ở chế độ dọc kèm tiêu đề, mô tả, thông tin kênh và danh sách video đề xuất bên dưới; chuyển mượt sang chế độ toàn màn hình ngang.
  - **Điều khiển bấm chạm hoàn toàn:** Thiết kế bằng Jetpack Compose (Material 3), **loại bỏ hoàn toàn cử chỉ vuốt dọc chỉnh độ sáng/âm lượng** tránh thao tác nhầm.
- **Phát nền & Picture-in-Picture (PiP):** Hỗ trợ tắt màn hình nghe tiếng với nút điều khiển trên thanh thông báo/màn hình khóa (`MediaSessionService`) và tự thu nhỏ cửa sổ PiP 16:9 khi thoát ra màn hình chính.
- **Chế độ dự phòng (WebView Fallback):** Chuyển nhanh sang phát trực tiếp trên WebView (vẫn qua bộ lọc quảng cáo) nếu trình trích xuất tạm thời gặp sự cố khi YouTube thay đổi thuật toán.
- **Sạch & riêng tư:** Không chứa SDK quảng cáo, không theo dõi (analytics/tracking), không dùng YouTube Data API chính thức.

---

## Tải về & Cài đặt (Android)

1. Mở trang **[Releases mới nhất](https://github.com/Thinhalex1211/PureTube/releases/latest)** trên điện thoại.
2. Tải tệp **`app-debug.apk`** về máy.
3. Mở tệp APK vừa tải và chọn **Cài đặt** *(bật "Cho phép cài ứng dụng từ nguồn không xác định" nếu Android yêu cầu)*.
4. Khi có bản cập nhật mới, chỉ cần tải tệp APK mới và bấm **Cập nhật** trực tiếp để giữ nguyên phiên đăng nhập và cài đặt cũ.

---

## Công nghệ sử dụng

| Thành phần | Công nghệ / Thư viện |
| :--- | :--- |
| **Ngôn ngữ & UI** | Kotlin, Jetpack Compose (Material 3), Coroutines & StateFlow |
| **Trình phát Media** | AndroidX Media3 (`exoplayer`, `exoplayer-dash`, `exoplayer-hls`, `session`, `ui`) |
| **Trích xuất luồng** | `NewPipeExtractor` (qua JitPack), `OkHttp3`, `desugar_jdk_libs_nio` |
| **Trình duyệt nhúng** | Android WebView + Network AdBlock + Cosmetic CSS/JS + SPA Bridge |
| **Cấu hình Build** | Gradle Kotlin DSL, Java 17, `minSdk = 26`, `targetSdk = 35` |

---

## Cấu trúc mã nguồn

```text
app/src/main/java/com/puretube/app/
├── data/
│   ├── adblock/        # AdBlockFilter.kt, CosmeticCss.kt
│   └── extractor/      # OkHttpDownloader.kt, StreamRepository.kt
├── player/             # PlaybackService.kt, PlayerManager.kt
├── ui/
│   ├── browser/        # YouTubeWebView.kt, VideoClickBridge.kt
│   └── player/         # NativePlayerScreen.kt, SpeedSelectorSheet.kt, QualitySelectorSheet.kt
├── PureTubeApp.kt      # Khởi tạo NewPipeExtractor & repository dùng chung
└── MainActivity.kt     # Điều phối WebView, trình phát Native, xoay màn hình & PiP
```

---

## Tự build từ mã nguồn

**Yêu cầu:** JDK 17, Android SDK (Platform 35).

```bash
git clone [https://github.com/Thinhalex1211/PureTube.git](https://github.com/Thinhalex1211/PureTube.git)
cd PureTube

# Windows
.\gradlew.bat assembleDebug

# macOS / Linux
./gradlew assembleDebug
```

Tệp APK đầu ra sẽ nằm tại `app/build/outputs/apk/debug/app-debug.apk`.

---

## Lưu ý

Dự án được xây dựng phục vụ mục đích học tập và sử dụng cá nhân. PureTube không liên kết và không được xác nhận bởi YouTube hay Google LLC.
