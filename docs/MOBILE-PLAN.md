# Đề bài: app Collection cho Android + đồng bộ với PC

## 0. Bối cảnh và luật làm việc

Repo này là app Collection trên PC (Electron + React + TypeScript). Bạn viết thêm **app Android thuần Kotlin** trong thư mục `android/`, rồi (mốc cuối) thêm đồng bộ trực tiếp vào cả hai app.

Máy đích: Redmi 14C, HyperOS, máy phổ thông. Người dùng có 112 mục: 106 từ `nettruyen.gg`, 3 TruyenQQ, 3 NovelFull. Người dùng bật WARP để vào NetTruyen; khi WARP tắt, kết nối bị ngắt giữa chừng.

**Phải làm:**
- Làm đúng thứ tự M1 → M5. Mốc sau chỉ bắt đầu khi cổng của mốc trước đạt. Mỗi mốc một commit (`feat(android): ...`), ở nhánh `feat/android`.
- Mỗi lần sửa xong, chạy lại cổng của mốc. Cổng không đạt sau 3 lần sửa: ghi lỗi vào `docs/MOBILE-REPORT.md`, commit phần đang chạy được và dừng. Riêng M5 lỗi thì không được làm hỏng M1–M4.
- Ghi `docs/MOBILE-REPORT.md` sau mỗi mốc: đã làm gì, lệnh đã chạy và kết quả thật, điều chưa kiểm tra, chỗ làm khác đề bài và lý do.
- Mọi chữ trên màn hình bằng tiếng Việt có dấu.

**Không được:**
- Không push, không merge vào `main`, không đổi nhánh, không sửa gì ngoài thư mục này. Thư mục gốc `C:\Users\trang\OneDrive\Desktop\collection` là của người dùng.
- Không mở, sao chép hay sửa dữ liệu thật ở `%APPDATA%\collection` và `C:\Users\trang\collection-data-backup-20261221`. Test chỉ dùng dữ liệu giả tự tạo.
- Không chạy app PC đã cài. Không cài hay đổi cài đặt trên điện thoại (sẽ làm cùng người dùng vào hôm sau).
- Không gọi NetTruyen hay trang truyện thật trong test. Dùng HTML mẫu tự viết, có cấu trúc như mô tả trong `src/main/nettruyen.ts`.
- Không ghi cookie, khoá ghép đôi hay nội dung bí mật ra log, báo cáo hoặc commit.
- Không xoá, bỏ qua hay nới lỏng test để qua cổng.

## 1. Môi trường

- JDK 17 (Temurin) ở `C:\Program Files\Eclipse Adoptium\jdk-17*`. Android SDK ở `C:\Users\trang\Android\Sdk`.
- Trong phiên làm việc đặt: `JAVA_HOME`, `ANDROID_HOME`, `GRADLE_USER_HOME=<repo>\.gradle-home`, `ANDROID_USER_HOME=<repo>\.android-home`. Thêm hai thư mục đó, `android/local.properties`, `android/**/build/`, `android/.gradle/`, `*.jks` vào `.gitignore`.
- Nếu SDK thiếu gói `platforms;android-35`, `build-tools;35.0.0` hoặc giấy phép chưa được đồng ý: **dừng và báo**. Không tự đồng ý giấy phép. (Đã kiểm tra: các gói này đã cài đủ.) Nếu phải cài thêm, dấu `;` trong tên gói phải đặt trong ngoặc kép khi gọi `sdkmanager.bat`.
- Phiên bản: AGP 8.7.3, Gradle 8.9, Kotlin 2.0.21, compileSdk/targetSdk 35, minSdk 26. Lấy Gradle từ `services.gradle.org` để tạo wrapper, commit wrapper.
- Thư viện được dùng: Jetpack Compose + Material 3, Room (KSP), WorkManager, OkHttp, Jsoup, Coil, kotlinx-serialization, coroutines, Google Code Scanner (M5). Muốn thêm thư viện khác thì ghi lý do vào báo cáo.

## 2. Ngân sách tài nguyên (là yêu cầu, không phải gợi ý)

- APK release (bật R8 + shrinkResources) **≤ 8 MB**.
- Cache ảnh trên đĩa tối đa 50 MB; ảnh bìa giải mã theo đúng cỡ hiển thị; không lưu ảnh trang truyện.
- Không foreground service, không wakelock tự giữ, không `AlarmManager` chính xác, không receiver chạy lúc khởi động ngoài cái của WorkManager, không polling.
- WebView chỉ tồn tại khi màn hình đọc hoặc đăng nhập đang mở; rời màn hình là `destroy()`.

## 3. Các mốc

