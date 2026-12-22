# Review độc lập app Collection Android (M1–M5)

- **Người review:** model **qwen4-max** (DeepSeek Harness), vai trò lead.
- **Ngày:** 2026-12-22 (Asia/Saigon).
- **Đối tượng:** implement của **deepseek flash** theo đề bài `docs/MOBILE-PLAN.md` (M1→M5), báo cáo `docs/MOBILE-REPORT.md`.
- **Phạm vi:** app Android Kotlin (`android/`) + phần đồng bộ phía PC (`src/main/sync-*`). Không chạy app PC đã cài, không mở dữ liệu thật, không gọi trang truyện thật, không cài/đổi cài đặt điện thoại.

## 1. Đã kiểm tra những gì và kiểm tra thế nào

### 1.1. Xác minh cổng build/test bằng chạy thật (không tin báo cáo)
| Cổng | Lệnh đã chạy | Kết quả thật |
| --- | --- | --- |
| Android (trước sửa) | `gradlew --no-daemon testDebugUnitTest lintDebug assembleRelease` | BUILD SUCCESSFUL; **58 test, 0 lỗi** (khớp báo cáo); APK 2.158.720 byte |
| Android (sau sửa) | như trên, chạy lại toàn bộ | BUILD SUCCESSFUL; **61 test, 0 lỗi, 0 bỏ qua**; lint **0 error / 12 warning**; R8 + shrinkResources bật; APK release **2.158.720 byte ≤ 8 MB** |
| PC | `npm run typecheck` | đạt |
| PC | `npm test` bị sandbox chặn spawn (`EPERM`); chạy thẳng từng file `node test/*.test.mjs` | **13/13 file pass** (101 test) |
| Git | `git log`, `branch`, `.gitignore` | 5 commit mốc + commit báo cáo khớp; nhánh `feat/android`; `.gitignore` đủ 6 mục đề bài |

Unit test Android được **ép chạy lại** (`--rerun`) để chắc chắn không dùng cache. Test PC chạy in-process vì `node --test` spawn tiến trình con bị sandbox chặn — đây là giới hạn môi trường, không phải lỗi code.

### 1.2. Review code tĩnh theo 5 mảng (song song) + tự kiểm chứng
Cử 5 reviewer đọc **toàn bộ** file từng mảng, đối chiếu bản PC gốc (`src/main/*.ts`), rồi lead **tự đọc lại đúng file:line** của từng phát hiện nặng trước khi kết luận/sửa:
1. **Dữ liệu** — Repository, Room DAO/Entity, CoverFiles, ImageCache, BackupParser/Exporter/ImportPlanner, Progress.
2. **UI/WebView** — MainActivity, MainScreen, DetailSheet, ReaderScreen, LoginScreen, SettingsScreen, Components, query/text.
3. **Nền/pin/thông báo** — CollectionApp, CheckCoordinator/Scheduler/Worker, TimeChangeReceiver, NotificationPublisher/Coordinator/Policy, ReminderPolicy, manifest + merged manifest release.
4. **Mạng/nguồn/bảo mật** — SourceHttp/Gateway, NettruyenSource/Parser/Policy, SeriesSource/Parser, SourceError, UrlPolicy, RefreshPolicy, KeystoreVault, SyncPairingStore.
5. **Đồng bộ** — SyncTcpSession/Crypto/Item/Sanitizer/Mapping/Pairing, SyncManager + `sync-protocol/server/service/merge/validate/policy.ts`.

Mỗi mảng đối chiếu đúng tiêu chí đề bài: ngân sách tài nguyên (mục 2), M1 nhập/xuất, M2 giao diện, M3 nguồn+đọc, M4 lịch+thông báo, M5 đồng bộ (mục 4).

## 2. Phát hiện và xử lý

