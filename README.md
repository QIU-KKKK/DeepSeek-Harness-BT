# BT search

A BT / magnet resource search panel in the DeepSeek Harness sidebar, plus a read-only Agent Tool `bt_search`. It aggregates 10 sources:

- **Anime Garden** — JSON API aggregating 动漫花园 (dmhy), 蜜柑计划 (Mikan), 萌番组 (Moe) and ANi, exposing the raw provider.
- **Nyaa** — RSS index for anime / raw / audio, with seeders, leechers and `.torrent` links.
- **The Pirate Bay (apibay.org)** — JSON API for movies, TV, games and software, with seeders.
- **磁力猫 / Cilimao** (`cilimao.app` v3.0; mirrors `clm19.vip` / `clm17.vip` / `clm9.in`, tried in order) — Chinese BT index with custom mirror support.
- **DMHY RSS direct** — official DMHY RSS fallback (off by default in `all`).
- **EZTV** — latest TV stream API (English TV; off by default in `all`).
- **Knaben** — aggregate magnet index behind a POST JSON API, with seeders, size and magnet links (on by default in `all`).
- **AcgnX / 末日动漫** (`share.acgnx.se`) — RSS feed with CDATA titles and magnet enclosures; size is parsed from the description (on by default in `all`).
- **TorrentsCSV** (`torrents-csv.com`) — open torrent index JSON with seeders, size and creation time (off by default in `all`).
- **YTS movies** — movie JSON API that expands each film into one item per quality (720p / 1080p / 2160p and more; off by default in `all`).

## Features

- **Multi-source streaming search**: sources run in parallel and each renders as soon as it arrives; failed sources show status chips with individual Retry buttons.
- **Cross-source dedupe**: merges items sharing a 40-char lowercase `infoHash` (32-char Base32 and 40-char Hex both normalized), combining source tags, max seeders and the best magnet / `.torrent`.
- **Local-first view**: switching sort / type / page size / secondary filter recomputes from the result pool without network requests; single-source 磁力猫 paging uses server windows.
- **Broad / precise matching**, **type filter**, and **sorting** by seeders, publish time, size or name, with a `↓` / `↑` descending/ascending toggle (missing values always sink to the bottom).
- **Collapsible filter drawer**, **in-result secondary filter** (space AND, `-exclude`, quick chips `1080p` / `4K` / `HEVC` / `合集` / `有种` and a **Not taken** quick filter hiding resources already taken; one-click Clear Filters clears the secondary filter query, all active quick chips and the size/time presets and resets to page 1, with one-click recovery when filtered results are empty), and **card / compact views**. The drawer adds size ranges (`<1GB` / `1–5GB` / `5–20GB` / `>20GB`) and published-within presets (`24h` / `7 days` / `30 days` / `1 year`).
- **Rich cards**: source color stripe, type pill, sub-provider badges, 3-color seeder badge, size, date, file count, publisher, and up to 4 spec micro-tags (`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`); clicking a micro-tag or the publisher name filters directly (`Shift` / `Alt` + click excludes). Copy feedback (`✓ 已复制`), `.torrent` download and detail-page actions; copying, opening a magnet, downloading a `.torrent` or batch-copying persistently marks the item `✓ 已取` (last 1000 records).
- **Batch actions**: select all on page, batch-copy magnets (newline-separated) and batch favorite with sticky selection bar showing count and total size. Copied / opened / batch-exported magnets automatically get curated public trackers deduplicated and appended (on by default; toggle in Source Settings).
- **Click-to-copy short Hash**: cards end their action row with `#` + the first 8 chars of the 40-char `infoHash` in monospace; clicking copies the full 40-char InfoHash, flips the button to `✓ Hash` and shows an `已复制 InfoHash: xxxxxxxx…` toast. A floating **↑ 顶部** button appears at the bottom-right once the panel scrolls past 360px and smoothly returns to the top (shared by results, history and favorites).
- **Copy for AI**: one click copies the top 20 filtered items as a compact prompt to paste into DSH chat for AI comparison.
- **History and favorites**: last 30 searches with delete; up to 500 favorites with local search, batch copy, `.txt` export, JSON backup export and validated incremental de-duplicating import, and confirmed clear.
- **Source settings**: choose which sources participate in `all`, set custom 磁力猫 mirrors, test connectivity/latency of every source, toggle **Auto-append public trackers** (on by default) and clear the **Taken** history.
- **Agent Tool `bt_search`**: read-only, bounded (limit 1–20, default 10), `sort` default `seeders`, optional `order` (`desc` / `asc`), `minSeeders`, `minSizeMB`, `maxSizeMB`, `recentDays`, `exclude` and `includeMagnet`; returns compact summaries with 40-char `infoHash`.
- **Pagination**: selectable page size (10 / 20 / 50 / 100, default 20, remembered) with a web-style pager below the list (previous / next / page numbers / jump-to-page); `←` / `→` page through results when no input is focused, and `Esc` clears filters (including size/time presets).
- In-memory response cache with a 60 s TTL (all-failed/aborted responses are never cached); per-source AbortController with 10s/6s timeouts and `Host` upstream cancellation on close.

