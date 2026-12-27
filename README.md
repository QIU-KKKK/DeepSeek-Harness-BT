# BT search

A BT / magnet resource search panel in the DeepSeek Harness sidebar, plus a read-only Agent Tool `bt_search`. It aggregates **22 sources** (all enabled by default, with a 10-way concurrency limit and single-flight dedupe):

- **Anime Garden** — JSON API aggregating 动漫花园 (dmhy), 蜜柑计划 (Mikan), 萌番组 (Moe) and ANi, exposing the raw provider.
- **Nyaa** — RSS index for anime / raw / audio, with seeders, leechers and `.torrent` links.
- **The Pirate Bay (apibay.org)** — JSON API for movies, TV, games and software, with seeders; pure non-ASCII (e.g. pure Chinese) queries short-circuit to an empty result so the upstream does not degrade into site-wide popular English noise.
- **磁力猫 / Cilimao** (`cilimao.app` v3.0; mirrors `clm19.vip` / `clm17.vip` / `clm9.in`, tried in order) — Chinese BT index with custom mirror support.
- **DMHY RSS direct** — official DMHY RSS fallback.
- **EZTV** — latest TV stream API (English TV episodes with seeders).
- **Knaben** — aggregate magnet index behind a POST JSON API, with seeders, size and magnet links.
- **AcgnX / 末日动漫** (`share.acgnx.se`) — RSS feed with CDATA titles and magnet enclosures; size is parsed from the description.
- **TorrentsCSV** (`torrents-csv.com`) — open torrent index JSON with seeders, size and creation time.
- **YTS movies** — movie JSON API that expands each film into one item per quality (720p / 1080p / 2160p and more).
- **BT4G** — RSS magnet index whose item descriptions carry size, file format and InfoHash (no seeders).
- **SolidTorrents** — JSON API (`solidtorrents.eu`, falling back to `solidtorrents.to`), a general magnet library with seeders and numeric categories.
- **萌番组 / Bangumi.moe** — POST JSON API for Chinese anime fansub groups, with seeders and `.torrent` download.
- **蜜柑计划 / Mikan** — RSS (`mikanani.me`, falling back to `mikanime.tv`) for Chinese seasonal anime fansubs, with `.torrent` download.
- **TokyoTosho** — RSS index for Japanese anime / raw / music / light novels; size, magnet and submitter come from the description.
- **LimeTorrents** — RSS index for international movies / TV / games / software, with seeders and `.torrent` direct links.
- **TorrentDownloads** — RSS index for international general magnets, with `info_hash`, category, seeders and leechers.
- **BTDig** — DHT general magnet search; hits carry a magnet link, size and file count (no seeders).
- **BitSearch** — JSON API (`bitsearch.eu`) general magnet library with infoHash, size, seeders / leechers and update time; supports Chinese and English keywords.
- **BTGoogle** — meta-search partial HTML (`btgoogle.com`) aggregating indexes such as TorrentKitty; rows embed a `data-magnet` magnet link, seeders, size and date.
- **AnimeTosho** — anime torrent index HTML (`animetosho.org`) with direct magnet links (Base32 / Hex hash), `.torrent` links, exact bytes, seeders / leechers, file count and submit time.
- **Rutor** — Russian general magnet site HTML (`rutor.info`) with direct magnet links, size, seeders / leechers, Russian-formatted dates and `.torrent` downloads.

## Features