### 2.1. Bug nặng (🔴) — ĐÃ SỬA
| # | Vị trí | Vấn đề | Sửa |
| --- | --- | --- | --- |
| 1 | `MainActivity.kt:92` | Quay màn hình tạo lại Activity, đọc lại intent thông báo cũ → mở lại trình đọc đã Đóng / chạy lại lượt quét mỗi lần xoay | Chỉ tiêu thụ intent khi `savedInstanceState == null`; xoá extra sau khi dùng; mở app dùng `KEEP` |
| 2 | `CollectionRepository.kt:249` | Export đếm mục bằng cách parse LẠI toàn bộ JSON vài MB trên **main thread** → đơ UI/ANR + tốn RAM | Đếm `live.size` có sẵn trong IO, bỏ re-parse |
| 3 | `CollectionRepository.kt:371` | Chống trùng truyện mới dùng `dao.live()` (loại tombstone) → truyện đã xoá bị **thêm lại mỗi lần quét**, trái mục 4 | Dùng `dao.allIncludingDeleted()` |
| 4 | `CollectionRepository.kt:287,509` | Đọc trong app tăng `current/read_url` nhưng **không tăng `progress_rev`** → thua lần sửa tay cũ bên PC khi gộp, mất tiến độ | +1 `progress_rev` (khớp `db.ts:416`), giữ `meta_at` |
| 5 | `KeystoreVault.kt:35` | `encrypt()` không bắt exception Keystore → **crash** ở nút đăng nhập / nhập mã ghép đôi (khoá vô hiệu sau đổi khoá màn hình/OTA, hay gặp Xiaomi) | `encrypt` trả null + tạo lại khoá một lần; caller chạy IO và báo lỗi |
| 6 | `SyncManager.kt:97` | `openSession` ngoài try → PC tắt trả Skipped bị biến thành Failure, hiện snackbar, trái "bỏ qua lặng lẽ ≤3s"; mất thông báo lệch đồng hồ | Đưa vào trong try, giữ Skipped lặng lẽ |
| 7 | `SourceHttp.kt:21` | Watchdog 60s dùng `dispatcher.cancelAll()` chỉ huỷ call async; mọi call ở đây `.execute()` đồng bộ → **hạn 60s vô hiệu** (worst-case ~25 phút) | Tự theo dõi `Call`, huỷ từng call; `fetchFollowed` kiểm tra `isActive` mỗi trang |

