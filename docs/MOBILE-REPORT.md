# Báo cáo thực hiện app Collection cho Android

> Ghi nhận theo từng mốc, chỉ dùng dữ liệu giả tự tạo. Không mở hay sửa dữ liệu thật, không chạy app PC đã cài, không gọi trang truyện thật và không cài/đổi cài đặt trên điện thoại.

## Bảng mốc

| Mốc | Trạng thái | Commit | Cổng đã chạy |
| --- | --- | --- | --- |
| M1 | Đạt | điền ở phần tổng hợp cuối | `testDebugUnitTest lintDebug assembleDebug` đạt |
| M2 | Chưa bắt đầu | — | — |
| M3 | Chưa bắt đầu | — | — |
| M4 | Chưa bắt đầu | — | — |
| M5 | Chưa bắt đầu | — | — |

## M1 — Khung app, dữ liệu, nhập file

### Đã làm

- Tạo module `android/app`, package `com.collection.tracker`, Gradle wrapper 8.9, AGP 8.7.3, Kotlin 2.0.21, compileSdk/targetSdk 35, minSdk 26. Đã thêm các mục bắt buộc vào `.gitignore`; `android/local.properties` và hai thư mục Gradle/Android trong repo không được theo dõi.
- Tách logic thuần Kotlin không import Android vào `com.collection.tracker.core`:
  - `BackupParser`: nhận mảng trần hoặc `{version: 1|2, items}`, bỏ và đếm mục hỏng, kiểm tra kiểu/số hữu hạn, chỉ nhận liên kết http/https, giữ ảnh `data:image/` để lớp Android ghi ra tệp, giữ chương lẻ `12.5`, tiếng Việt có dấu, trường lạ bị bỏ.
  - `ImportPlanner`: so trùng theo `source_url` chuẩn hoá, rồi loại + tên chuẩn hoá; không tạo bản trùng khi nhập lại.
  - `BackupExporter` và tiện ích tiến độ `nextProgress`, `chapterNumFromUrl`.
- Room `items` có đủ trường theo `Item` của PC, ngay từ đầu có `notified_latest`, `sync_id`, `progress_rev`, `meta_at`, `deleted_at`. DAO chỉ trả mục chưa xoá cho giao diện.
- `CollectionRepository` đọc tệp bằng bộ chọn tài liệu hệ thống (không cần quyền bộ nhớ), đọc/parse ngoài luồng giao diện, ghi cả lô trong một transaction; ảnh bìa data URL được ghi thành tệp trong `filesDir/covers` theo nội dung, DB chỉ giữ URI tệp; xuất phiên bản 2, nội tuyến ảnh bìa trở lại data URL và bỏ mục đã xoá. Khi nhập đặt `notified_latest = latest`.
- Màn hình khung M1 có nút **Nhập JSON**, **Xuất JSON**, danh sách mục và thông báo kết quả tiếng Việt có dấu.
- Tắt sao lưu đám mây ngay từ đầu: `allowBackup=false`, đủ quy tắc loại trừ `backup_rules.xml` và `data_extraction_rules.xml`.
- Thêm 10 unit test JUnit cho M1: file hợp lệ, mảng trần, phiên bản 1, file hỏng/sai dạng, mục hỏng xen kẽ, chỉ http/https, tiếng Việt có dấu, chương 12.5, nhập lần hai và xuất loại mục đã xoá.

### Lệnh đã chạy và kết quả thật

Trong `android/`, với `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot`, `ANDROID_HOME=C:\Users\trang\Android\Sdk`, `GRADLE_USER_HOME=<repo>\.gradle-home`, `ANDROID_USER_HOME=<repo>\.android-home`:

```text
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug
BUILD SUCCESSFUL
```

- Lần chạy đầu tiên lỗi biên dịch (thiếu import, một lỗi cú pháp trong `Progress.kt`, `contentResolver` ngoài phạm vi composable); đã sửa. Lần chạy thứ hai có 1 test mới của tôi sai fixture (hai tên đảo thứ tự từ); đã sửa fixture, không nới test hay bỏ test nào.
- Kết quả đạt: **10 test, 0 lỗi, 0 bỏ qua**. Lint có 8 cảnh báo đều là gợi ý phiên bản thư viện mới hơn, 0 lỗi.
- APK debug thật: `android/app/build/outputs/apk/debug/app-debug.apk`, **11.282.107 byte** (11,28 MB thập phân). Đây là APK debug, không phải APK release chịu ngân sách ≤ 8 MB.
- Gradle có cảnh báo SDK XML v4 nhưng SDK 35 và build-tools 35.0.0 thực tế đã có sẵn và build thành công; không cài thêm gói, không tự đồng ý giấy phép.

### Những gì chưa kiểm tra được

- Chưa có điện thoại/emulator trong phiên này nên chưa chạy thật giao diện, bộ chọn tài liệu SAF, Room transaction, ghi/đọc tệp bìa trên thiết bị. Các phần Android đó mới được biên dịch và kiểm tra lint; logic thuần đã được unit test JVM.
- Chưa đo kích thước APK release (đặc tả chỉ yêu cầu ở M4).

### Chỗ khác đề bài và lý do

- Không có khác biệt về hành vi. Thêm `mockwebserver` và `kotlinx-coroutines-test` ở phạm vi test (MockWebServer vốn thuộc OkHttp và cần cho cổng M3; coroutines-test phục vụ test bất đồng bộ), không thêm thư viện runtime ngoài danh sách cho M1.
- Ảnh `data:image/` hỏng/không phải một trong năm định dạng ảnh web hỗ trợ base64 sẽ không được ghi vào DB (thành không có bìa) thay vì nhét nguyên chuỗi data vào DB, để giữ yêu cầu ảnh phải là tệp.