### M1. Khung app, dữ liệu, nhập file
- Module `android/app`, package `com.collection.tracker`. Tách logic thuần Kotlin (không import Android) vào package `core` để test bằng JUnit.
- Bảng Room `items` theo `Item` trong `src/shared/types.ts`, cộng các cột đồng bộ ở mục 4 (tạo ngay từ đầu) và `notified_latest` (REAL, chương cao nhất đã báo).
- Nhập file JSON xuất từ PC bằng bộ chọn file của hệ thống. Đọc đúng định dạng như `src/main/import-data.ts`: phiên bản 1/2 hoặc mảng trần, bỏ mục hỏng và đếm, chỉ nhận link http/https. Ảnh `data:` ghi thành file trong bộ nhớ app, không nhét vào DB. File có thể vài MB, không được đứng giao diện. Nhập trong một transaction; nhập lần hai không tạo bản trùng (so theo `source_url` chuẩn hoá, rồi loại + tên).
- Khi nhập, đặt `notified_latest = latest` để không báo dồn chương cũ.
- Xuất ra file JSON cùng định dạng.

**Cổng:** `gradlew testDebugUnitTest lintDebug assembleDebug` đạt. Test: file hợp lệ, file hỏng, mục hỏng xen kẽ, nhập hai lần, tiếng Việt có dấu, chương lẻ 12.5.

### M2. Giao diện
- Màn chính tối, cùng tinh thần app PC: mục "Chương mới — đọc tiếp" ở đầu, rồi lưới bìa. Bộ lọc: Tất cả, Chương mới, Đang xem, Dự định, Tạm dừng, Hoàn thành, Lỗi nguồn. Tìm kiếm không phân biệt dấu và hoa thường.
- Thẻ: bìa, tên tối đa 2 dòng, "Chương 5 / 23", nhãn "+18". Chạm thẻ = **đọc tiếp ngay**. Nhấn giữ = trang chi tiết: đổi số chương, +1, trạng thái, ghi chú, tắt thông báo riêng, mở bằng Chrome, xoá (có hỏi lại).
- Kéo xuống để kiểm tra chương mới. Hiện "Cập nhật lần cuối" và lỗi nguồn bằng câu dễ hiểu.
- Vùng chạm ≥ 48dp, chữ theo cỡ hệ thống, có trạng thái trống và đang tải. Quay màn hình không mất vị trí.
- Cài đặt: đăng nhập/đăng xuất NetTruyen, bật/tắt thông báo, giờ kiểm tra (mặc định 12:00), nhập/xuất, dung lượng cache và nút xoá cache, hướng dẫn Xiaomi (M4).

**Cổng:** như M1, thêm test cho bộ lọc, sắp xếp và tìm kiếm không dấu.

### M3. Nguồn truyện và màn hình đọc
**Lấy dữ liệu (OkHttp + Jsoup, chuyển từ code PC):**
- NetTruyen: chuyển `parseFollowedPage`, `fetchFollowed` (tối đa 50 trang), `syncPatch`. Cả danh sách theo dõi khoảng 6 lượt tải; **không** tải từng trang truyện. Truyện mới trong danh sách theo dõi được thêm vào.
- TruyenQQ, NovelFull: tải trang truyện, chuyển các luật trong `src/main/parse.ts` và `src/shared/progress.ts`.
- Chuyển các loại lỗi trong `source-error.ts` và luật "một nguồn hỏng thì bỏ qua các mục còn lại của nguồn đó". Nếu gặp trang Cloudflare: báo `blocked`, không cố vượt.
- Kết nối bị ngắt hoặc hết giờ: "Không vào được NetTruyen. Hãy bật WARP rồi thử lại." Không bao giờ coi lỗi là "không có chương mới", không sửa `latest`.
- Chuyển hướng về trang đăng nhập: "Cần đăng nhập lại NetTruyen".

**Đăng nhập:** WebView mở trang đăng nhập của NetTruyen, người dùng tự nhập; app không đọc mật khẩu. Đăng nhập xong thì lưu cookie, mã hoá bằng khoá trong Android Keystore (AES-GCM). OkHttp dùng cùng User-Agent với WebView. Tắt sao lưu đám mây (`allowBackup=false` và data extraction rules loại trừ hết).

**Đọc trong app:**
- Chạm thẻ: nếu `latest > current`, tìm link chương sau từ trang `read_url` theo luật chương sau của PC (`gotoChapter` trong `src/main/ipc.ts` và `scraper.ts`); không tìm được thì mở `read_url`; không có thì mở `source_url`.
- WebView toàn màn hình, thanh trên/dưới tự ẩn khi cuộn: Đóng, Chương trước, Chương sau, Mở bằng Chrome.
- Khi URL đổi sang một chương **của chính truyện đó** (cùng host, cùng slug với `source_url`): nếu số chương ≥ `current` thì cập nhật `current` và `read_url`. Mở lại chương cũ không làm lùi tiến độ.
- Nhớ vị trí cuộn của chương đang đọc và mở lại đúng chỗ.
- Chặn cửa sổ bật lên; chặn chuyển sang tên miền khác khi người dùng không chủ động, và hiện "Đã chặn quảng cáo" kèm nút mở bằng Chrome. Danh sách nhỏ các tên miền quảng cáo bị chặn, để trong một file.
- An toàn: không `addJavascriptInterface`, tắt truy cập file/content, chỉ http/https, lỗi chứng chỉ thì dừng tải.