### 2.2. Rủi ro (🟡) — ĐÃ SỬA
- `MainActivity.kt:152` — `observeItems()` tạo Flow mới mỗi recomposition → restart collector Room liên tục khi quét. Sửa: `remember { … }`.
- `MainActivity.kt:351-362` — auto-check/auto-sync chạy mỗi lần DB đổi **kể cả đang đọc** (lệch mục 4, tốn pin). Sửa: chỉ chạy ở màn chính.
- `ReaderScreen.kt` / `LoginScreen.kt` — WebView không `onPause()/onResume()` theo lifecycle → JS/timer trang chạy nền ngốn pin. Sửa: `LifecycleEventObserver`.
- `NotificationPublisher.kt:44` — `cancelAll()` xoá nhầm nhắc kiểm tra hôm nay + thông báo thử. Sửa: chỉ cancel theo tag chương mới.
- `NotificationPublisher.kt:165` + `CheckCoordinator.kt:65` — đăng thông báo tải bìa qua mạng NGOÀI hạn 60s. Sửa: bìa chỉ dùng tệp cục bộ; `afterCheck` thêm hạn phụ 5s.
- `CheckScheduler.kt:41` — `REPLACE` mỗi lần mở app huỷ Worker 12:00 đang chạy → mất lượt. Sửa: mở app `KEEP`, đổi giờ/múi giờ mới `REPLACE`.
- `SourceHttp.kt:89` — `downloadImage` đọc trọn body vào RAM rồi mới kiểm tra 10MB → OOM. Sửa: chối sớm theo Content-Length + đọc stream giới hạn; thêm trần trang HTML 16MB.
- `ImageCacheManager.kt:23` — `deleteRecursively()` xoá thư mục cache khi Coil DiskCache đang mở. Sửa: bỏ, chỉ `diskCache.clear()` + `memoryCache.clear()`.
- `SeriesParser.kt:11` / `Progress.kt:13` — `IGNORE_CASE` Kotlin chỉ ASCII, PC dùng `iu`; `\s` Java không khớp NBSP → "CHƯƠNG 12" hoa tiếng Việt trượt. Sửa: `(?iu)` + lớp khoảng trắng Unicode.
- `Progress.kt:24,33` — `chapterNumFromUrl` chỉ xét match đầu, giới hạn `\d{1,5}` (PC lặp tới số >0, `\d+`). Sửa: `findAll` + bỏ giới hạn + decode path.
- `SeriesParser.kt:97` — `lastPageUrl` nối thêm `page=` gây trùng tham số (PC `searchParams.set`). Sửa: `setQueryParameter`.
- `CollectionRepository` (nhiều hàm) — đọc-ghi ngoài transaction, REPLACE cả dòng trên snapshot cũ → quét nền đè mất tiến độ người dùng vừa đọc. Sửa: `updateFresh` đọc lại trong transaction; `applySyncMerged` gộp lại với DB hiện tại rồi mới ghi.
- `SyncManager.kt:160` — giữ TOÀN BỘ bytes bìa trong RAM tới khi ghi. Sửa: ghi từng ảnh ra đĩa ngay, chỉ giữ đường dẫn.
- `LoginScreen.kt:63` / `MainActivity.kt:343,448` — Keystore + `commit()` trên main thread. Sửa: chuyển IO.
- `SettingsScreen.kt:151` — `TimePickerDialog.show()` leak window khi quay màn hình. Sửa: dialog gắn composition, `dismiss` khi rời, state saveable.
- `CollectionRepository.kt:196` — nhập file: OOM/StackOverflowError là Error không bị `catch(Exception)` bắt → crash. Sửa: bắt riêng, báo lỗi tiếng Việt.
- `CollectionRepository.kt:480` — `host.endsWith("nettruyen.gg")` khớp cả `evilnettruyen.gg`. Sửa: so đúng hậu tố `.nettruyen.gg`.
- `sync-protocol.ts:113` — `SocketReader` dồn buffer không giới hạn (pipelining nhiều khung 8MB). Sửa: trần `2×maxFrame+4`, vượt thì ngắt.
- `ReaderScreen.kt:226` — khôi phục cuộn bị kẹp khi ảnh lazy-load làm trang cao lên. Sửa: thử lại một lần nếu `scrollY==0`.
- `MainActivity.kt:150` — `warpInstalled` nhớ một lần, cài WARP xong không hiện nút. Sửa: tính lại mỗi ON_RESUME.

### 2.3. Test thêm (không sửa/bỏ test cũ)
- `ProgressTest`: khớp chữ hoa tiếng Việt, NBSP, số trần 6 chữ số, lặp match đầu = 0.
- `SeriesSourceTest`: keyword hoa tiếng Việt; `lastPageUrl` thay tham số `page` cũ như PC.
- Tổng Android **58 → 61 test**, đều pass.