- **Multi-source streaming search with a 10-way concurrency limit + single-flight dedupe**: all 22 sources enter one scheduler with at most 10 requests in flight, and concurrent requests for the same source and keyword share a single Promise; each source renders as soon as it arrives. Failed sources show status chips with individual Retry buttons plus **one-click retry of all failed sources**.
- **Phase 1 visual & smoothness polish**: collapsible advanced filter drawer keeps results near the top; source chips scroll in one row; floating stream status & Toast no longer shift the layout; streaming DOM updates are frame-coalesced; settings modal traps focus and restores it; dark-theme solid accent contrast ≥ 4.5:1; focus-visible rings, reduced-motion and ARIA states are included.
- **Phase 2 reading continuity**: while you scroll through results during streaming, late-arriving sources no longer reorder the visible cards; a floating "↑ 有 N 条新结果 · 点击更新" pill applies the latest pool on click (or automatically after you return to the top). Toast messages now carry ok/err/warn/info tones and longer duration for errors; the home view offers quick example searches and the 22-source footer is collapsed into a `<details>` summary.
- **Phase 3 regression hardening**: retained re-search rows keep complete metadata for favorites/selection (never saving title-only favorites); new searches and updated pills auto-follow until you scroll; stream/toast overlays no longer overlap sticky search or wrapped bulk bars at 601–900px / ≤420px; focus is restored after result/modal updates; toggle groups expose `aria-pressed` and row checkboxes have descriptive labels.
- **Phase 4 reach & large-list polish**: desktop small controls now expose ~40px hit areas without changing their visual sizes (row checkbox 18px inside a 40px label, 40px chips/tabs/pager/modal close, star 40px hit zone) and the current pager page carries `aria-current="page"`.
- **Phase 5 favorites parity & big-font wrap**: desktop and plugin favourites now offer the same sorting choices (最近收藏 / 标题 A→Z / 大小 ↓ / 做种数 ↓, unknown values last); desktop bulk bar stays single-row at 760/600 and wraps only ≤420px; Android batch island adapts to two rows for 2.0x/large selections and favorite metadata also wraps via FlowRow.
- **Phase 6 InfoHash magnet fallback & favorite sorting parity**: plugin and desktop generate a valid `magnet:?xt=urn:btih:` link (plus `dn` from title and optional public trackers) when a source returns only an `infoHash` (40-hex or 32-base32), covering cards, copy/bulk copy, favourites and exports while never trusting invalid or all-zero hashes and preserving existing valid magnets. Android favorite sort now matches plugin/desktop (including 种数 sort and zh-CN collation), persists via app preferences, and empty favourites offer 去搜索 / 清除筛选 actions.
- **Phase 7 magnet parser & data-integrity hardening**: plugin and desktop now parse magnet query params properly (xt-only validation: btih 40-hex/32-base32, pure v2 btmh and legacy sha1 accepted; dn/tr decoys and missing/invalid xt rejected; encoded xt supported), safely encode malformed surrogate titles, sync host-side hash normalization, normalize Base32/uppercase Hashes for display/favourites, validate bulk/imported favourites for completeness, migrate legacy grabbed keys, restore focus in favourites and guard favourite-sort prefs against prototype keys. Android favourite scrolling/header/large-list fixes, corrupt app-prefs backup without default overwrite, and reset-to-defaults source refresh.
- **Phase 8 peer-count sanitization**: all three clients now normalize seeder/leecher counts to integers within `0..10,000,000`; negative values or unsigned-32-bit overflow (e.g. `4294967327`) become unknown `null` instead of sorting to the top or corrupting ≥5/≥20/隐藏死种 filters. Legacy favourites are sanitized read-only for display/sorting without rewriting stored data.
- **Phase 9 type heuristics & favourites input polish**: plugin and desktop now use word boundaries for English music markers (`flac/mp3/ost/album/lossless`) and no longer treat release-group names like `Erai-raws` as RAW (official Nyaa `1_4` RAW category is preserved). Desktop caches parsed favourites by raw localStorage value and coalesces `#fav-search` typing with a 60ms debounce, avoiding repeated JSON.parse/full-list rebuilds for large favourite lists.
- **Phase 10 result export & Android settings virtualization**: plugin and desktop add “导出结果 .txt” to export the complete filtered + sorted result pool (not just the current page) with title, source, type, size, date, sanitized peers and full magnets; trackers follow the current setting, missing/invalid magnets are never fabricated, and 磁力猫 exports clearly state they cover only the loaded window. Android SettingsScreen now uses a LazyColumn with stable keys and per-source rows (offscreen rows are disposed), while keeping 400ms input debounce, slider-commit, whole-row switches, saved tab scroll state, IME insets and dynamic bottom-bar clearance; verified on an Android 15 emulator.
- **Phase 11 type taxonomy accuracy**: all three clients add 电影 (movies) and 剧集 (series) types with matching filters and API enums. Resolution/source tags such as 1080p/2160p/WEBRip no longer imply animation; animation now requires explicit animation cues or known anime release groups. YTS non-animation → 电影, EZTV/TV → 剧集, and anime-only sources (BangumiMoe/Mikan/AnimeTosho) keep OST/合集/RAW while falling back to 动画. Dune Part Two (2024) and similar films now classify as 电影, Game of Thrones episodes/series as 剧集, PC Game/FitGirl/non-video Repack as 游戏, and merge conflicts prefer authoritative source types. Tests: plugin 102, desktop Python 39 + Chrome 11, Android JUnit 93.
- **Phase 12 Android result export**: Android now matches plugin/desktop with a fixed 48dp download action on the results control bar. It snapshots the full filtered+sorted `visibleResults` (not just the viewport), labels scope and in-progress loading honestly, includes sanitized peers, dates and complete magnets (valid original magnet first, InfoHash fallback, tracker setting applied, never fabricated), and saves UTF-8 `.txt` through the system document picker. Export is read-only with no storage/network side effects. Added pure-Kotlin formatter and UI policy tests; JUnitCore 116.
- **Phase 13 mapping/merge hardening**: desktop Nyaa/TPB categories and DMHY RSS categories now match the plugin (Nyaa `1_4` RAW, `6_2` game; TPB `602` manga and title fallbacks; DMHY category mapping), the standalone OP/ED music false positive is removed (`Ed Wood` stays a film), and type conflict resolution is order-independent with specific types never replaced by 其他. Plugin tightens v2 btmh magnets to `1220`+64-hex non-zero, sanitizes export titles (control chars/newlines) and marks in-progress exports as partial. Tests: plugin 105, desktop Python 49, Chrome 11.
- **Phase 14 network resilience**: plugin search flights now reference-count consumers: canceling one caller no longer affects others, while canceling the last one aborts upstream fetches and prevents caching. A 20s aggregate deadline returns partial results plus per-source timeout errors before the 25s tool limit (deadline-triggered partial results are not cached), and 429/503/504 failures get one bounded 400ms retry plus friendly messages. Desktop aligns with a 20s aggregate wait, one 0.4s retry for 429/503/504, friendly rate-limit/unavailable messages, and safe late-result suppression after timeout. Tests: plugin 120, desktop Python 61, Chrome 11.
- **Phase 15 Android networking, source health & 901–950px polish**: Android retries 429/503/504 once after 400ms inside its 14s per-source timeout, shows friendly rate-limit/unavailable messages, and replaces the dead TokyoTosho `.info` mirror with `tokyo-tosho.net`. Plugin and desktop use the same two TokyoTosho mirrors; plugin adds a safe curl fallback for BTDig network failures and detects BTDig CAPTCHA/security-check pages instead of returning silent empty success (desktop does the same and probes the real search endpoint). Desktop `.toolbar-scroll` now stays on one nowrap scrollable row at all widths, eliminating the 901–950px wrap; Chrome 12/12 covers 950/940/920. Tests: plugin 130, desktop Python 67 + Chrome 12, Android JUnit 142.
- **Phase 16 health-probe accuracy & Android CAPTCHA handling**: Android now detects BTDig CAPTCHA/security-check pages before parsing and in health probes (explicit “需要完成人机验证” instead of silent empty success), uses both TokyoTosho mirrors for health checks, gives TokyoTosho a 14s/15s probe budget, and raises the search read timeout to 13s within the 14s outer cap so 10–12s TokyoTosho responses can arrive. Plugin TokyoTosho health uses a 15s slow budget; desktop uses 15s for TokyoTosho search and probes, an 18s aggregate probe wait, and friendly probe error details. Tests: plugin 131, desktop Python 75, Chrome 12, Android JUnit 161.
- **Phase 17 Android device verification & launcher lifecycle fix**: full Android 15 emulator QA verified real multi-source search (1052 results), a fixed 48dp export action outside the scroll row, the system document picker saving an 839,610-byte UTF-8 export, multi-select export cancellation preserving state, dark mode + 2.0x system font layout, and navigation/inset safety. It found and fixed a P2 lifecycle bug where syncing launcher icon aliases during configuration-change `onStop` or immediately on icon-mode selection moved the task to the launcher; alias sync now runs only in true background (not configuration changes) and icon-mode selection applies on returning home. Plugin BTDig health now shares the search curl fallback and reports human verification in about 1.6s instead of a 5s timeout. Tests: plugin 135, Android JUnit 164, desktop Python 75 + Chrome 12 unchanged.
- **Phase 18 Android failed-source details & reachability**: the failed-source pill now sits first in the results control row, fully visible without horizontal scrolling at 1.0x and 2.0x, and opens a menu with one-tap retry-all plus each source's label and actual error reason (for example “BTDig 需要完成人机验证，当前不可用”). Retried sources stream back with the failure pill temporarily hidden, and single/all retry preserve results and navigation state. The 2.0x menu truncation found during emulator QA was fixed by inlining the retry icon instead of using the leading-icon slot. Tests: Android JUnit 176; plugin 135, desktop Python 75 + Chrome 12 unchanged.
- **Phase 19 audit fixes across all clients**: Android fixes the favorites backup/import initial-read race (snapshot at click, `initialLoadDone` guards, transfer buttons disabled until loaded), refetches all enabled sources when clearing a source filter back to all sources, clears `fileType` on home reset, shows real health failure badges/details instead of hardcoded timeout, and only exposes selection semantics in multi-select mode. Plugin fixes BTDig result pages falsely flagged as rate-limited, refetches/reports the clm 120-window for all-source date/size sort changes, adds a 17s timeout to the animes direct fallback, and aligns default name sort to descending. Desktop fixes the same BTDig false positive, adds deterministic all-source hash merging (source priority, trusted-anime type resolution, max peers/size, merged source labels), and whitelists Anime Garden upstream types. Tests: plugin 141, desktop Python 81 + Chrome 13, Android JUnit 210; Android emulator rechecked health details, home file-type reset and favorites export.
- **Phase 20 Rutor parsing & anime-group classification**: plugin and desktop Rutor parsers now select the right-aligned cell that contains a size unit (`15.74 GB`, `4.71 GB`) instead of the preceding comment-count cell (`5`, `3`), eliminating bogus 3–5 byte sizes; decimal-comma sizes are handled without breaking thousands separators. All three clients recognize Russian anime fansub groups AniLibria/AniBaza/AniDub as strong animation cues, so tagged Rutor anime releases classify as 动画 while untagged `[S02]` titles keep existing series rules. Android extracts a pure RutorParser, hardens NBSP handling in size parsing, and adds 9 regressions. Tests: plugin 146 offline, desktop Python 85, Android JUnit 219, Chrome 13 unchanged.
- **Phase 21 StudioBand & remaining audit fixes**: plugin and desktop recognize StudioBand/Studio Band (alongside AniLibria/AniBaza/AniDub) as a strong anime cue across title classification, trusted-anime merge and desktop all-source merging; real Rutor Frieren rows tagged only with StudioBand now classify as 动画 while DreamCast-only rows stay 剧集. Android aligns Rutor size parsing to the right-aligned unit cell, makes RutorPhase20Test cwd-independent, accepts only 2xx CLM mirror roots for health probes, and cancels the in-flight search when launching with no enabled sources. Tests: plugin 148 offline, desktop Python 87 + Chrome 13, Android JUnit 235.
- **Phase 22 SolidTorrents category mapping**: the real SolidTorrents API uses 1 general, 2 movies, 3 TV, 4 anime, 5 software, 6 games, 7 music, 9 books and 10 adult categories; all three clients now derive format and content type from these codes instead of the shifted old table. Real Dune 2024 rows (category 2) now classify as 电影 with Video format instead of 音乐/Audio; anime/TV/music/game rows map correctly, while general/unknown/adult rows fall back to title heuristics. Tests: plugin 149 offline, desktop Python 88, Android JUnit 243, Chrome 13 unchanged.
- **Phase 23 software ISO classification**: SolidTorrents category 5 (software) now always maps to 其他 while keeping the Application format; category 1 general keeps title fallback. The plugin title heuristic no longer treats a bare `.iso` extension as video evidence, so Ubuntu/Windows ISO results classify as 其他 instead of 电影, while movie ISOs with year/quality/source evidence (e.g. `2024.1080p.BluRay.ISO`) remain 电影. Android aligns the category-5 rule and verifies the real Ubuntu ISO API fixture. Tests: plugin 150 offline, desktop Python 89, Android JUnit 245, Chrome 13 unchanged.
- **Phase 24 bounded retry concurrency & health-check budgets**: the Android view model now uses one shared 10-permit semaphore for normal searches, single-source retries and batch retries. Retry-all snapshots failed sources, marks them loading in one state update with one rebuild, then runs one supervised batch job whose sources share the same semaphore. Plugin health aggregation now has a 25-second total deadline: completed probes keep their real results, unfinished sources become explicit timeout placeholders in stable 22-source order, in-flight probes are aborted, and partial/aborted reports are never cached. The plugin client aborts health requests after 30 seconds, cancels stale requests when settings close or the panel unmounts, ignores stale responses, and shows a partial-result hint. Tests: plugin 156 offline, desktop Python 89 (Chrome 13 unchanged), Android JUnit 262.
- **Phase 25 EZTV precision & narrow plugin layout**: EZTV title filtering is unified across the plugin, desktop and Android clients: NFKC/Unicode token matching replaces raw substring or any-token checks; English function words are ignored only when content words remain, while year, season, episode and quality/codec tags are hard constraints. Queries such as `The Last of Us S02E07` no longer match unrelated titles merely because they contain `the` or `us` as a substring; broad mode ignores English function words and was later tightened in Phase 27 so every content token must match. The plugin compact card action group and health-report rows now wrap inside very narrow panels without changing button widths or copy feedback. Tests: plugin 162 offline, desktop Python 93 + Chrome 13, Android JUnit 303.
- **Phase 26 real-environment QA & source-classification fixes**: real Chrome rendered the plugin panel at 340/320/300px and verified compact favorite/search cards (including the selection checkbox) and health reports have zero horizontal overflow (238/238 UI assertions); an Android 15 emulator verified EZTV single-source queries of 6/2/0 results and exported all six as 剧集 with no FATAL/ANR. A read-only audit drove these fixes: explicit music themes (音乐, ost, album, soundtrack, music) keep priority while FLAC/MP3/lossless codec words only mean music without video evidence; desktop LimeTorrents/TorrentDownloads now honor RSS categories; TokyoTosho Raws→RAW and Batch→合集 consistently; Knaben titles decode HTML entities; Android Knaben now uses cachedOrigin plus liveSeeders/livePeers with normalized provider. Video evidence tokens and Knaben provider mappings are aligned across clients. Tests: plugin 165 offline, desktop Python 97 + Chrome 13, Android JUnit 322.
- **Phase 27 EZTV broad precision & Android result-count visibility**: EZTV broad mode now ignores English function words but requires every content token to match, removing shared-word false positives such as `The Last of Us` matching `The Last Leg`; episode/year/quality constraints and the precise global literal filter remain unchanged. Android moves the result count out of the horizontally scrollable control row into the fixed right-side area alongside the export button; real Android 15 emulator verification at 2.0x font shows `6 条` fully on screen before and after scrolling the left controls, with no overlap and no FATAL/ANR. Tests: plugin 165 offline, desktop Python 97 + Chrome 13, Android JUnit 327.
- **Phase 28 EZTV empty-result guidance**: when a normal search returns no results and EZTV is in the active source scope (EZTV selected, or all sources including EZTV), the plugin, desktop and Android empty states show a localized note that EZTV only includes the latest 100 entries and older episodes may be absent, suggesting another source or a retry later. The hint is suppressed for other sources, active filters, cancellation and all-source failures. Real Chrome at 340/320/300px verified wrapping with zero horizontal overflow (224/224 assertions), and an Android 15 emulator verified the hint at 1.0x/2.0x with all empty-state buttons intact, pull-to-refresh working and no FATAL/ANR. Tests: plugin 168 offline (171 including live), desktop Python 101 + Chrome 13, Android JUnit 334.
- **Phase 29 EZTV hint consistency**: the EZTV empty-result hint is now shown whenever EZTV is in the active source scope, the search completes normally, and the raw result pool is empty, regardless of active filters or broad/precise mode; when raw results existed but were filtered out, or the search was cancelled/failed, the hint stays hidden. Plugin, desktop and Android share this rule (Android uses `totalPoolCount`, not `otherSourcesTotalCount`). Android emulator verified the hint under broad and precise modes at 1.0x/2.0x, no hint when a type filter empties existing results, and no EZTV hint for Nyaa, with no FATAL/ANR. Tests: plugin 170 offline, desktop Python 102 + Chrome 13, Android JUnit 336.
- **Phase 30 second audit: Nyaa size, regex parity, TPB decoding and Knaben Books**: desktop Nyaa entries now parse the RSS size (e.g. 70.2 GiB → 75,376,676,044 bytes) instead of `None`; plugin, desktop and Android classification regexes share ASCII boundaries, recognize 全季/全N集 batch markers, and support `S01E20v2` version suffixes; TPB titles are HTML-entity decoded once across all clients (`R&amp;H` → `R&H`, magnet `dn` uses the decoded title); Android TPB category 212 falls back to title classification (`The Last of Us`/`Dune Prophecy` → 剧集) instead of movie; Knaben Books maps to 漫画 only with manga/comic/volume cues (Frieren `v01-14` → 漫画) and otherwise 其他 (Three-Body novel → 其他). Tests: plugin 171 offline (174 including live), desktop Python 106 + Chrome 13, Android JUnit 350.
- **Cross-source dedupe**: merges items sharing a 40-char lowercase `infoHash` (32-char Base32 and 40-char Hex both normalized), combining source tags, max seeders and the best magnet / `.torrent`.
- **Local-first view**: switching sort / type / page size / secondary filter recomputes from the result pool without network requests; single-source 磁力猫 paging uses server windows.
- **File-type filter**: local filtering by **Video / Image / Audio / Archive / Document / Software / Games**, using the source's format / category field first and falling back to title keywords and extensions.
- **Broad / precise matching**, **type filter**, and **sorting** by seeders, publish time, size or name, with a `↓` / `↑` descending/ascending toggle (missing values always sink to the bottom).
- **Collapsible filter drawer**, **in-result secondary filter** (space AND, `-exclude`, quick chips `1080p` / `4K` / `HEVC` / `合集` / `有种` / `≥5种` / `≥20种` / `隐藏死种` 和 a **Not taken** quick filter hiding resources already taken; **隐藏死种** removes only confirmed zero-seed torrents and keeps unknown-seeder sources; one-click Clear Filters clears the secondary filter query, all active quick chips, the file type and the size/time presets and resets to page 1, with one-click recovery when filtered results are empty), and **card / compact views**. The drawer adds file type (Video / Image / Audio / Archive / Document / Software / Games), size ranges (`<1GB` / `1–5GB` / `5–20GB` / `>20GB`) and published-within presets (`24h` / `7 days` / `30 days` / `1 year`).
- **Rich cards**: source color stripe, type pill, sub-provider badges, 3-color seeder badge, size, date, file count, publisher, and up to 4 spec micro-tags (`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`); clicking a micro-tag or the publisher name filters directly (`Shift` / `Alt` + click excludes). Copy feedback (`✓ 已复制`), `.torrent` download and detail-page actions; copying, opening a magnet, downloading a `.torrent` or batch-copying persistently marks the item `✓ 已取` (last 1000 records).
- **One-click title copy**: every result offers a Copy Title button that writes the full title to the clipboard with `✓ 已复制` feedback.
- **Batch actions**: select all on page, batch-copy magnets (newline-separated) and batch favorite with sticky selection bar showing count and total size. Copied / opened / batch-exported magnets automatically get curated public trackers deduplicated and appended (on by default; toggle in Source Settings).
- **Click-to-copy short Hash**: cards end their action row with `#` + the first 8 chars of the 40-char `infoHash` in monospace; clicking copies the full 40-char InfoHash, flips the button to `✓ Hash` and shows an `已复制 InfoHash: xxxxxxxx…` toast. A floating **↑ 顶部** button appears at the bottom-right once the panel scrolls past 360px and smoothly returns to the top (shared by results, history and favorites).
- **Copy for AI**: one click copies the top 20 filtered items as a compact prompt to paste into DSH chat for AI comparison.
- **Export filtered results**: one click downloads every filtered and sorted result (not just the current page) as a UTF-8 `.txt` with full magnet links; the export states its scope, respects the public-tracker setting, never fabricates a magnet, and clearly marks 磁力猫 as only the currently loaded window.
- **History and favorites**: last 30 searches with delete; up to 500 favorites with local search, batch copy, `.txt` export, JSON backup export and validated incremental de-duplicating import, and confirmed clear. When the limit is reached new additions are refused without evicting older items; corrupt/unreadable stored favorites are preserved and writes are blocked with a clear notice instead of being overwritten, and failed storage writes are reported rather than shown as success.
- **Bookmark search history as tags**: star (`☆` / `★`) any recent search on the home view or any History entry to save it as a favorite tag (max 30, trimmed, case-insensitively de-duplicated, newest first, stored locally). The favorite-tag strip appears on both the home view and the History tab: click a tag to search it immediately, click `×` to remove it; clearing history keeps favorite tags.
- **Source settings**: all 22 sources participate in `all` by default; batch-toggle them (select all / clear all), set custom 磁力猫 mirrors, run a one-click speed test of connectivity/latency for every source, toggle **Auto-append public trackers** (on by default) and clear the **Taken** history.
- **Agent Tool `bt_search`**: read-only, bounded (limit 1–20, default 10), `sort` default `seeders`, optional `order` (`desc` / `asc`), `minSeeders`, `minSizeMB`, `maxSizeMB`, `recentDays`, `exclude`, `fileType` (`video` / `image` / `audio` / `archive` / `doc` / `app`) and `includeMagnet`; returns compact summaries with 40-char `infoHash`.
- **Pagination**: selectable page size (10 / 20 / 50 / 100, default 20, remembered) with a web-style pager below the list (previous / next / page numbers / jump-to-page); `←` / `→` page through results when no input is focused, and `Esc` clears filters (including size/time presets).
- In-memory response cache with a 60 s TTL (all-failed/aborted responses are never cached); 10-way concurrency limit + single-flight dedupe; per-source AbortController with 10s / 15s slow-source / 6s timeouts and `Host` upstream cancellation on close.