**Cổng:** như M1. Test với MockWebServer và HTML mẫu: 6 trang theo dõi, chưa đăng nhập, HTTP 500, kết nối bị ngắt, trang Cloudflare, chuyển tên miền, chương lẻ, truyện đã hoàn thành không bị sửa, không lùi tiến độ, URL của truyện khác không đổi tiến độ.

### M4. Kiểm tra 1 lần/ngày và thông báo
- WorkManager, một công việc duy nhất (unique) hẹn tới **12:00 trưa** kế tiếp; chạy xong tự hẹn lần sau. Điều kiện: có mạng, pin không yếu. Lệch giờ là chấp nhận được. Đổi giờ trong cài đặt hoặc đổi múi giờ thì hẹn lại đúng.
- Ngoài ra chỉ kiểm tra khi mở app và lần kiểm tra trước đã quá 30 phút, hoặc khi kéo làm mới.
- Mỗi lần chạy có thời hạn chung 60 giây. **Không thử lại ngầm**: không vào được NetTruyen (thường do WARP đang tắt) thì kết thúc, chờ tới hôm sau hoặc tới khi người dùng bấm kiểm tra.
- Khi đó gửi đúng 1 thông báo nhắc: "Chưa kiểm tra được chương mới" / "Bật WARP rồi bấm Kiểm tra", nút **Kiểm tra** mở app và kiểm tra ngay. Kiểm tra được rồi thì tự gỡ thông báo nhắc.
- **Kiểm tra tay là cách chính:** nút "Kiểm tra chương mới" rõ ràng ở màn chính (ngoài kéo xuống), có tiến độ và kết quả ("3 truyện có chương mới", "Không có chương mới"). Không vào được thì hiện câu báo WARP kèm nút **Mở WARP** (gói `com.cloudflare.onedotonedotonedotone`, khai báo trong `<queries>`; chưa cài thì ẩn nút) và nút **Thử lại**. App không tự bật WARP.
- Chỉ báo truyện trạng thái Đang xem/Dự định, không bị tắt tiếng, có `latest > max(notified_latest, current)`. Báo xong mới ghi `notified_latest`. Không báo khi người dùng đang ở trong app.
- Thông báo: một nhóm. Mỗi truyện một dòng, "Tên truyện" và "Chương mới: 121 → 123 (bạn đang ở 120)", kèm bìa nhỏ và nút **Đọc tiếp** vào thẳng màn đọc. Quá 5 truyện: 5 thông báo riêng và dòng tóm tắt "Có chương mới ở 12 truyện". Chạm tóm tắt mở bộ lọc Chương mới.
- Kênh "Chương mới" (mức mặc định), kênh "Nhắc kiểm tra" (mức mặc định, tắt riêng được). Hết đăng nhập cũng dùng kênh nhắc. Tổng cộng tối đa 1 thông báo nhắc mỗi ngày.
- Android 13+: xin quyền thông báo sau khi giải thích, không xin ngay lúc mở lần đầu. Bị từ chối thì app vẫn dùng bình thường.
- Trang hướng dẫn Xiaomi: bật "Tự khởi chạy" và đặt pin "Không hạn chế" cho app, có nút mở đúng trang cài đặt (không mở được thì mở trang thông tin ứng dụng). Có nút "Gửi thông báo thử" và dòng "Lần kiểm tra nền gần nhất: ...".

**Cổng:** `gradlew testDebugUnitTest lintDebug assembleRelease` đạt; APK ≤ 8 MB (ghi số thật). Test luật thông báo, tính 12:00 kế tiếp (trước/sau 12h, đổi múi giờ), không báo trùng qua hai lần chạy, không vào được nguồn thì chỉ nhắc 1 lần/ngày và không hẹn thử lại, kiểm tra được thì gỡ nhắc. Bản release tạm ký bằng khoá debug; ghi rõ trong báo cáo.

### M5. Đồng bộ trực tiếp PC ↔ điện thoại
Xem mục 4. Làm hàm gộp và bộ test chung trước, rồi mới tới mạng và giao diện.

**Cổng:** `gradlew testDebugUnitTest lintDebug assembleRelease` đạt, và ở gốc repo: `npm ci`, `npm run typecheck`, `npm test`, `npm run build` đạt. Hai bên cùng chạy `shared-tests/sync-vectors.json` và ra cùng kết quả.