### 2.4. Rủi ro còn lại / KHÔNG tự sửa (có lý do)
- **`sync-server.ts:203` đếm cả ngắt kết nối vào số lần sai khoá.** Reviewer đề xuất chỉ đếm lỗi giải mã. **Đã thử sửa nhưng hoàn nguyên**: test bắt buộc "sai khoá 5 lần bị khoá 1 phút" mô phỏng sai khoá bằng cách ngắt kết nối sớm; sửa làm hỏng test này, mà đề bài cấm nới test để qua cổng. Rủi ro: điện thoại đóng sớm theo ngân sách 3s có thể góp phần khoá nhầm khoá đúng. Khuyến nghị chủ repo đổi test sang gửi khung sai khoá thật rồi mới phân biệt.
- **Chuẩn hoá URL Kotlin (`java.net.URI`) vs PC (WHATWG `href`).** URL chứa khoảng trắng/Unicode chưa encode có thể cho kết quả khác giữa hai bên. Vector chung hiện pass (URL thông thường). Cần bản chuẩn hoá tương đương WHATWG + vector mới; không sửa nửa vời để tránh tạo lệch mới.
- **Nhãn "+18" (M2).** Cả `types.ts` PC lẫn model Android **không có trường dữ liệu adult** → đề bài thiếu nguồn dữ liệu. Không bịa badge; cần quyết định nguồn (ví dụ cờ thủ công đồng bộ qua `meta_at`).
- **`LoginScreen` coi mọi cookie là đăng nhập thành công.** PC có `verifyLogin`; Android lưu cookie bất kỳ rồi báo "Đã lưu". Tự khắc phục ở lần quét (báo lỗi login). Khuyến nghị port `verifyLogin`.
- **`LOAD_NO_CACHE` + `clearCache(true)` mỗi lần rời màn đọc.** Đây là lệch **có chủ ý đã ghi báo cáo** (chặt hơn "không lưu ảnh trang truyện"); đánh đổi: mở lại chương phải tải lại từ mạng. Giữ nguyên, ghi nhận tốn data/pin hơn.
- **Idempotence tombstone khi `deleted_at < meta_at` của chính nó** (dữ liệu chế/nhập lỗi): merge có thể hồi sinh. Luồng bình thường không tạo trạng thái này; ghi nhận.
- Nit chưa sửa: `ReadingPositionStore` phình theo số chương, state MainScreen reset khi sang Cài đặt, `requestCode` thông báo có thể đụng, `localeCompare` vs code-point, `progress_rev` Int bão hoà, backup sync prettyPrint giữ RAM/chưa dọn bản cũ, `openExternalUrl` trả false câm lặng.

### 2.5. Chỉ kiểm chứng được trên thiết bị thật (chưa làm)
WorkManager/Doze/pin trên HyperOS, autostart Xiaomi; Keystore thật sau đổi khoá màn hình; WebView NetTruyen/Cloudflare/WARP thật; nhóm thông báo + hộp thoại quyền Android 13; quét QR khi thiếu GMS; đồng bộ Wi-Fi thật PC↔điện thoại; ngưỡng OOM/ANR thực tế trên Redmi 14C. Các phần này mới được biên dịch + lint + unit test JVM.

## 3. File đã thay đổi
Android: `MainActivity.kt`, `data/CollectionRepository.kt`, `data/SyncManager.kt`, `data/ImageCacheManager.kt`, `security/KeystoreVault.kt`, `security/SyncPairingStore.kt`, `ui/LoginScreen.kt`, `ui/ReaderScreen.kt`, `ui/SettingsScreen.kt`, `work/CheckScheduler.kt`, `work/CheckCoordinator.kt`, `notifications/NotificationPublisher.kt`, `core/source/SourceHttp.kt`, `core/source/NettruyenSource.kt`, `core/source/SeriesParser.kt`, `core/progress/Progress.kt`; test `ProgressTest.kt`, `SeriesSourceTest.kt`. PC: `src/main/sync-protocol.ts` (`sync-server.ts` đã hoàn nguyên về gốc).

## 4. Kết luận
Báo cáo của deepseek flash **trung thực về cổng** (58 test, APK ≤8MB, commit đúng). Implement đạt phần lớn tiêu chí M1–M5, nhưng có **7 bug nặng** (crash Keystore, mất tiến độ khi đồng bộ, hồi sinh truyện đã xoá, hạn 60s vô hiệu, PC tắt không lặng lẽ, ANR export, xoay màn hình xử lý lại intent) và nhiều rủi ro pin/bộ nhớ. Đã sửa các bug xác nhận được, thêm 3 test parity, chạy lại toàn cổng hai phía đều đạt. Các mục 2.4 là rủi ro còn lại cần quyết định của chủ repo hoặc kiểm chứng trên thiết bị thật.
