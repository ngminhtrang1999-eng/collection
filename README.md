# Collection

Netflix-style desktop tracker cho **phim/series**, **light novel**, **comic/manga**.
Lưu tiến độ đang xem tới đâu, cover art, tự quét chap mới nhất khi mở app.

## Stack
- Electron + electron-vite + React + TypeScript
- SQLite local qua `node-sqlite3-wasm` (không cần Visual C++ build tools)
- Cover + metadata: AniList GraphQL API
- Auto-quét chap mới: scrape trang đọc (generic) hoặc AniList

## Chạy
```bash
npm install
npm run dev      # chạy app (hot reload)
npm run build    # build production vào out/
npm run dist     # đóng gói .exe installer (NSIS) → release/
```
DB lưu tại `%APPDATA%/collection/collection.db`.

> **Build installer:** `npm run dist` cần quyền tạo symbolic link. Nếu lỗi
> `Cannot create symbolic link`, bật **Windows Developer Mode**
> (Settings → Privacy & security → For developers → Developer Mode = On)
> hoặc chạy terminal as Administrator, rồi `npm run dist` lại.

## Tính năng nền (chạy trong tray)
- **Tray icon** (chữ C đỏ): đóng cửa sổ = thu nhỏ xuống tray, app chạy nền.
- **Auto-check định kỳ** (Settings → 15 phút…6 giờ) tự quét chap mới khi chạy nền.
- **Thông báo desktop** + badge tray khi có chap mới. Tắt được trong Settings.
- **Autostart**: chạy thẳng vào tray khi đăng nhập Windows (Settings toggle).
- **Mute từng truyện** (nút 🔔/🔕): bỏ qua auto-check + thông báo cho mục đó.
- **Filter** (All/New/Watching/Plan/Paused/Completed) + **search** + **sort**
  (recently updated / most unread / latest / A–Z).
- **Edit** đầy đủ trong card detail (✎): title, type, cover, link, total.
- **Toast** thay popup. **Export/Import** JSON (kèm ảnh) để chuyển máy.

## Dùng
1. **+ Thêm** → 3 cách:
   - **Đồng bộ NetTruyen** (nút `Đăng nhập & sync`): mở cửa sổ nettruyen.gg để đăng nhập
     1 lần (session lưu lại), app tự lấy **toàn bộ truyện đang theo dõi** → thêm vào thư viện
     kèm cover + chap mới nhất + link đọc. Lần sau chỉ cần bấm `Sync followed comics`.
     Không muốn đăng nhập trong app? Bấm **Dán cookie**: Edge → F12 → Network → request
     `ComicFollowed.aspx` → Copy as cURL → dán vào.
   - **Dán link chap đang đọc** (vd `novelfull.com/reverend-insanity/chapter-870-...html`) → bấm
     **Lấy info** → tự lấy tên + ảnh bìa + số chap hiện tại + trang series để quét chap mới.
   - Hoặc tìm tên trên **AniList** để lấy cover + tổng số chap.
2. (Tuỳ chọn) Dán **link trang đọc** của series → app tự quét chap mới nhất.
3. Nhập/sửa **đang ở chap/tập** mấy.
4. Mở app → tự chạy "Quét chap mới" cho mọi mục `Đang xem`. Mục có chap mới hiện ở hàng **🔥 Có chap mới — xem tiếp** + badge `+N`.
5. Click card → sửa tiến độ, "Bắt kịp", đổi trạng thái, mở trang đọc, xoá.

## Auto-quét hoạt động sao
- `src/main/browser.ts` — `fetchRendered()`: tải trang trong **hidden Chromium window**, chạy JS
  → vượt **Cloudflare** ("Just a moment…") và đọc được site render JS động. Plain `fetch` bị 403.
- `src/main/scraper.ts`:
  - `scanMaxChapter()`: regex bắt số chap lớn nhất (`Chapter/Chương/Chap/Tập/Episode/Ep` + số).
  - `importFromUrl()`: từ link chap → suy ra series URL, lấy title + cover + số chap.
    Adapter theo host (đã có `novelfull.com`); host lạ → fallback OpenGraph (`og:title`/`og:image`).
  - adapter `anilist`: query số chap/tập từ AniList theo media id.
- Chạy ở main process nên **không vướng CORS**.

### Nguồn hỗ trợ
- **Adapter riêng**: novelfull (LN), truyenqq (comic) — `ADAPTERS` trong `src/main/scraper.ts`.
- **MangaDex**: qua API (`src/main/mangadex.ts`) — chap URL là UUID nên cần API.
- **NetTruyen account** (`src/main/nettruyen.ts`): import truyện theo dõi từ
  `nettruyen.gg/Secure/ComicFollowed.aspx` qua endpoint JSON `Secure/GetAccountFollow.aspx`
  (cần đăng nhập → dùng `persist:nettruyen` partition), kèm đọc luôn lịch sử đọc
  (`/lich-su-truyen-tranh?t=3`) để lấy chap đang đọc dở.
- **Generic** (site lạ): tự suy series URL = bỏ segment cuối, đọc `og:image`/`og:title`/`h1`,
  quét chap lớn nhất + pagination. Đa số site comic/LN VN (nettruyen, blogtruyen…) chạy được.

> Một số site (mangadex.org, docln.net, hako…) bị **DNS adblock** trên mạng hiện tại trả về
> `127.0.0.1` → không truy cập được. Đổi DNS (1.1.1.1 / 8.8.8.8) nếu cần dùng.

### Thêm adapter site mới
Thêm vào mảng `ADAPTERS`: khai `match` host, `seriesUrl`, selector `title` + `cover`.
Đưa 1 link chap thật của site → viết selector chính xác.

## Cấu trúc
```
src/
  main/      index.ts (window) · db.ts (SQLite) · ipc.ts · anilist.ts · scraper.ts
             nettruyen.ts (sync truyện theo dõi từ account nettruyen.gg)
  preload/   index.ts (bridge window.api)
  renderer/  React UI: App, Card, Row, AddModal, DetailModal, styles.css
  shared/    types.ts (dùng chung main + renderer)
```