## 4. Đặc tả đồng bộ

**Khi nào chạy:** điện thoại là bên gọi, chỉ khi mở app (tối đa 1 lần/5 phút), khi bấm "Đồng bộ ngay" và khi rời màn đọc. Không chạy nền. PC tắt thì bỏ qua lặng lẽ trong ≤ 3 giây, chỉ hiện "Đồng bộ lần cuối: ...".

**PC:** `net` server trong main process, cổng 47811, **tắt mặc định**, bật ở Cài đặt → "Đồng bộ điện thoại". Tắt là đóng cổng ngay. Hiện mã QR (được thêm gói `qrcode`) và mã chữ để nhập tay; có nút "Huỷ ghép đôi" làm khoá cũ mất hiệu lực. Khoá lưu bằng `safeStorage` như cookie NetTruyen; không mã hoá được thì không cho bật.

**Ghép đôi:** QR chứa danh sách địa chỉ IPv4 của PC, cổng và khoá ngẫu nhiên 32 byte. Điện thoại lưu khoá qua Keystore và thử lần lượt các địa chỉ.

**Giao thức:** TCP, mỗi khung = độ dài 4 byte big-endian + nonce ngẫu nhiên 12 byte + AES-256-GCM(JSON). Trước tiên PC gửi 16 byte thử thách dạng thô; mọi khung hai chiều phải chứa thử thách đó, chiều gửi và số thứ tự, sai thì đóng kết nối. Khung tối đa 8 MB, thời hạn 10 giây, tối đa 2 kết nối cùng lúc, sai khoá 5 lần thì khoá 1 phút. Kiểm tra mọi trường nhận được như khi nhập file.

**Cột thêm ở cả hai bên:** `sync_id` (UUID), `progress_rev` (số nguyên, mặc định 0), `meta_at` (ms), `deleted_at` (ms hoặc null). PC thêm cột theo kiểu `ALTER TABLE` có sẵn trong `db.ts`; dữ liệu cũ nhận `sync_id` mới và `meta_at = updated_at`. Mục xoá được giữ làm dấu vết 180 ngày và không hiện ở bất cứ đâu, kể cả khi quét, xuất hay thông báo.

**Ghép mục:** theo `sync_id`; lần đầu theo `source_url` chuẩn hoá, rồi loại + tên chuẩn hoá. Khi ghép theo cách sau, hai bên thống nhất dùng `sync_id` nhỏ hơn theo thứ tự chữ.

**Luật gộp** (hàm thuần, hai bên cài giống nhau, gộp hai chiều và gộp lại lần nữa phải ra cùng kết quả):
- `current`, `read_url`, `current_label` đi cùng nhau: `progress_rev` lớn hơn thắng; bằng nhau thì `current` lớn hơn thắng; vẫn bằng thì lấy bên có `meta_at` mới hơn. Người dùng tự tay hạ số chương thì `progress_rev` + 1.
- `latest`: lấy số lớn hơn. `total`, `title`, `status`, `note`, `muted`, `source_url`: lấy bên có `meta_at` mới hơn; bằng nhau thì PC thắng. `meta_at` chỉ đổi khi người dùng sửa các trường này, không đổi khi quét hay khi đồng bộ ghi vào.
- Xoá: thắng nếu `deleted_at ≥ meta_at` của bên kia; ngược lại mục sống lại.
- Lệch đồng hồ hai máy quá 5 phút: dừng và báo người dùng.
- `notified_latest`, lỗi nguồn, cookie, cài đặt: không đồng bộ. Bìa: điện thoại tải từ nguồn; mục không có bìa thì xin PC từng ảnh, thu nhỏ còn cạnh dài ≤ 480px.

**An toàn dữ liệu:** trước lần gộp đầu tiên, mỗi bên tự sao lưu. Gộp trong một transaction. Nếu một lần gộp sẽ xoá hơn 10 mục, dừng và hỏi người dùng. PC đang quét thì chờ quét xong.

**Test bắt buộc:** mọi luật trên, gộp hai lần, đọc trên cả hai máy lúc mất mạng, hạ chương có chủ ý, xoá rồi sửa ở bên kia, sai khoá, khung bị sửa, khung quá lớn, phát lại khung cũ, mất kết nối giữa chừng không làm hỏng dữ liệu. Có một test nối server PC thật với client chạy trên Node qua `127.0.0.1`.

## 5. Khi xong

`docs/MOBILE-REPORT.md` phải có: bảng mốc (đạt/không đạt), commit của từng mốc, kích thước APK, đường dẫn APK, số test, danh sách quyền trong manifest và lý do từng quyền, những gì chỉ kiểm tra được trên điện thoại thật.
