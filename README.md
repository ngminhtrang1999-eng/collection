# Collection

Netflix-style desktop tracker cho **phim/series**, **light novel**, **comic/manga**.
Lưu tiến độ đang xem tới đâu, ảnh bìa, tự quét chương mới nhất khi mở app và chạy nền trong khay hệ thống.

## Stack
- Electron + electron-vite + React + TypeScript
- SQLite local qua `node-sqlite3-wasm` (không cần Visual C++ build tools)
- Cover + metadata: AniList GraphQL API
- Auto-quét chap mới: scrape trang đọc (generic) hoặc AniList

## Chạy
```bash
npm install
npm run dev        # chạy app (hot reload)
npm run typecheck  # kiểm tra TypeScript
npm test           # test các module thuần trong test/ (node --test, không cần framework)
npm run build      # build production vào out/
npm run dist       # đóng gói .exe installer (NSIS) → release/
```
Mở app lần thứ hai khi app đang chạy chỉ đưa cửa sổ cũ lên trước (single instance).
`npm run dist` cần quyền tạo symbolic link — nếu lỗi `Cannot create symbolic link`, bật **Windows
Developer Mode** (Settings → Privacy & security → For developers) rồi chạy lại.

> **Không đặt thư mục dự án trong OneDrive** — OneDrive sẽ đồng bộ cả `node_modules`
> và làm cài đặt/build cực chậm.

## Dữ liệu nằm đâu (`%APPDATA%/collection/`)
- `collection.db` — SQLite: items + settings (cookie NetTruyen mã hoá, nếu máy cho phép).
- `covers/` — ảnh bìa **không còn** nằm trong DB dưới dạng chuỗi `data:image/...` nữa: mỗi ảnh
  là một file đặt tên theo sha256 của ảnh, DB chỉ giữ tham chiếu `cover://img/<tên>` và app phục
  vụ ảnh qua scheme `cover://` đã đăng ký privilege (`standard` + `secure`). DB cũ có chuỗi
  data: sẽ tự chuyển sang file ở lần bật app tiếp theo. File **không bao giờ bị xoá tự động** —
  các bản sao lưu ở `backups/` vẫn trỏ tới tên file; ảnh thiếu chỉ khiến export mất bìa đó.
- `backups/` — 1 snapshot `collection-YYYY-MM-DD.db` **mỗi ngày** (chụp trước khi mở DB),
  giữ **7** bản gần nhất, bản cũ hơn tự xoá.
- **Khôi phục backup:** thoát hẳn app (menu khay → `Thoát`), copy file backup đè lên
  `collection.db`, rồi mở lại app.

## Tính năng nền (chạy trong tray)
- **Tray icon** (chữ C đỏ): đóng cửa sổ = thu nhỏ xuống tray, app chạy nền; menu khay có
  `Mở Collection`, `↻ Kiểm tra chương mới`, `Thoát`.
- **Auto-check định kỳ** (Cài đặt ⚙ → Tắt/Mỗi 15 phút/Mỗi 30 phút/Mỗi giờ/Mỗi 3 giờ/Mỗi 6 giờ,
  mặc định 30 phút) quét chương mới cho mục `Đang xem`/`Dự định`, bỏ qua mục đã mute.
- **Thông báo desktop** + badge tray khi có chương mới (chỉ khi cửa sổ chính không đang được
  xem). Tắt được trong Cài đặt.
- **Autostart**: chạy ẩn dưới khay khi đăng nhập Windows (Cài đặt toggle).
- **Mute từng truyện** (nút 🔔/🔕 trong card detail): bỏ qua auto-check + thông báo cho mục đó.
- **Filter** (Tất cả / 🔥 Chương mới / ⚠ Lỗi nguồn / Đang xem / Dự định / Tạm dừng / Hoàn thành)
  + **search** (phím `/` hoặc Ctrl+F) + **sort** (Mới cập nhật / Nhiều chương chưa đọc nhất /
  Chương mới nhất / Tên A–Z).
