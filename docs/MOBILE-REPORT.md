# Báo cáo thực hiện app Collection cho Android

> Ghi nhận theo từng mốc, chỉ dùng dữ liệu giả tự tạo. Không mở hay sửa dữ liệu thật, không chạy app PC đã cài, không gọi trang truyện thật và không cài/đổi cài đặt trên điện thoại.

## Bảng mốc

| Mốc | Trạng thái | Commit | Cổng đã chạy |
| --- | --- | --- | --- |
| M1 | Đạt | `6ca85e1ec567f52b42c1b8e43a7a6d62e0b1164c` | `testDebugUnitTest lintDebug assembleDebug` đạt |
| M2 | Đạt | `486693b812109098b31c70f6a2ed1c9df237e909` | `testDebugUnitTest lintDebug assembleDebug` đạt |
| M3 | Đạt | điền khi chốt tổng hợp cuối | `testDebugUnitTest lintDebug assembleDebug` đạt |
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

## M2 — Giao diện

### Đã làm

- Dựng màn chính nền tối theo tinh thần PC: mục **“Chương mới — đọc tiếp”** ở đầu với các thẻ ngang, rồi lưới bìa thích ứng; nhãn `+18` (hoặc số lẻ), tên tối đa 2 dòng, dòng `Chương 5 / 23`. Nhấn giữ thẻ mở trang chi tiết dạng bottom sheet.
- Có đủ bảy bộ lọc: **Tất cả, Chương mới, Đang xem, Dự định, Tạm dừng, Hoàn thành, Lỗi nguồn**; bốn cách sắp xếp (mới cập nhật, nhiều chương mới, tên theo tiếng Việt, chương mới nhất). Tìm kiếm chuẩn hoá Unicode, bỏ dấu kể cả `đ/Đ` và không phân biệt hoa thường; logic lọc/sắp xếp/tìm kiếm thuần Kotlin trong `core.query`, không import Android.
- Trang chi tiết: sửa số chương hiện tại (chấp nhận 12.5), nút **+1 chương** bị giới hạn bởi `latest`, đổi bốn trạng thái, lưu ghi chú, công tắc **Tắt thông báo riêng**, nút **Mở bằng Chrome** (chỉ http/https) và **Xoá truyện** có hộp thoại hỏi lại. Xoá là xoá mềm, giữ dấu vết và không còn xuất hiện trong giao diện.
- Hiển thị **Cập nhật lần cuối**, câu lỗi nguồn dễ hiểu (lỗi NetTruyen khi mất kết nối/hết giờ nói rõ bật WARP và thử lại), trạng thái trống, đang tải, đang làm mới; có kéo xuống để làm mới (được nối nguồn thật ở M3).
- Vùng chạm của nút, chip lọc và thao tác chính đều có `heightIn(min = 48.dp)`; chữ dùng typography `sp` theo cỡ chữ hệ thống. Bộ lọc, truy vấn, cách sắp xếp, mục chi tiết, màn hình hiện tại và vị trí lưới/thanh ngang được giữ bằng state saveable khi quay màn hình.
- Cài đặt: bật/tắt thông báo, chọn giờ kiểm tra 24 giờ (mặc định 12:00), nhập/xuất JSON, hiển thị dung lượng và nút xoá cache ảnh, khu vực đăng nhập/đăng xuất NetTruyen, nút hướng dẫn Xiaomi, nút **Đồng bộ ngay**.
- Ảnh bìa dùng Coil, request có kích thước pixel đúng bằng ô hiển thị (`BoxWithConstraints` + `Precision.EXACT`), cache đĩa riêng `cacheDir/image_cache` giới hạn `50 * 1024 * 1024` byte, bộ nhớ 20%; không lưu ảnh trang truyện. Xoá cache chỉ xoá cache ảnh Coil, không xoá bìa đã lưu trong dữ liệu.
- Thêm 6 unit test M2 (tổng 16): đủ bảy bộ lọc, tìm kiếm không dấu/hoa thường, sắp xếp theo bốn khoá, mục “đọc tiếp”, câu lỗi NetTruyen/WARP và các lý do lỗi khác.

### Lệnh đã chạy và kết quả thật

```text
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug
BUILD SUCCESSFUL
```

- Lần chạy M2 đầu lỗi biên dịch suy luận kiểu của `Collator`; lần sau lỗi literal `Int`/`Double` trong test mới; ba lần tiếp theo phát hiện kỳ vọng thứ tự sắp xếp của test mới sai so với quy tắc giảm dần/collation tiếng Việt. Đã sửa mã và sửa kỳ vọng test mới cho đúng hành vi; không bỏ hay nới test nào.
- Kết quả đạt: **16 test, 0 lỗi, 0 bỏ qua**. Lint còn 8 cảnh báo phiên bản thư viện mới hơn, 0 lỗi.
- APK debug thật: `android/app/build/outputs/apk/debug/app-debug.apk`, **11.411.139 byte** (không tính ngân sách release).