## Desktop client

The same search engine is also available as a standalone Windows app in [desktop/](desktop/README.md)
(no DSH required), with **22 sources** — the same 22 sources as the plugin, all enabled by default. Results stream in incrementally as each source returns, the UI offers a manual light / dark theme toggle, and Source Settings can batch-toggle sources and run a one-click speed test of every source via `/api/probe`:

- **Bookmark search history as tags**: the same favorite-tags workflow as the plugin and Android app — `☆` / `★` on home recent searches and History rows, a favorite-tag strip on both views (click to search, `×` to remove), max 30 tags with case-insensitive dedupe, newest first, persisted locally; clearing history keeps the tags.
- **Installer** (Windows 10/11 x64, per-user install, no admin rights):
  [BT-Search-Setup-1.2.2-win64.exe](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Setup-1.2.2-win64.exe)
  — installs to `%LOCALAPPDATA%\Programs\BT搜索`, creates desktop / Start-menu shortcuts and
  an uninstall entry, and imports the bundled self-signed certificate by default so the app
  itself no longer trips SmartScreen. The installer may still show one "unknown publisher"
  prompt on first run (More info → Run anyway).
- **Portable**: [BT-Search-Portable-1.2.2-win64.zip](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Portable-1.2.2-win64.zip)
  — unzip anywhere and run `BT搜索\BT搜索.exe`.