- **Sửa** (`✎ Sửa`) trong card detail: tên, loại, URL ảnh bìa, trang series, link chương đang
  đọc, tổng số. Bìa đang là ảnh đã lưu (file `cover://` hoặc data URL) thì ô bìa để trống kèm
  hint `Đang dùng ảnh đã lưu` — chỉ khi gõ URL mới thì bìa mới đổi.
- **Toast** thay popup. **⬆ Xuất / ⬇ Nhập** JSON version 2 — file xuất kèm theo ảnh bìa
  (inline lại thành data URL) nên tự chứa, chuyển máy được. Import nhận cả mảng bare, file v1
  và v2; mục trùng (cùng loại + tên) bị bỏ qua, dòng lỗi bị đếm chứ không làm hỏng cả lượt nhập.

## Dùng
1. **+ Thêm** → 3 cách:
   - **NetTruyen** — nút `Đăng nhập & đồng bộ` (đã đăng nhập rồi thì `Đồng bộ truyện đã theo dõi`):
     mở cửa sổ nettruyen.gg đăng nhập 1 lần, app đọc **toàn bộ truyện đang theo dõi** từ trang
     `nettruyen.gg/Secure/ComicFollowed.aspx` (bảng HTML server-render, duyệt hết các trang
     phân trang) → thêm vào thư viện kèm bìa (tải về inline), chap mới nhất và chap đang đọc dở.
     Không muốn đăng nhập trong app? Bấm **Dán cookie**: Edge → F12 → Network → request
     `ComicFollowed.aspx` → chuột phải → Copy as cURL → dán vào → `Lưu`.
   - **Dán link chương bạn đang đọc** (vd `novelfull.com/reverend-insanity/chapter-870-...html`)
     → bấm `Lấy thông tin` → tự lấy tên + ảnh bìa + số chap hiện tại + trang series để quét chap mới.
   - Hoặc tìm tên trên **AniList** (bấm `Tìm`, chọn kết quả) để lấy bìa + tổng số chap.
2. Nhập/sửa **đang ở chap/tập** mấy: ô số, nút −/+, `Bắt kịp →N`; truyện có link chương thì
   mũi tên `← Trước` / `Sau →` đi theo đúng link next/prev của trang đọc.
3. Mở app → tự chạy `↻ Kiểm tra chương mới` cho mọi mục `Đang xem`/`Dự định`. Mục có chap mới
   hiện ở hàng **🔥 Chương mới — đọc tiếp** + badge `+N` trên card (nút `+1` ngay trên card để
   đánh dấu đã đọc nhanh).
4. Click card → sửa tiến độ, đổi trạng thái, ghi chú, `🖼 Tải lại bìa + thông tin`,
   mở trang đọc (`▶ Đọc …` / `▶ Mở chương đọc ↗`), xoá.

## Auto-quét hoạt động sao
- `src/main/browser.ts` — `fetchRendered()`: tải trang trong **hidden Chromium window**, chạy JS
  → vượt **Cloudflare** ("Just a moment…") và đọc được site render JS động. Plain `fetch` bị 403.
- Phát hiện chương — `src/main/parse.ts` (`latestFromAnchors`), **không phải "số lớn nhất trên
  trang"**: chỉ nhìn các link `<a>` cùng host với trang series và có đường dẫn khớp slug truyện,
  lấy số sau keyword `Chapter/Chương/Chap/Tập/Episode/Ep/Ch…` (số trong text thường, không có
  keyword thì không tính). Trang 1 hay liệt kê chap cũ trước nên quét thêm trang phân trang cuối
  (`lastPageUrl`) rồi lấy max. Không có link nào khớp thì fallback nhóm link chapter theo thư mục
  cha, chỉ nhận khi nhóm có ≥2 link và không hoà số lượng.