### Những gì chưa kiểm tra được

- Chưa chạy giao diện trên điện thoại/emulator: chưa thể kiểm tra thực tế thao tác nhấn giữ, kéo làm mới, xoay màn hình, cỡ chữ hệ thống, ảnh bìa tải từ mạng hay việc giải mã đúng pixel của Coil. Mới xác nhận biên dịch, lint và test logic thuần.
- Chưa đo cache thực tế sau khi tải ảnh trên thiết bị; mới cấu hình trần 50 MB.

### Chỗ khác đề bài và lý do

- Vì làm đúng thứ tự M1 → M2 → M3 → M4 → M5, tại riêng commit M2 chưa có mạng nguồn truyện và trình đọc: chạm thẻ mở `read_url` (hoặc `source_url`) bằng trình duyệt, nút kiểm tra/kéo làm mới báo rõ tính năng kiểm tra sẽ hoạt động ở M3; đăng nhập NetTruyen báo có ở M3; nút mở trang cài đặt Xiaomi/thông báo thử/lần kiểm tra nền có ở M4. Các mục này được nối thật ở các mốc tương ứng, không giả lập kết quả kiểm tra.
- Khi lọc/sắp xếp thêm bốn lựa chọn sắp xếp ngoài yêu cầu bộ lọc để đáp ứng cổng “test cho bộ lọc, sắp xếp”; không thêm thư viện runtime.

## M3 — Nguồn truyện và màn hình đọc

### Đã làm

- Cổng mạng OkHttp + Jsoup thuần Kotlin/JVM trong `core.source`:
  - `parseFollowedPage` chuyển selector PC (`.comics-followed tbody tr`, `a.comic-name`, `a.image img`, hai ô `td.nowrap.chapter`), đọc số chương lẻ, bỏ ảnh mặc định, đọc tổng trang từ link phân trang; `NettruyenSource.fetchFollowed` lấy tối đa 50 trang và gửi cookie đã lưu trong header Cookie (không ghi giá trị cookie ra log/báo cáo/test; test dùng cookie giả `session=test-only`).
  - `syncPatch` chuyển luật PC: `latest` chỉ tăng, `current`/`read_url` chỉ tiến, truyện Hoàn thành không bị sửa, bìa chỉ điền khi trống. Lượt quét NetTruyen đọc một danh sách theo dõi dùng chung, không tải từng trang truyện của các mục đã theo dõi; mục mới trong danh sách được thêm với `notified_latest = latest`, bìa cố gắng tải về tệp nội bộ.
  - Chuyển `latestFromAnchors`, `lastPageUrl`, nhận số chương theo URL/chữ, bỏ qua anchor khác host/slug có tiền tố giống, quét trang đầu và trang phân trang cuối cho TruyenQQ/NovelFull/trang generic.
  - Có `SourceError` với các lý do `offline/unreachable/timeout/http/blocked/moved/gone/no_data/login/no_count/unknown`; Cloudflare chỉ báo `blocked`, không vượt thử thách. Chuyển hướng sang tên miền khác báo `moved`, chuyển tới đường dẫn đăng nhập báo `login`; HTTP 500 báo `http`; đứt kết nối/hết giờ không bao giờ thành “không có chương mới” và không sửa `latest`.
  - `HostBreaker` chuyển từ PC: lỗi tầng host hai lần mới mở (login mở ngay lần đầu), khi mở thì bỏ qua các mục còn lại của nguồn và ghi lỗi; NetTruyen lỗi danh sách thì xử lý các mục NetTruyen bằng lỗi đó, không thử từng trang. Lỗi không phải tầng host như HTTP 500 không mở cầu dao.
