# Neyako YT

Ứng dụng Android Native xem YouTube không quảng cáo dành cho nhu cầu cá nhân và nhóm nhỏ, kết hợp **WebView** (duyệt nội dung, tìm kiếm, đăng nhập tài khoản Google trực tiếp không cần MicroG) với **AndroidX Media3** (trình phát video gốc mượt, nhẹ và hỗ trợ tốc độ cao `1x–8x`). *(Gói nội bộ `com.puretube.app` và khóa ký được giữ nguyên để cài đè liền mạch từ các bản PureTube cũ.)*

[![Latest Release](https://img.shields.io/github/v/release/Thinhalex1211/PureTube?label=Download%20Release%20APK&style=for-the-badge)](https://github.com/Thinhalex1211/PureTube/releases/latest)
![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026--35)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-100%25-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)

---

## Tính năng chính

- **Kiến trúc lai (Hybrid):** Duyệt `m.youtube.com` và đăng nhập tài khoản Google trực tiếp trong WebView (không cần cài MicroG), tự động bắt liên kết video để mở trên trình phát Native.
- **Chặn quảng cáo & ẩn thành phần rác:** Lọc quảng cáo ngay từ tầng mạng (`shouldInterceptRequest`), ẩn banner/hộp thoại "Mở bằng ứng dụng YouTube", kèm công tắc tùy chọn **Ẩn tab & mục Shorts**.
- **Trình phát Native (`AndroidX Media3`):**
  - Ghép luồng hình HD/Full HD/4K và âm thanh gốc (`MergingMediaSource`), ưu tiên codec giải mã phần cứng (H.264/AVC `<= 1080p`, VP9 `> 1080p`), hỗ trợ cả luồng gộp dự phòng và livestream (HLS), kèm đọc luồng phân khúc chống bóp băng thông.
  - **Tốc độ phát 1x – 8x:** Hỗ trợ đầy đủ các mốc `1x, 1.5x, 2x, 3x, 4x, 5x, 6x, 7x, 8x` giữ ổn định cao độ giọng nói; đổi độ phân giải vẫn giữ đúng mốc thời gian và tốc độ hiện tại.
  - **Giao diện chuẩn YouTube & MiniPlayer:** Lớp phủ tối giản, Canvas SeekBar mảnh, chạm đúp hai bên tua `-10s/+10s`, bình luận YouTube (có phản hồi và phân trang), danh sách video đề xuất, và kéo xuống thu nhỏ thành MiniPlayer nằm ngay trên thanh `Trang chủ / Shorts / Bạn`.
  - **Điều khiển bấm chạm hoàn toàn:** Thiết kế bằng Jetpack Compose (Material 3), **loại bỏ hoàn toàn cử chỉ vuốt dọc chỉnh độ sáng/âm lượng** tránh thao tác nhầm.
- **Phát nền & Picture-in-Picture (PiP):** Hỗ trợ tắt màn hình nghe tiếng với nút điều khiển trên thanh thông báo/màn hình khóa (`MediaSessionService`) và tự thu nhỏ cửa sổ PiP 16:9 khi thoát ra màn hình chính.
- **Chế độ dự phòng (WebView Fallback) & Kiểm tra cập nhật:** Chuyển sang phát trực tiếp trên WebView ngay từ bảng Cài đặt video/Cài đặt chung, kèm nút **Kiểm tra cập nhật** từ GitHub Releases ngay trong app.
- **Sạch & riêng tư:** Không chứa SDK quảng cáo, không theo dõi (analytics/tracking), không dùng YouTube Data API chính thức.

---

## Tải về & Cài đặt (Android)

1. Mở trang **[Releases mới nhất](https://github.com/Thinhalex1211/PureTube/releases/latest)** trên điện thoại.
2. Tải tệp **`NeyakoYT-v*.apk`** (bản **Release APK chính thức**) về máy.
3. Mở tệp APK vừa tải và chọn **Cài đặt** *(bật "Cho phép cài ứng dụng từ nguồn không xác định" nếu Android yêu cầu)*.
4. Khi có bản cập nhật mới (hoặc bấm **Kiểm tra cập nhật** trong phần Cài đặt của app), chỉ cần tải tệp `NeyakoYT-v*.apk` mới và bấm **Cập nhật** trực tiếp — giữ nguyên phiên đăng nhập Google, danh sách phát cá nhân và toàn bộ tùy chỉnh cũ *(lưu ý: nếu máy đang cài bản Debug cũ `<= v1.0.7`, cần gỡ một lần duy nhất trước khi lên bản Release chính thức)*.

---

## Công nghệ sử dụng

| Thành phần | Công nghệ / Thư viện |
| :--- | :--- |
| **Ngôn ngữ & UI** | Kotlin, Jetpack Compose (Material 3), Coroutines & StateFlow, SplashScreen API |
| **Trình phát Media** | AndroidX Media3 (`exoplayer`, `exoplayer-dash`, `exoplayer-hls`, `session`, `ui`), `ChunkedHttpDataSource` |
| **Trích xuất luồng** | `NewPipeExtractor` (qua JitPack), `OkHttp3`, `desugar_jdk_libs_nio` |
| **Trình duyệt nhúng** | Android WebView + Network AdBlock + Cosmetic CSS/JS + SPA Bridge |
| **Cấu hình Build** | Gradle Kotlin DSL, Java 17, `minSdk = 26`, `targetSdk = 35` |

---

## Cấu trúc mã nguồn

```text
app/src/main/java/com/puretube/app/
├── data/
│   ├── adblock/        # AdBlockFilter.kt, CosmeticCss.kt
│   ├── extractor/      # OkHttpDownloader.kt, StreamRepository.kt, CommentsRepository.kt
│   └── updater/        # AppUpdateChecker.kt
├── player/             # PlaybackService.kt, PlayerManager.kt, ChunkedHttpDataSource.kt
├── ui/
│   ├── browser/        # YouTubeWebView.kt, VideoClickBridge.kt
│   ├── player/         # NativePlayerScreen.kt, SpeedSelectorSheet.kt, QualitySelectorSheet.kt,
│   │                   # PlayerSettingsSheet.kt, CommentsBottomSheet.kt
│   └── splash/         # PureTubeSplashOverlay.kt
├── PureTubeApp.kt      # Khởi tạo NewPipeExtractor & repository dùng chung
└── MainActivity.kt     # Điều phối WebView, trình phát Native, MiniPlayer, xoay màn hình, Splash & PiP
```

---

## Tự build từ mã nguồn

**Yêu cầu:** JDK 17, Android SDK (Platform 35).

```bash
git clone https://github.com/Thinhalex1211/PureTube.git
cd PureTube

# Windows (cần file keystore.properties + puretube-signing.jks để build Release ký chuẩn)
.\gradlew.bat assembleRelease

# macOS / Linux
./gradlew assembleRelease
```

Tệp Release APK đầu ra sẽ nằm tại `app/build/outputs/apk/release/app-release.apk`.

---

## Quy tắc đánh số phiên bản tự động (Auto Semantic Rollover)

Phiên bản ứng dụng dùng định dạng `MAJOR.MINOR.PATCH` và được quản lý tập trung trong [app/build.gradle.kts](app/build.gradle.kts) + [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml):

- **Tăng phiên bản thường:** `PATCH + 1` mỗi lần phát hành mới.
- **Ngưỡng cuộn `PATCH` (`>= 15`):** `PATCH` về `0` và `MINOR + 1` (ví dụ `1.0.15 → 1.1.0`, `1.1.15 → 1.2.0`).
- **Ngưỡng cuộn `MINOR` (`>= 9` khi `PATCH >= 15`):** `MINOR = 0`, `PATCH = 0`, `MAJOR + 1` (ví dụ `1.9.15 → 2.0.0`).
- **Công thức `versionCode`:** `MAJOR * 10000 + MINOR * 100 + PATCH` (ví dụ `1.0.11 → 10011`, `1.0.15 → 10015`, `1.1.0 → 10100`, `2.0.0 → 20000`), luôn tăng đơn điệu tuyệt đối.
- **Truyền phiên bản khi build:** `./gradlew assembleRelease -PappVersionName=1.0.12` (GitHub Actions tự lấy tag mới nhất, tính bản kế tiếp qua `./gradlew -q :app:printNextVersion`, truyền `-PappVersionName`, và kiểm chứng `output-metadata.json` khớp tag & tên tệp APK trước khi xuất bản).
- **Lệnh kiểm thử & xem phiên bản:**
  - `.\gradlew.bat verifyVersionRollover`
  - `.\gradlew.bat -q printNextVersion -PbaseVersion=1.0.15`
  - `.\gradlew.bat -q printVersionCode -PappVersionName=1.1.0`

---

## Lưu ý

Dự án được xây dựng phục vụ mục đích học tập và sử dụng cá nhân. Neyako YT không liên kết và không được xác nhận bởi YouTube hay Google LLC.