- `src/main/scraper.ts`:
  - `scanSeriesLatest()`: latest từ trang series theo cách trên.
  - `importFromUrl()`: từ link chap → suy ra series URL, lấy title + cover + số chap.
    Adapter theo host (đã có `novelfull.com`, `truyenqq`); host lạ → fallback OpenGraph
    (`og:title`/`og:image`).
  - adapter `anilist`: query số chap/tập từ AniList theo media id; adapter `nettruyen`: đọc thẳng
    danh sách truyện theo dõi của tài khoản (1 lần fetch cho mọi truyện, cache 90 giây).
- Chạy ở main process nên **không vướng CORS**.

### Lỗi nguồn và site đổi domain
- Quét lỗi **không làm thay đổi** `latest/current/tên/bìa/updated_at` đã có: chỉ ghi thêm
  `check_error`, `check_reason`, `fail_count`, `moved_to`, `last_ok`. Card hiện badge ⚠ và detail
  hiện hộp cảnh báo kèm lần thành công gần nhất.
- Một host lỗi "cấp toàn site" (không truy cập được/timeout/blocked/moved/hết hạn đăng nhập)
  2 lần liên tiếp (login: 1) thì các mục còn lại cùng host bị bỏ qua trong cùng lượt quét
  (`HostBreaker`).
- Site chuyển domain: app ghi `moved_to` và hiện nút **`Dùng link mới`** — app **không tự đổi
  theo domain mới**; bạn bấm xác nhận thì link nguồn mới được sửa (và trạng thái lỗi được reset).
- Link chỉ mở qua `safeHttpUrl` (chỉ http/https) nên `data:`/`javascript:`… không bao giờ được
  đưa ra trình duyệt; cookie NetTruyen không bao giờ được log.

### Nguồn hỗ trợ
- **Adapter riêng**: novelfull (LN), truyenqq (comic) — `ADAPTERS` trong `src/main/scraper.ts`.
- **MangaDex**: qua API (`src/main/mangadex.ts`) — chap URL là UUID nên cần API.
- **NetTruyen account** (`src/main/nettruyen.ts`): chỉ đọc trang `Secure/ComicFollowed.aspx`
  (không có endpoint JSON riêng, không đọc trang lịch sử). Đăng nhập dùng partition
  `persist:nettruyen`; cookie chỉ được lưu khi `safeStorage` mã hoá được, và không bao giờ bị log.
  Đồng bộ chỉ đẩy tiến độ (kèm link đọc) tiến lên, không kéo lùi, không đụng mục `Hoàn thành`; bìa chỉ thêm khi thiếu.
- **Generic** (site lạ): tự suy series URL = bỏ segment cuối (chỉ khi segment đó trông như
  chương), đọc `og:image`/`og:title`/`h1`, quét chap từ anchors + phân trang.
  Đa số site comic/LN VN (blogtruyen…) chạy được.

> Một số site (mangadex.org, docln.net, hako…) bị **DNS adblock** trên mạng hiện tại trả về
> `127.0.0.1` → không truy cập được. Đổi DNS (1.1.1.1 / 8.8.8.8) nếu cần dùng.

### Thêm adapter site mới
Thêm vào mảng `ADAPTERS`: khai `match` host, `seriesUrl`, selector `title` + `cover`.
Đưa 1 link chap thật của site → viết selector chính xác.

## Cấu trúc
```
src/
  main/      index.ts (cửa sổ, scheme cover://) · db.ts (SQLite, backup ngày, migration bìa)
             covers.ts + cover-name.ts (file ảnh bìa) · ipc.ts · anilist.ts · scraper.ts
             parse.ts · browser.ts (hidden window) · nettruyen.ts · mangadex.ts · refresh.ts
             refresh-policy.ts · sync-policy.ts · scheduler.ts · settings.ts · backup-policy.ts
             import-data.ts · safe-url.ts · source-error.ts · app-state.ts · tray.ts
  preload/   index.ts (bridge window.api)
  renderer/  React UI: App, Card, Row, FilterBar, AddModal, DetailModal, SettingsModal, toast
  shared/    types.ts · progress.ts · error-text.ts (dùng chung main + renderer)
test/        node --test cho các module thuần (cover-name, parse, backup-policy, import-data, …)
```