- Đăng nhập WebView: mở `https://nettruyen.gg/Secure/Login.aspx`, người dùng tự nhập, app không đọc mật khẩu/ô mật khẩu; nút **Đã đăng nhập xong** mới đọc cookie của WebView, mã hoá AES-256-GCM bằng khoá Android Keystore (`SecretStore`). WebView và OkHttp dùng đúng một hằng User-Agent. WebView chặn popup, chặn file/content, chỉ cho http/https, huỷ khi lỗi chứng chỉ; khi rời màn `onDispose` gọi `stopLoading`, xoá cache WebView và `destroy()`. Cookie WebView được xoá sau khi lưu bản mã hoá và nạp lại từ kho mã hoá khi mở trình đọc, không để CookieManager giữ cookie bền vững dạng rõ. Đăng xuất xoá kho mã hoá và cookie WebView.
- Trình đọc WebView toàn màn hình: thanh trên (**Đóng**), thanh dưới (**Chương trước**, **Chương sau**, **Mở bằng Chrome**) tự ẩn khi cuộn xuống và hiện khi cuộn lên. WebView không có `addJavascriptInterface`, `allowFileAccess=false`, `allowContentAccess=false`, tắt truy cập file URL, tắt mixed content, tắt cache HTTP, hỏng chứng chỉ thì `handler.cancel()`; popup bị từ chối; chặn tên miền quảng cáo (danh sách nhỏ trong một file `AdBlockList.kt`) và tên miền khác khi yêu cầu không do cử chỉ người dùng, hiện **“Đã chặn quảng cáo”** kèm **Mở bằng Chrome**.
- Chạm thẻ khi `latest > current` sẽ hỏi link chương sau trên trang `read_url` bằng bộ chọn của PC; không tìm thấy hoặc lỗi mạng thì mở `read_url`; không có `read_url` thì mở `source_url`. URL đổi sang chương cùng host + cùng slug với `source_url` và số chương ≥ `current` mới cập nhật `current`/`read_url`; chương cũ hơn và URL truyện khác không làm đổi tiến độ. Vị trí cuộn lưu theo URL chương trong SharedPreferences nội bộ và khôi phục ở `onPageFinished`; rời trình đọc lưu vị trí và destroy WebView.
- Thêm quyền `android.permission.INTERNET` (M3), `usesCleartextTraffic=true` để đọc được cả liên kết http/https đã cho phép nhập; `allowBackup=false` và quy tắc loại trừ vẫn giữ nguyên.
- Thêm 25 unit test M3 (tổng 41), tất cả dùng HTML mẫu tự viết và MockWebServer trên loopback, không gọi trang thật: 6 trang theo dõi đủ 6 request, giới hạn 50 trang, chưa đăng nhập, chuyển hướng login, HTTP 500, đứt kết nối, Cloudflare, chuyển tên miền, chương lẻ, ảnh mặc định, `syncPatch`/truyện hoàn thành/không lùi tiến độ, HostBreaker, URL truyện khác không đổi tiến độ, bộ chọn chương trước/sau, danh sách chặn quảng cáo.

### Lệnh đã chạy và kết quả thật

```text
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug
BUILD SUCCESSFUL
```

- Các lần chạy M3 có lỗi biên dịch do smart-cast state Compose (`items` là delegated property), thiếu import `sameSite`, test mới gán nhầm thuộc tính `val` trong lambda, và một fixture test viết `chuong-12-5.html` (luật PC đọc chương 12, không phải 12.5 nên test đúng đã không cập nhật). Đã sửa mã/fixture. Sau khi siết thêm việc xoá cookie WebView khỏi CookieManager, đã chạy lại toàn bộ cổng và đạt.
- Kết quả đạt: **41 test, 0 lỗi, 0 bỏ qua**. Lint: **12 cảnh báo, 0 lỗi** (8 gợi ý phiên bản thư viện, 4 `ApplySharedPref` có chủ ý dùng `commit()` đồng bộ khi ghi/xoá kho bí mật).
- APK debug thật: `android/app/build/outputs/apk/debug/app-debug.apk`, **11.503.719 byte**.

### Những gì chưa kiểm tra được

- Chưa chạy WebView, đăng nhập NetTruyen thật, Android Keystore, WARP, Cloudflare thật hay cuộn/cử chỉ thật trên điện thoại: đây là những phần chỉ kiểm tra được trên thiết bị. Không gọi NetTruyen hay trang truyện thật trong test.
- Chưa kiểm tra hành vi trang truyện thật thay đổi cấu trúc HTML sau này; parser chỉ được kiểm chứng với HTML mẫu theo cấu trúc PC.
- Chưa kiểm tra trực tiếp Room/scan tổng hợp trên thiết bị (scan gọi mạng nên không chạy trong unit test JVM); đã test các luật thuần và mạng bằng MockWebServer.

### Chỗ khác đề bài và lý do

- Bản Android không cài AniList/nguồn phim vì đặc tả Android chỉ yêu cầu NetTruyen, TruyenQQ, NovelFull; mục không có `source_url` không được quét tự động. Các mục nhập từ PC vẫn giữ nguyên và xem chi tiết được.
- Cookie được giữ bền vững chỉ ở dạng mã hoá Keystore; CookieManager của WebView bị xoá sau khi lưu và khi rời màn, rồi nạp lại trong bộ nhớ khi đọc. Cách này chặt hơn yêu cầu tối thiểu và không làm mất đăng nhập vì OkHttp đọc bản mã hoá.
- WebView đặt `LOAD_NO_CACHE` và gọi `clearCache(true)` khi destroy; OkHttp không gắn cache đĩa. Không có ảnh trang truyện nào được app chủ động lưu; WebView vẫn có thể có bộ nhớ đệm tạm thời trong phiên đọc do hệ thống quyết định, nhưng bị xoá khi rời màn.