## Desktop client

The same search engine is also available as a standalone Windows app in [desktop/](desktop/README.md)
(no DSH required), with 11 sources (the 10 plugin sources — 磁力猫, Anime Garden, Nyaa, The Pirate Bay, DMHY direct, EZTV, Knaben, 末日动漫 AcgnX, TorrentsCSV, YTS movies — plus BTDig):

- **Installer** (Windows 10/11 x64, per-user install, no admin rights):
  [BT-Search-Setup-1.2.2-win64.exe](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Setup-1.2.2-win64.exe)
  — installs to `%LOCALAPPDATA%\Programs\BT搜索`, creates desktop / Start-menu shortcuts and
  an uninstall entry, and imports the bundled self-signed certificate by default so the app
  itself no longer trips SmartScreen. The installer may still show one "unknown publisher"
  prompt on first run (More info → Run anyway).
- **Portable**: [BT-Search-Portable-1.2.2-win64.zip](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Portable-1.2.2-win64.zip)
  — unzip anywhere and run `BT搜索\BT搜索.exe`.

SHA256: `7FDCECBE535E77AE3BEE767A78E58B9040C68068356A533168653EC0E18FCB13` (installer),
`837C3053ECA7CE3C4EB14F2116AEBDFCBAFB844232343AD879A6BA852CA00246` (portable zip).

## Android App (Mobile)

A native Kotlin + Jetpack Compose (Material 3) Android app is available in [android/](android/) (Android 8.0+ / API 26–35), with **18 live magnet/infoHash sources** (including BT4G, SolidTorrents, Bangumi.moe, Mikan, TokyoTosho, LimeTorrents, TorrentDownloads), file-type filtering (Video / Image / Audio / Archive / Doc / App & Game), pull-to-refresh, selectable & one-tap copyable title in details, Gemini-inspired floating search UI, FlClash-style deep customization (System / Light / Dark + orthogonal pure-black AMOLED toggle, Material You dynamic color + 8 accent presets, card density, font scale, corner style, HTTP/SOCKS5 proxy, custom 磁力猫 mirrors, SAF JSON backup/import), and a dual-mode adaptive glass-magnet icon that switches automatically with system dark mode:

- **Android APK (v1.2.2)**:
  [BT-Search-Android-1.2.2.apk](https://github.com/QIU-KKKK/DeepSeek-Harness-BT/releases/download/v1.2.2/BT-Search-Android-1.2.2.apk)
  — 2.46 MB signed Release APK, install directly on Android phones.
- SHA256: `0B355396483F3F774BF5B0CD83B027DA4DAEC09E0D8FD869C88533BAE7B8939D`

## How the data is fetched

The browser cannot call 磁力猫 etc. directly: those sites send no CORS headers. The plugin's Host half fetches every upstream inside the DSH process and answers same-origin read-only routes `/plugins/dsh-plugin-bt-search/search` and `/plugins/dsh-plugin-bt-search/health`; the `bt_search` tool shares the same `sources.js` service. Interface details are documented in [docs/SOURCES.md](docs/SOURCES.md).

## Limitations

- 磁力猫 sits behind a click gate. The Host half passes it automatically (`POST act=challenge`) with per-host session isolation, single-flight probing, and a 5-minute circuit breaker with half-open recovery; when it fails only that source reports an error and the other sources still answer.
- 磁力猫 pages its index at 12 items (at most 80 pages / ~960 results per search), and its index is Chinese-only, so an English keyword often finds nothing. `all` merges the top 120 for speed while single-source 磁力猫 can page all 960.
- 磁力猫 matches all words (AND). Broad mode therefore sends only the longest word, unlike Anime Garden's OR behaviour. Nyaa and The Pirate Bay work best with original English titles; EZTV only filters the latest 100 items locally. Knaben / TorrentsCSV / YTS lean towards English indexes; YTS only lists movies and expands each film into one entry per quality (off by default in `all`); 末日动漫 AcgnX is mostly Chinese-language anime.
- Magnet links are handed to the system default BitTorrent client. The plugin does not download anything itself and stores no credentials.
- After updating the Host half, reload the plugin and refresh the browser page once to pick up the new panel.

## Package layout

| File | Purpose |
| --- | --- |
| `index.js` | Host entry: registers the same-origin search and health routes plus the read-only `bt_search` Agent Tool. |
| `sources.js` | Source adapters (Anime Garden, Nyaa, The Pirate Bay, 磁力猫, DMHY, EZTV, Knaben, AcgnX, TorrentsCSV, YTS), cross-source merge, caching and health checks. |
| `client.js` | Client module registered as `dsh-plugin-bt-search`; registers the `sidebar.panellist` icon and the `main` panel. |
| `cordis.patch.yml` | Bundle patch inserting the `bt-search` row. |
| `locale/en.json`, `locale/zh.json` | Plugin title, description and detail document for each locale. |
| `docs/DETAIL.md`, `docs/DETAIL.en.md` | Detail pages shown in the plugin manager. |
| `docs/SOURCES.md` | Data-source notes: endpoints, the click gate, Base32/Hex hash normalization, dedupe and caching. |
| `desktop/` | Standalone Windows desktop client sources and installer build scripts (see [desktop/README.md](desktop/README.md)). |
| `android/` | Native Android mobile app (Kotlin + Jetpack Compose Material 3, 11 sources, dark-mode adaptive icon). |
| `icon.svg` | Plugin icon. |

## Development

No build step: `client.js` is the shipped browser artifact and registers a lazy factory whose id equals the package name. After editing, reinstall the bundle and refresh the page; a Host-half change additionally needs a DSH restart.

```sh
# syntax check
node --check client.js && node --check index.js && node --check sources.js
```

## License

MIT — see [LICENSE](LICENSE).

---

## 中文

在 DSH 左侧栏提供 BT / 磁力资源搜索面板，并注册只读 Agent Tool `bt_search`，聚合 10 个来源：

- **动漫花园聚合（Anime Garden）**——聚合 动漫花园 / 蜜柑计划 / 萌番组 / ANi，透出原始站源。
- **Nyaa**——RSS，动画 / 生肉 / 音乐主力，自带做种数、下载数与 `.torrent` 直链。
- **海盗湾（The Pirate Bay / apibay.org）**——JSON，欧美影视 / 游戏 / 软件，自带做种数。
- **磁力猫**（`cilimao.app` v3.0，镜像 `clm19.vip` / `clm17.vip` / `clm9.in`，按序回退，支持自定义镜像）——中文 BT 索引。
- **动漫花园直连（DMHY RSS）**——官方 RSS 备胎（默认不参与「全部」）。
- **EZTV**——最新美剧流（英文剧集，默认不参与「全部」）。
- **Knaben**——POST JSON API 的聚合型磁力索引，自带做种数、体积与磁力链接（默认参与「全部」）。
- **末日动漫（AcgnX，share.acgnx.se）**——RSS，CDATA 标题 + 磁力 enclosure，从描述中提取体积（默认参与「全部」）。
- **TorrentsCSV（torrents-csv.com）**——开放种子索引 JSON，自带做种数、体积与创建时间（默认不参与「全部」）。
- **YTS 电影**——电影 JSON API，按影片展开 720p / 1080p / 2160p 等多清晰度种子（默认不参与「全部」）。

### 功能

- **多源流式聚合**：并发请求各源，先到先呈现；失败源显示状态徽标与独立「重试」按钮。
- **跨源去重合并**：按 40 位小写 `infoHash` 合并（兼容 32 位 Base32 与 40 位 Hex），合并多源标签、最大做种数与最优磁力 / `.torrent`。
- **本地视图零请求**：切换排序 / 类型 / 每页条数 / 二次筛选只本地重算结果池（单源磁力猫翻页走服务端窗口）。
- **广泛 / 精准**，类型筛选（动画 / 漫画 / 音乐 / 日剧 / RAW / 合集 / 特摄 / 游戏），按做种数 / 发布时间 / 大小 / 名称排序，可用 `↓` / `↑` 切换降序 / 升序（缺失值始终沉底）。
- **可折叠筛选抽屉**、**结果内二次过滤**（空格 AND、`-排除词`、快捷标签 `1080p` / `4K` / `HEVC` / `合集` / `有种` 与隐藏已取用资源的「未取用」快捷过滤；支持一键「清空筛选」同时清空筛选关键词、全部快捷标签与体积/发布时间预设并回到第 1 页，筛选结果为 0 时也可一键点击「清空二次筛选」恢复）与**卡片 / 紧凑双视图**；抽屉新增体积区间（`<1GB` / `1–5GB` / `5–20GB` / `>20GB`）与发布时间（`24小时` / `7天内` / `30天内` / `1年内`）预设。
- **结果卡片**：来源色条、类型胶囊、多源子站标签、三色做种徽标、体积、日期、文件数、发布者，并提取最多 4 个常见规格微标签（`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`），点击微标签或发布者名即可直接筛选（`Shift` / `Alt` + 点击排除）；复制磁力 `✓ 已复制` 反馈、`.torrent` 下载与详情页；复制磁力 / 打开磁力 / 下载 `.torrent` / 批量复制后持久标记「✓ 已取」（最近 1000 条）。
- **批量操作**：本页全选、批量复制全部磁力（换行分隔）、批量收藏，吸底栏显示已选数量与总体积；复制、打开、批量导出磁力时默认自动去重拼接精选公共 Tracker 以加速获取元数据（可在源设置关闭）。
- **可点击短 Hash 复制**：卡片操作行末尾显示 `#` + 40 位 `infoHash` 的前 8 位（等宽字体），点击即复制完整 40 位 InfoHash，按钮短暂变为 `✓ Hash` 并提示「已复制 InfoHash: xxxxxxxx…」；面板滚动超过 360px 时右下角浮出「↑ 顶部」按钮（搜索结果 / 历史 / 收藏页通用），点击平滑滚回顶部。
- **复制给 AI 挑版本**：一键把当前筛选后的前 20 条整理为精简提示词复制到剪贴板。
- **历史与收藏**：历史保留 30 条、可单条删除；收藏最多 500 条，支持搜索、批量复制、导出 `.txt` / JSON 备份、经安全校验的增量去重导入与二次确认清空。
- **源设置**：自由勾选「全部」聚合源、自定义磁力猫镜像并一键测试全部源连通性与耗时；提供「磁力链自动附加公共 Tracker」开关（默认开启）并可清空「已取用」记录。
- **只读 Agent Tool `bt_search`**：默认按做种数排序、返回精简摘要与 40 位 `infoHash`，支持 `limit`（1–20）、`includeMagnet`，以及可选 `order`（`desc` / `asc`）、`minSizeMB`、`maxSizeMB`、`recentDays`、`exclude`（排除词），AI 可一次调用完成体积、时间与排除词精准筛选。
- **分页**：每页条数可选（10 / 20 / 50 / 100，默认 20，记忆上次选择），结果下方为网页式翻页（上一页 / 下一页 / 页码 / 跳页）；非输入状态下可用 `←` / `→` 翻页，`Esc` 可一键清空筛选（含体积与发布时间预设）。
- 60 秒内存缓存（全失败/已取消不缓存）、按源独立超时（通用 10s / 磁力猫 6s）与响应断开时向上游透传取消。

### 桌面客户端

同一套搜索能力另有独立 Windows 桌面版（不依赖 DSH，共 11 个来源：磁力猫 / 动漫花园 / Nyaa / 海盗湾 / DMHY 直连 / EZTV / BTDig / Knaben / 末日动漫 AcgnX / TorrentsCSV / YTS 电影，即插件 10 源 + BTDig），源码与构建脚本见 [desktop/](desktop/README.md)：

- **安装版**（Win10/11 x64，装到当前用户目录，无需管理员）：
  [BT-Search-Setup-1.2.2-win64.exe](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Setup-1.2.2-win64.exe)
  —— 安装到 `%LOCALAPPDATA%\Programs\BT搜索`，自动创建桌面 / 开始菜单快捷方式与卸载项，
  并默认导入随包证书，装完后程序运行不再被 SmartScreen 拦截（安装器自身首次运行仍可能提示一次
  「未知发布者」，点「更多信息 → 仍要运行」即可）。
- **便携版**：[BT-Search-Portable-1.2.2-win64.zip](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Portable-1.2.2-win64.zip)
  —— 解压到任意目录，双击 `BT搜索\BT搜索.exe`。

SHA256：安装包 `7FDCECBE535E77AE3BEE767A78E58B9040C68068356A533168653EC0E18FCB13`，
便携包 `837C3053ECA7CE3C4EB14F2116AEBDFCBAFB844232343AD879A6BA852CA00246`。

### 手机 APP 版本（Android）

另提供原生 Kotlin + Jetpack Compose（Material 3）编写的安卓手机客户端，源码位于 [android/](android/)（支持 Android 8.0+），内置 **18 个带磁力/infoHash 的实时搜索源**（新增 BT4G、SolidTorrents、萌番组、蜜柑计划、TokyoTosho、LimeTorrents、TorrentDownloads），支持**文件类型筛选**（视频 / 图片 / 音频 / 压缩包 / 文档 / 软件游戏）、**结果页下拉刷新**、**详情页长按选中与一键复制标题**、参考 Gemini App 打造的悬浮胶囊高级感界面、参考 FlClash 的深度自定义（跟随系统 / 浅色 / 深色 + 独立纯黑 AMOLED 开关、Material You 动态取色 + 8 色强调色、卡片密度、字号缩放、圆角风格、HTTP/SOCKS5 代理、自定义磁力猫镜像、SAF 收藏夹 JSON 备份/导入），并内置**随手机暗黑模式自动切换的双模式玻璃磁铁图标**：

- **安卓安装包（手机 APP 版本 v1.2.2）**：
  [BT-Search-Android-1.2.2.apk](https://github.com/QIU-KKKK/DeepSeek-Harness-BT/releases/download/v1.2.2/BT-Search-Android-1.2.2.apk)
  —— 2.46 MB，已签名 Release APK，下载到手机即可直接安装。
- SHA256：`0B355396483F3F774BF5B0CD83B027DA4DAEC09E0D8FD869C88533BAE7B8939D`

### 数据怎么来的

浏览器无法直连磁力猫等站点（不返回 CORS 头），因此插件的 Host 半在 DSH 进程内抓取所有上游，再通过同源只读路由 `/plugins/dsh-plugin-bt-search/search` 与 `/plugins/dsh-plugin-bt-search/health` 交给页面；`bt_search` 工具复用同一个 `sources.js` 服务。接口细节见 [docs/SOURCES.md](docs/SOURCES.md)。

### 边界

- 磁力猫有「点击访问」人机验证，Host 半自动完成，按镜像 host 隔离 Cookie、Single-Flight 探测并把连续失败 2 次的镜像熔断 5 分钟（全熔断时半开探测）；失败时只有该来源报错，其它来源照常返回。
- 磁力猫每页 12 条，单次搜索最多可翻 80 页（约 960 条），且是中文索引，纯英文关键词常常没有结果；「全部」来源为速度并入前 120 条，单源磁力猫可翻满 960 条。
- 磁力猫服务端是 AND 语义，因此广泛模式只发最长的一个关键词；Nyaa 与海盗湾建议使用英文原名，EZTV 只拉最新 100 条本地过滤。Knaben / TorrentsCSV / YTS 偏英文索引，YTS 仅收录电影且按清晰度展开为多条种子（默认不参与「全部」）；末日动漫 AcgnX 以中文动画资源为主。
- 磁力链接交由系统默认 BT 客户端处理，插件不下载文件、不保存任何凭据。
- Host 半改动后重载插件并刷新页面一次即可生效。