SHA256: `2D711849847FE37A7CF350EC686AB5238F535E28009C88A01EC008A5AD330383` (installer),
`7764149E84C76F3E218EE199B2665C0BE93C48E50B83B5D0ED0ECDD7E4F980E7` (portable zip).

## Android App (Mobile)

A native Kotlin + Jetpack Compose (Material 3) Android app is available in [android/](android/) (Android 8.0+ / API 26–35), with **22 live magnet/infoHash sources** (the same 22 sources as the plugin and desktop app, all enabled by default), connection-pool reuse, multi-select search sources, file-type filtering (Video / Image / Audio / Archive / Document / Software / Games), pull-to-refresh, selectable & one-tap copyable title plus system sharing in details, favorite sorting and bookmarked history tags, export of the current filtered/sorted results to UTF-8 `.txt` via the system document picker, Gemini-inspired floating search UI, FlClash-style deep customization (System / Light / Dark + orthogonal pure-black AMOLED toggle, Material You dynamic color + 8 accent presets, card density, font scale, corner style, HTTP/SOCKS5 proxy, custom 磁力猫 mirrors, SAF JSON backup/import), and a dual-mode adaptive glass-magnet icon that switches automatically with system dark mode:

- **Android APK (v1.2.2)**:
  [BT-Search-Android-1.2.2.apk](https://github.com/QIU-KKKK/DeepSeek-Harness-BT/releases/download/v1.2.2/BT-Search-Android-1.2.2.apk)
  — 3.84 MB signed Release APK, install directly on Android phones.
- SHA256: `546FDECD5B5BEBA61769AD5A9768FA69C63469CB681AEC0148B3AB5E2FE84A11`

## How the data is fetched

The browser cannot call 磁力猫 etc. directly: those sites send no CORS headers. The plugin's Host half fetches every upstream inside the DSH process and answers same-origin read-only routes `/plugins/dsh-plugin-bt-search/search` and `/plugins/dsh-plugin-bt-search/health`; the `bt_search` tool shares the same `sources.js` service. Interface details are documented in [docs/SOURCES.md](docs/SOURCES.md).

## Limitations

- 磁力猫 sits behind a click gate. The Host half passes it automatically (`POST act=challenge`) with per-host session isolation, single-flight probing, and a 5-minute circuit breaker with half-open recovery; when it fails only that source reports an error and the other sources still answer.
- 磁力猫 pages its index at 12 items (at most 80 pages / ~960 results per search), and its index is Chinese-only, so an English keyword often finds nothing. `all` merges the top 120 for speed while single-source 磁力猫 can page all 960.
- 磁力猫 matches all words (AND). Broad mode therefore sends only the longest word, unlike Anime Garden's OR behaviour. Nyaa and The Pirate Bay work best with original English titles; EZTV only filters the latest 100 items locally. A pure non-ASCII (e.g. pure Chinese) Pirate Bay query short-circuits to an empty result, because apibay.org would otherwise return site-wide popular English items instead. Knaben / TorrentsCSV / YTS / SolidTorrents / LimeTorrents / TorrentDownloads lean towards English indexes; YTS only lists movies and expands each film into one entry per quality; 末日动漫 AcgnX, 萌番组, 蜜柑计划 and TokyoTosho focus on Chinese / Japanese anime. BT4G, BTDig, 蜜柑计划, TokyoTosho, Anime Garden / AcgnX / DMHY direct and 磁力猫 do not report seeders (`null`), and BT4G is a general magnet library without seeders. BitSearch occasionally exposes overflowed peer counters, which are normalized to `null`; BTGoogle rows have upstream seeders (often 0).
- Magnet links are handed to the system default BitTorrent client. The plugin does not download anything itself and stores no credentials.
- After updating the Host half, reload the plugin and refresh the browser page once to pick up the new panel.

## Package layout

| File | Purpose |
| --- | --- |
| `index.js` | Host entry: registers the same-origin search and health routes plus the read-only `bt_search` Agent Tool. |
| `sources.js` | Source adapters (all 22 sources), cross-source merge, 10-way concurrency limit + single-flight dedupe, file-type detection, caching and health checks. |
| `client.js` | Client module registered as `dsh-plugin-bt-search`; registers the `sidebar.panellist` icon and the `main` panel. |
| `cordis.patch.yml` | Bundle patch inserting the `bt-search` row. |
| `locale/en.json`, `locale/zh.json` | Plugin title, description and detail document for each locale. |
| `docs/DETAIL.md`, `docs/DETAIL.en.md` | Detail pages shown in the plugin manager. |
| `docs/SOURCES.md` | Data-source notes: endpoints, the click gate, Base32/Hex hash normalization, dedupe and caching. |
| `desktop/` | Standalone Windows desktop client sources and installer build scripts (see [desktop/README.md](desktop/README.md)). |
| `android/` | Native Android mobile app (Kotlin + Jetpack Compose Material 3, 22 sources, dark-mode adaptive icon). |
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

在 DSH 左侧栏提供 BT / 磁力资源搜索面板，并注册只读 Agent Tool `bt_search`，聚合 **22 个来源**（默认全部开启，10 路并发限流 + 同源在途请求单飞去重）：

- **动漫花园聚合（Anime Garden）**——聚合 动漫花园 / 蜜柑计划 / 萌番组 / ANi，透出原始站源。
- **Nyaa**——RSS，动画 / 生肉 / 音乐主力，自带做种数、下载数与 `.torrent` 直链。
- **海盗湾（The Pirate Bay / apibay.org）**——JSON，欧美影视 / 游戏 / 软件，自带做种数；对纯非 ASCII（如纯中文）查询短路返回空，避免上游退化成全站热门英文噪声。
- **磁力猫**（`cilimao.app` v3.0，镜像 `clm19.vip` / `clm17.vip` / `clm9.in`，按序回退，支持自定义镜像）——中文 BT 索引。
- **动漫花园直连（DMHY RSS）**——官方 RSS 直连备胎。
- **EZTV**——最新美剧流（英文剧集，自带做种数）。
- **Knaben**——POST JSON API 的聚合型磁力索引，自带做种数、体积与磁力链接。
- **末日动漫（AcgnX，share.acgnx.se）**——RSS，CDATA 标题 + 磁力 enclosure，从描述中提取体积。
- **TorrentsCSV（torrents-csv.com）**——开放种子索引 JSON，自带做种数、体积与创建时间。
- **YTS 电影**——电影 JSON API，按影片展开 720p / 1080p / 2160p 等多清晰度种子。
- **BT4G**——RSS 磁力索引，描述里带体积、文件格式与 InfoHash（不提供做种数）。
- **SolidTorrents**——JSON API（`solidtorrents.eu`，失败回退 `solidtorrents.to`），综合磁力库，带做种数与数字分类。
- **萌番组（bangumi.moe）**——POST JSON API，中文动漫字幕组直连，带做种数与 `.torrent` 下载。
- **蜜柑计划（Mikan）**——RSS（`mikanani.me`，失败回退 `mikanime.tv`），中文新番字幕组，带 `.torrent` 下载。
- **TokyoTosho**——RSS，日漫 / 生肉 / 音乐 / 轻小说综合站，从描述提取体积、磁力与发布者。
- **LimeTorrents**——RSS，国际综合影视 / 游戏 / 软件，带做种数与 `.torrent` 直链。
- **TorrentDownloads**——RSS，国际综合磁力库，带 `info_hash`、分类、做种数与下载数。
- **BTDig**——DHT 综合磁力搜索，结果直接带磁力链、体积与文件数（不提供做种数）。
- **BitSearch**——JSON API（`bitsearch.eu`），综合磁力库，直接返回 infoHash、体积、做种 / 下载数与更新时间，支持中英文关键词。
- **BTGoogle**——元搜索 partial HTML（`btgoogle.com`），聚合 TorrentKitty 等索引，每条结果内嵌 `data-magnet` 磁力链、做种数、体积与日期。
- **AnimeTosho**——动漫种子索引 HTML（`animetosho.org`），结果直接给磁力链（Base32 / Hex hash）、`.torrent` 链接、精确字节数、做种 / 下载数、文件数与提交时间。
- **Rutor**——俄文综合磁力站 HTML（`rutor.info`），结果直接给磁力链、体积、做种 / 下载数、俄文日期与 `.torrent` 下载地址。

### 功能

- **多源流式聚合（10 路并发限流 + 单飞去重）**：全部 22 源进入同一并发调度队列，最多 10 路同时请求上游；同一来源同一关键词的并发在途请求共享同一个 Promise（single-flight）。先到先呈现，失败源显示状态徽标与独立「重试」按钮，并支持**一键重试全部失败源**。
- **跨源去重合并**：按 40 位小写 `infoHash` 合并（兼容 32 位 Base32 与 40 位 Hex），合并多源标签、最大做种数与最优磁力 / `.torrent`。
- **本地视图零请求**：切换排序 / 类型 / 每页条数 / 二次筛选只本地重算结果池（单源磁力猫翻页走服务端窗口）。
- **文件类型筛选**：支持按**视频 / 图片 / 音频 / 压缩包 / 文档 / 软件 / 游戏**本地筛选，优先使用源提供的格式 / 分类字段，缺失时按标题关键词与扩展名启发式判断，零网络请求。
- **广泛 / 精准**，类型筛选（动画 / 漫画 / 音乐 / 电影 / 剧集 / 日剧 / RAW / 合集 / 特摄 / 游戏），按做种数 / 发布时间 / 大小 / 名称排序，可用 `↓` / `↑` 切换降序 / 升序（缺失值始终沉底）。
- **可折叠筛选抽屉**、**结果内二次过滤**（空格 AND、`-排除词`、快捷标签 `1080p` / `4K` / `HEVC` / `合集` / `有种` / `≥5种` / `≥20种` / `隐藏死种` 与隐藏已取用资源的「未取用」快捷过滤；「隐藏死种」只剔除做种数明确为 0 的条目，做种数未知的源仍保留；支持一键「清空筛选」同时清空筛选关键词、全部快捷标签、文件类型与体积/发布时间预设并回到第 1 页，筛选结果为 0 时也可一键点击「清空二次筛选」恢复）与**卡片 / 紧凑双视图**；抽屉新增文件类型（视频 / 图片 / 音频 / 压缩包 / 文档 / 软件 / 游戏）、体积区间（`<1GB` / `1–5GB` / `5–20GB` / `>20GB`）与发布时间（`24小时` / `7天内` / `30天内` / `1年内`）预设。
- **视觉与流畅度优化（阶段 1）**：高级筛选默认收起、结果区更靠上；来源芯片单行横滑；流式状态条与 Toast 悬浮不推动页面；流式结果更新按帧合并并跳过重复 DOM 写入；源设置弹窗具备焦点循环与关闭还原；深色主色白字对比度 ≥ 4.5:1；新增 `:focus-visible` 焦点环、`prefers-reduced-motion` 降级与 tabs/星标/结果区 ARIA 状态。
- **阅读连续性优化（阶段 2）**：流式搜索期间向下阅读时冻结当前可见结果，晚到来源不会挤走正在看的卡片；出现「↑ 有 N 条新结果 · 点击更新」悬浮胶囊，点击或滚回顶部后应用最新结果池；Toast 支持 ok/err/warn/info 语义色调且错误停留更久；首页新增示例搜索快捷词；22 源页脚收起为 `<details>` 数据来源说明。
- **回归加固（阶段 3）**：重搜保留旧卡片期间仍可完整收藏/勾选（不再写入仅标题的残缺收藏）；新搜索与点击更新胶囊后自动跟随直到用户手动滚动；601–900px 流式状态条不再压粘性搜索栏，≤420px Toast 自动避让换行后的批量栏；results/弹窗更新后恢复键盘焦点；切换类 chips 补 `aria-pressed`，行复选框带可读名称。
- **触达与长列表打磨（阶段 4）**：桌面小控件拥有约 40px 命中热区（行勾选框 18px 位于 40px label 内、chips/tabs/分页/弹窗关闭 40px、星标 40px 命中区）且视觉尺寸不变，当前页码带 `aria-current="page"`；DSH 插件收藏列表按 60 条分批渲染并提供「显示更多（还有 N 条）」，批量复制/导出仍覆盖全部筛选结果；Android 结果卡元信息用 FlowRow 自适应换行、底部栏实测高度动态下发留白、关闭系统动画时 Tab/导航/回顶/批量岛走静态分支。
- **收藏体验对齐与大字体收尾（阶段 5）**：桌面与插件收藏夹新增排序（最近收藏 / 标题 A→Z / 大小 ↓ / 做种数 ↓，未知值沉底）；桌面窄屏批量栏在 760/600 保持单行、≤420px 才折行且 Toast 自动避让；Android 批量操作岛在 2.0x 大字体或大批量选择时自动切换两行避免横向溢出，收藏卡元信息与收藏头部按钮使用 FlowRow 换行。
- **InfoHash 磁力补全与收藏排序统一（阶段 6）**：插件与桌面在来源仅返回 `infoHash`（40 位 hex 或 32 位 base32）时自动生成合法 `magnet:?xt=urn:btih:` 链接（标题作为 `dn`，按设置追加公共 tracker），覆盖卡片、复制/批量复制、收藏与导出；已有合法磁力保持优先，全零/非法哈希绝不生成。Android 收藏排序补齐「做种数 ↓」、中文 Collator 标题排序及持久化，与插件/桌面标签一致；空收藏提供「去搜索」、无匹配收藏提供「清除筛选」。
- **磁力解析与数据完整性加固（阶段 7）**：插件与桌面严格按 `xt` 参数校验磁力（支持合法 btih 40hex/32base32、纯 v2 btmh、旧 sha1 与百分号编码 xt；拒绝无 xt/dn 伪哈希/混合非法值），安全处理异常 UTF-16 标题；补齐 Host 侧 hash 规则、Base32/大写 Hash 显示与规范化收藏、批量/导入收藏完整性校验、旧「已取用」key 迁移、收藏页键盘焦点恢复与排序偏好原型键防护。Android 修复收藏排序回顶、头部可滚动（2.0x 横屏）、恢复默认后重新拉取来源、`app_prefs_json` 损坏备份不覆盖、清空/导入筛选词与提示、排序单选语义/输入框标签及大收藏后台排序。
- **做种/下载数异常清洗（阶段 8）**：三端统一把来源返回的做种数/下载数归一为 `0..10,000,000` 的整数；负数或 ~2^32 溢出值（实测 SolidTorrents 的 `4294967327`）转为未知 `null`，不再被当作最高做种数排到前列或污染「≥5种 / ≥20种 / 隐藏死种 / 有种」筛选；旧收藏在展示与排序时只读归一，不改写原存储数据。
- **类型识别与收藏输入打磨（阶段 9）**：插件/桌面英文音乐关键词（`flac/mp3/ost/album/lossless`）改用词边界，`Ghost in the Shell` 不再误判为音乐；`Erai-raws` 等发布组名不再被当成 `RAW`（Nyaa 官方 `1_4` RAW 分类保留）；`Some Movie (2024) Remastered` 等无明确媒体标记标题归为「其他」。桌面收藏解析按 localStorage 原始串缓存，`#fav-search` 输入 60ms 防抖合并重建，500 条收藏下逐键输入更顺畅。
- **结果导出与设置页虚拟化（阶段 10）**：插件/桌面新增「导出结果 .txt」，将当前筛选与排序后的完整结果池（不限当前页）导出为 UTF-8 文本，包含标题、来源、类型、大小、日期、清洗后的做种/下载数与完整磁力链接；Tracker 遵循当前设置、无合法磁力不伪造，磁力猫如实注明仅导出已加载窗口。Android 设置页改为带稳定 key 的 LazyColumn 并按来源逐行虚拟化，保留输入防抖、滑块松手提交、整行开关、Tab 滚动恢复、IME 避让与动态底部留白，已在 Android 15 模拟器验证。
- **类型体系与分类准确性（阶段 11）**：三端新增「电影」「剧集」类型并同步筛选与 API 枚举。1080p/2160p/WEBRip 等规格不再单独证明动画，动画只认明确动画特征或动漫发布组；YTS 非动画电影→电影、EZTV/TV→剧集，萌番组/蜜柑/AnimeTosho 等纯动画来源保留 OST/合集/RAW 等明确类型、普通视频回退动画。`Dune Part Two (2024)` 等电影现归类为电影，`Game of Thrones` 剧集为剧集，`PC Game`/FitGirl/非视频 Repack 为游戏；合并去重优先采信来源明确类型。
- **Android 结果导出（阶段 12）**：Android 结果控制条右侧新增固定 48dp 下载按钮，将当前筛选与排序后的全部 `visibleResults`（不限于视口）快照后导出为 UTF-8 `.txt`，使用系统文件选择器保存。导出含真实范围说明（搜索中标注仅当前已加载部分）、做种/下载清洗、日期、完整磁力（合法原始磁力优先、仅 InfoHash 可补全、按设置追加 Tracker、绝不伪造）；只读、不发请求、不写收藏/已取用/历史。新增纯 Kotlin 格式化器与 UI 契约测试，JUnitCore 116 项通过。
- **类别映射、合并与导出硬化（阶段 13）**：桌面端 Nyaa/TPB 类别映射与 DMHY RSS `<category>` 解析对齐插件（`1_4` RAW、`6_2` 游戏、TPB `602` 漫画、DMHY 动画/日剧/RAW/音乐/合集等），移除裸 `OP/ED` 音乐规则避免 `Ed Wood` 等影片误标；同 infoHash 类型冲突改为集合裁决，结果与线程完成顺序无关，具体类型不会被「其他」覆盖。插件将 v2 `btmh` 磁力收紧为 `1220`+64 位非全零 hex，导出标题折叠换行/制表符/控制字符，并在流式加载中如实标注「仍在加载、非最终完整结果」。测试：插件 105、桌面 Python 49、Chrome 11。
- **网络取消、整体超时与限流重试（阶段 14）**：插件单飞搜索改为消费者引用计数，单个调用方取消不影响其他共享者；最后一个调用方取消时真正中止上游请求且不写缓存。聚合搜索加入 20s 整体 deadline，在 25s 工具超时前返回已到达的部分结果，并把未完成来源标为超时错误；deadline 触发时不缓存残缺结果。所有来源对 429/503/504 做一次有界 400ms 退避重试并输出友好限流/暂不可用文案。桌面端同步 20s 聚合等待、429/503/504 单次 0.4s 重试与友好文案，并阻止超时后迟到线程回写结果。测试：插件 120、桌面 Python 61、Chrome 11。
- **Android 网络重试、来源健康与窄桌面收尾（阶段 15）**：Android 在每源 14s 超时内对 429/503/504 做一次 400ms 可取消退避重试并显示友好限流/暂不可用文案；TokyoTosho 失效的 `.info` 镜像替换为实测可用的 `tokyo-tosho.net`。插件/桌面同步使用 `.se` + `tokyo-tosho.net` 双镜像；插件为 BTDig 网络失败增加安全 curl 回退（无 shell、隐藏窗口、可被取消/deadline 中止），并识别 BTDig 的人机验证/安全校验页，不再把验证页当成“成功 0 条”；桌面同样识别验证页并把健康探测改为真实 search 端点。桌面 `.toolbar-scroll` 在所有宽度保持单行横滑，消除 901–950px 类型/排序折行，950/940/920 结果区起点恢复至约 377px。测试：插件 130、桌面 Python 67 + Chrome 12、Android JUnit 142。
- **健康探测准确性与 Android 验证页处理（阶段 16）**：Android 在 BTDig 解析前与健康探测中识别 reCAPTCHA/安全校验页，明确提示「BTDig 需要完成人机验证，当前不可用」而不再静默返回空结果；TokyoTosho 健康探测使用 `.se` + `tokyo-tosho.net` 双镜像，慢源探测预算 14s/15000ms，并把搜索读超时从 10s 放宽到 13s（外层 14s 仍为最终上限），避免 10–12s 的真实响应被提前截断。插件 TokyoTosho 健康探测改用 15s 慢源预算；桌面 TokyoTosho 搜索与探测均为 15s、一键测速总等待 18s，并统一探测错误的友好文案。测试：插件 131、桌面 Python 75 + Chrome 12、Android JUnit 161。
- **Android 真机级验收与桌面图标生命周期修复（阶段 17）**：Android 15 模拟器实测真实多源搜索（1052 条）、固定 48dp 导出按钮、SAF 文件选择器保存 839,610 字节 UTF-8 导出文件、多选状态导出取消后保持、深色 + 系统 2.0x 字号布局与底部导航/IME 避让均通过。验收发现并修复 P2 生命周期缺陷：配置变更重建（如切字号）的 `onStop` 或设置固定图标模式时立即切换 LauncherLight/LauncherDark 别名，会禁掉当前入口并把任务踢回桌面；现在仅在非配置变更的真实退后台时同步别名，固定图标模式在退回桌面时生效。插件 BTDig 健康检查与搜索共用 curl 回退，真实探测约 1.6s 返回明确的人机验证提示，不再 5s 误报超时。测试：插件 135、Android JUnit 164、桌面 Python 75 + Chrome 12（未变）。
- **失败源原因展示与可达性（阶段 18）**：失败源胶囊现在固定在结果控制条最前，1.0x 与 2.0x 下无需横滑即可完整看到；点开菜单除「一键重试全部失败源」外，还逐源显示中文名与真实错误原因（实测 `BTDig 需要完成人机验证，当前不可用`）。单项重试与全部重试期间失败胶囊暂时隐藏、搜索状态与结果保持；2.0x 下菜单曾出现错误原因被截断，已将重试图标内联到标签行、去掉占宽的 leadingIcon 槽后完整显示且不溢出屏幕。Android JUnit 176；插件 135、桌面 Python 75 + Chrome 12 未变。
- **三端审计问题修复（阶段 19）**：Android 修复收藏备份/导入首读竞态（点击时生成快照、`initialLoadDone` 门禁、未就绪禁用传输按钮），清除来源筛选回全部源时重新拉齐启用源，返回首页清除 `fileType`，健康检查失败显示真实短标签与 detail（不再一律「超时」），结果卡仅在多选模式声明选中语义。插件修复 BTDig 正常结果页被限流短语误杀、全部模式时间/大小排序重取并披露磁力猫前 120 条窗口、animes 直连回退 17s 超时、name 默认降序对齐。桌面端同步 BTDig 限流判定修复，全部源改为确定性 hash 合并（来源优先级、可信动画类型裁决、最大做种/体积、多源标签），并仅向 Anime Garden 透传其支持的 types 枚举。测试：插件 141、桌面 Python 81 + Chrome 13、Android JUnit 210；Android 模拟器复测健康 detail、首页文件类型重置与收藏导出。
- **Rutor 大小解析与动漫分类修复（阶段 20）**：插件与桌面端 Rutor 解析改为选取含尺寸单位的右对齐单元格（`15.74 GB / 4.71 GB`），不再把前面的评论数（`5 / 3`）误当文件大小，消除真实搜索中的 `3 B / 5 B` 异常；大小解析新增小数逗号支持且不破坏千分位。三端将俄语动漫字幕组 AniLibria/AniBaza/AniDub 作为动画强特征，带这些标记的 Rutor 动漫条目正确归类为「动画」，无标记的 `[S02]` 标题保持既有剧集规则。Android 抽出纯 Kotlin `RutorParser`、加固 NBSP 空白处理并新增 9 项回归测试。测试：插件离线 146、桌面 Python 85、Android JUnit 219、Chrome 13 未变。
- **StudioBand 分类与剩余审计修复（阶段 21）**：插件与桌面端把所有动画强特征/可信动画合并正则同步加入 `StudioBand`/`Studio Band`（连同 AniLibria/AniBaza/AniDub），真实 Rutor Frieren 行即便仅标 StudioBand 也归「动画」，DreamCast-only 仍保持「剧集」。Android 将 Rutor 大小解析对齐为只取右对齐且带单位的单元格（标题含 `5 GB` 也不会抢大小）；`RutorPhase20Test` 支持从仓库根/模块目录运行；CLM 健康探测仅接受 2xx 根响应，非 2xx 继续尝试下一镜像；无启用源时先取消旧搜索/推进令牌再提示，旧结果不会回写。测试：插件离线 148、桌面 Python 87 + Chrome 13、Android JUnit 235。
- **SolidTorrents 类别映射修复（阶段 22）**：真实 API 类别码为 `1` 综合/其他、`2` 电影、`3` 剧集、`4` 动画、`5` 软件、`6` 游戏、`7` 音乐、`9` 图书、`10` 成人；三端把文件类型与内容类型映射改为真实类别，不再使用错位的旧表。真实 SolidTorrents 的 Dune 2024（category 2）现在归「电影」且 format 为 `Video`，不再被当「音乐/Audio」；动画、剧集、音乐、游戏分别正确映射，未知/成人类别按标题启发式回退。测试：插件离线 149、桌面 Python 88、Android JUnit 243，Chrome 13 未变。
- **软件 ISO 分类修复（阶段 23）**：SolidTorrents category 5（软件）固定归「其他」，文件类型 format 仍为 Application；category 1 继续标题回退。插件标题启发式不再把单独的 `.iso` 后缀当视频证据，因此 Ubuntu/Windows ISO 结果归「其他」而不再显示为「电影」；带年份/画质/片源证据的电影 ISO（如 `2024.1080p.BluRay.ISO`）仍判「电影」。Android 同步 category 5 规则并用真实 Ubuntu ISO API fixture 验证。测试：插件离线 150、桌面 Python 89、Android JUnit 245，Chrome 13 未变。
- **失败源重试并发与健康检查总预算（阶段 24）**：Android 正常搜索、单源重试与「重试全部失败源」共用同一个 10-permit 信号量；批量重试先按顺序快照失败源，一次状态更新将其置为加载中并只重建一次，再以单个受监督的父任务并发拉取，所有来源仍共用并发上限。插件健康检查聚合新增 25 秒总预算：到点后保留已完成探测的真实结果，未完成来源按固定 22 源顺序补齐为明确的超时占位，主动中止在途 fetch/curl，且部分/超时/取消报告都不进入 20 秒缓存。插件客户端 30 秒超时中止请求，关闭设置或卸载时取消在途检测，旧请求不覆盖新请求状态，并在部分结果时显示提示。测试：插件离线 156、桌面 Python 89（Chrome 13 未变）、Android JUnit 262。
- **EZTV 本地匹配与插件窄布局修复（阶段 25）**：插件、桌面端与 Android 统一 EZTV 标题过滤：按 NFKC/Unicode token 精确匹配，替换旧的整串包含或任一 token 子串 OR；仅当查询还有其它内容词时忽略英文虚词，年份、季、集数、清晰度/编码等作为 HARD 强约束。查询 `The Last of Us S02E07` 不再因为标题含 `the` 或 `us` 子串而返回无关剧集，广泛模式忽略英文虚词（阶段 27 后续进一步收紧为全部内容词命中）。插件紧凑卡片操作组与健康报告逐源行支持在窄面板内换行，复制按钮固定宽度与文案切换保持不变。测试：插件离线 162、桌面 Python 93 + Chrome 13、Android JUnit 303。
- **真实环境验收与来源分类修复（阶段 26）**：真实 Chrome 在 340/320/300px 渲染插件面板，紧凑收藏卡片、带勾选框的搜索结果紧凑卡片与健康报告均无横向溢出（238/238 项 UI 断言）；Android 15 模拟器以 EZTV 单源实测 6/2/0 条结果，导出确认 6 条全为剧集，日志无 FATAL/ANR。只读来源审计推动了以下修复：显式音乐主题（音乐、ost、album、soundtrack、music）保持优先，而 FLAC/MP3/lossless 音频编码仅在无视频证据时判音乐；桌面 LimeTorrents/TorrentDownloads 重新采信 RSS 类别；TokyoTosho Raws→RAW、Batch→合集 三端一致；Knaben 标题解码 HTML 实体；Android Knaben 改用 cachedOrigin 与 liveSeeders/livePeers，并统一归一化 provider。视频规格 token 与 Knaben provider 映射已跨端对齐。测试：插件离线 165、桌面 Python 97 + Chrome 13、Android JUnit 322。
- **EZTV 广泛精确度与 Android 计数可见性（阶段 27）**：EZTV 广泛模式现在忽略英文虚词但要求全部内容词命中，消除 `The Last of Us` 仅因共享 `last` 而命中 `The Last Leg` 等噪声；季/集/年份/规格强约束与精准模式的全局字面过滤保持不变。Android 将结果计数从横向滚动控制条移出，固定在右侧与导出按钮并列；真实 Android 15 模拟器在 2.0x 字号下确认「6 条」首屏完整可见、左滑控制条后位置不变，与导出按钮无重叠，日志无 FATAL/ANR。测试：插件离线 165、桌面 Python 97 + Chrome 13、Android JUnit 327。
- **EZTV 空结果引导（阶段 28）**：当正常搜索没有结果且 EZTV 在本次来源范围内（单选 EZTV，或「全部」包含 EZTV）时，插件、桌面端与 Android 空态显示提示：EZTV 只收录最新 100 条，旧剧集可能不在列表中，可切换其他来源或稍后重试。其他来源、带筛选、取消或全部来源失败时不显示。真实 Chrome 在 340/320/300px 下确认提示换行且无横向溢出（224/224 项断言）；Android 15 模拟器在 1.0x/2.0x 下确认提示完整、空态三个按钮无遮挡、2.0x 下拉刷新可用且无 FATAL/ANR。测试：插件离线 168（含 live 171）、桌面 Python 101 + Chrome 13、Android JUnit 334。
- **EZTV 提示条件三端统一（阶段 29）**：只要 EZTV 在本次来源范围内、搜索正常完成且来源原始结果为空，就显示 EZTV 提示，不再因开启筛选或精准模式而隐藏；若来源有原始结果、只是被筛选或精准匹配清空，或搜索被取消/失败，则继续不显示。插件、桌面端与 Android 共用该规则（Android 使用 `totalPoolCount` 而非 `otherSourcesTotalCount`）。Android 模拟器验证了广泛/精准模式下 1.0x 与 2.0x 的提示显示、类型筛选清空已有结果后不显示、Nyaa 不显示，无 FATAL/ANR。测试：插件离线 170、桌面 Python 102 + Chrome 13、Android JUnit 336。
- **第二轮审计修复：Nyaa 体积、分类正则、TPB 实体与 Knaben Books（阶段 30）**：桌面 Nyaa 现从 RSS 解析体积（如 70.2 GiB → 75,376,676,044 字节），不再为 `None`；插件、桌面与 Android 的分类正则统一 ASCII 边界，合集识别补齐「全季/全N集」，剧集规则支持 `S01E20v2` 版本后缀；三端 TPB 标题统一解码一次 HTML 实体（`R&amp;H` → `R&H`，磁力 `dn` 使用解码后标题）；Android TPB category 212 回退标题分类（The Last of Us / Dune Prophecy → 剧集）而非电影；Knaben Books 仅在标题含漫画/卷号特征时归漫画（Frieren `v01-14` → 漫画），否则归其他（三体小说 → 其他）。测试：插件离线 171（含 live 174）、桌面 Python 106 + Chrome 13、Android JUnit 350。
- **结果卡片**：来源色条、类型胶囊、多源子站标签、三色做种徽标、体积、日期、文件数、发布者，并提取最多 4 个常见规格微标签（`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`），点击微标签或发布者名即可直接筛选（`Shift` / `Alt` + 点击排除）；复制磁力 `✓ 已复制` 反馈、`.torrent` 下载与详情页；复制磁力 / 打开磁力 / 下载 `.torrent` / 批量复制后持久标记「✓ 已取」（最近 1000 条）。
- **一键复制标题**：每条结果提供「复制标题」按钮，一键把完整标题写入剪贴板并给出 `✓ 已复制` 反馈。
- **批量操作**：本页全选、批量复制全部磁力（换行分隔）、批量收藏，吸底栏显示已选数量与总体积；复制、打开、批量导出磁力时默认自动去重拼接精选公共 Tracker 以加速获取元数据（可在源设置关闭）。
- **可点击短 Hash 复制**：卡片操作行末尾显示 `#` + 40 位 `infoHash` 的前 8 位（等宽字体），点击即复制完整 40 位 InfoHash，按钮短暂变为 `✓ Hash` 并提示「已复制 InfoHash: xxxxxxxx…」；面板滚动超过 360px 时右下角浮出「↑ 顶部」按钮（搜索结果 / 历史 / 收藏页通用），点击平滑滚回顶部。
- **复制给 AI 挑版本**：一键把当前筛选后的前 20 条整理为精简提示词复制到剪贴板。
- **导出当前筛选结果**：一键将当前筛选并排序后的全部结果（不限于当前页）导出为 UTF-8 `.txt`，每条包含完整磁力链接；导出文件如实标注来源范围，遵循公共 Tracker 设置，不伪造无合法磁力的链接，磁力猫只导出当前已加载窗口。
- **历史与收藏**：历史保留 30 条、可单条删除；收藏最多 500 条，支持搜索、批量复制、导出 `.txt` / JSON 备份、经安全校验的增量去重导入与二次确认清空。满额后拒绝新增且不淘汰旧项；损坏或不可读的收藏原数据会保留并阻止覆盖，存储写入失败会明确提示而不再误报成功。
- **搜索历史收藏到标签**：首页「最近搜索」与「历史」页的每条记录都可点 `☆` / `★` 收藏为标签（最多 30 个、自动去空白、大小写不敏感去重、新收藏在前并持久化到本地）；收藏标签区常驻首页与历史页，点标签即按该词搜索、点 `×` 移除；清空历史只清空搜索记录，不会删除收藏标签。
- **源设置**：22 个源默认全部参与「全部」聚合，可批量开关（一键全选 / 全不选）、自定义磁力猫镜像并一键测速 / 测试全部源连通性与耗时；提供「磁力链自动附加公共 Tracker」开关（默认开启）并可清空「已取用」记录。
- **只读 Agent Tool `bt_search`**：默认按做种数排序、返回精简摘要与 40 位 `infoHash`，支持 `limit`（1–20）、`includeMagnet`，以及可选 `order`（`desc` / `asc`）、`minSizeMB`、`maxSizeMB`、`recentDays`、`exclude`（排除词）、`fileType`（`video` / `image` / `audio` / `archive` / `doc` / `app`），AI 可一次调用完成体积、时间、文件类型与排除词精准筛选。
- **分页**：每页条数可选（10 / 20 / 50 / 100，默认 20，记忆上次选择），结果下方为网页式翻页（上一页 / 下一页 / 页码 / 跳页）；非输入状态下可用 `←` / `→` 翻页，`Esc` 可一键清空筛选（含体积与发布时间预设）。
- 60 秒内存缓存（全失败/已取消不缓存）、10 路并发限流 + 单飞去重、按源独立超时（通用 10s / 慢源 15s / 磁力猫 6s）与响应断开时向上游透传取消。

### 桌面客户端

同一套搜索能力另有独立 Windows 桌面版（不依赖 DSH，共 **22 个来源**：与插件相同的 22 源，全部默认开启；支持流式增量渲染、手动深浅色主题切换、源设置批量开关与 `/api/probe` 一键测速），源码与构建脚本见 [desktop/](desktop/README.md)：

- **搜索历史收藏到标签**：与插件、Android 三端对齐——首页「最近搜索」与「历史」页的每条记录都可点 `☆` / `★` 收藏为标签，收藏标签区常驻首页与历史页（点标签即搜、点 `×` 移除）；最多 30 个、自动去空白、大小写不敏感去重、新收藏在前并持久化到本地，清空历史保留标签。
- **安装版**（Win10/11 x64，装到当前用户目录，无需管理员）：
  [BT-Search-Setup-1.2.2-win64.exe](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Setup-1.2.2-win64.exe)
  —— 安装到 `%LOCALAPPDATA%\Programs\BT搜索`，自动创建桌面 / 开始菜单快捷方式与卸载项，
  并默认导入随包证书，装完后程序运行不再被 SmartScreen 拦截（安装器自身首次运行仍可能提示一次
  「未知发布者」，点「更多信息 → 仍要运行」即可）。
- **便携版**：[BT-Search-Portable-1.2.2-win64.zip](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/download/v1.2.2/BT-Search-Portable-1.2.2-win64.zip)
  —— 解压到任意目录，双击 `BT搜索\BT搜索.exe`。

SHA256：安装包 `2D711849847FE37A7CF350EC686AB5238F535E28009C88A01EC008A5AD330383`，
便携包 `7764149E84C76F3E218EE199B2665C0BE93C48E50B83B5D0ED0ECDD7E4F980E7`。

### 手机 APP 版本（Android）

另提供原生 Kotlin + Jetpack Compose（Material 3）编写的安卓手机客户端，源码位于 [android/](android/)（支持 Android 8.0+），内置 **22 个搜索源**（与插件、桌面端相同的 22 源，全部默认开启）：支持**连接池复用**、**多选搜索源**、**文件类型筛选**（视频 / 图片 / 音频 / 压缩包 / 文档 / 软件游戏）、**结果页下拉刷新**、**详情页划选 / 一键复制标题与系统分享**、**收藏夹排序与历史标签收藏**、**导出当前筛选排序结果为 UTF-8 `.txt`**（系统文件选择器）、参考 Gemini App 打造的悬浮胶囊高级感界面、参考 FlClash 的深度自定义（跟随系统 / 浅色 / 深色 + 独立纯黑 AMOLED 开关、Material You 动态取色 + 8 色强调色、卡片密度、字号缩放、圆角风格、HTTP/SOCKS5 代理、自定义磁力猫镜像、SAF 收藏夹 JSON 备份/导入），并内置**随手机暗黑模式自动切换的双模式自适应图标**：

- **安卓安装包（手机 APP 版本 v1.2.2）**：
  [BT-Search-Android-1.2.2.apk](https://github.com/QIU-KKKK/DeepSeek-Harness-BT/releases/download/v1.2.2/BT-Search-Android-1.2.2.apk)
  —— 3.84 MB，已签名 Release APK，下载到手机即可直接安装。
- SHA256：`546FDECD5B5BEBA61769AD5A9768FA69C63469CB681AEC0148B3AB5E2FE84A11`

### 数据怎么来的

浏览器无法直连磁力猫等站点（不返回 CORS 头），因此插件的 Host 半在 DSH 进程内抓取所有上游，再通过同源只读路由 `/plugins/dsh-plugin-bt-search/search` 与 `/plugins/dsh-plugin-bt-search/health` 交给页面；`bt_search` 工具复用同一个 `sources.js` 服务。接口细节见 [docs/SOURCES.md](docs/SOURCES.md)。

### 边界

- 磁力猫有「点击访问」人机验证，Host 半自动完成，按镜像 host 隔离 Cookie、Single-Flight 探测并把连续失败 2 次的镜像熔断 5 分钟（全熔断时半开探测）；失败时只有该来源报错，其它来源照常返回。
- 磁力猫每页 12 条，单次搜索最多可翻 80 页（约 960 条），且是中文索引，纯英文关键词常常没有结果；「全部」来源为速度并入前 120 条，单源磁力猫可翻满 960 条。
- 磁力猫服务端是 AND 语义，因此广泛模式只发最长的一个关键词；Nyaa 与海盗湾建议使用英文原名，EZTV 只拉最新 100 条本地过滤。海盗湾对纯中文（不含字母数字）查询直接短路返回空，避免 apibay.org 退化成全站英文热门。Knaben / TorrentsCSV / YTS / SolidTorrents / LimeTorrents / TorrentDownloads 偏英文索引，YTS 仅收录电影且按清晰度展开为多条种子；末日动漫 AcgnX、萌番组、蜜柑计划、TokyoTosho 以中文 / 日系动画资源为主；BT4G 为综合磁力库但不带做种数。BT4G、BTDig、蜜柑计划、TokyoTosho、动漫花园 / 末日动漫 / DMHY 直连与磁力猫不提供做种数（`null`）。BitSearch 偶发溢出计数会归一为未知；BTGoogle 做种数来自上游索引（常见 0）。
- 磁力链接交由系统默认 BT 客户端处理，插件不下载文件、不保存任何凭据。
- Host 半改动后重载插件并刷新页面一次即可生效。
