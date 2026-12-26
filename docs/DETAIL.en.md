# BT search

A BT / magnet resource search panel in the DeepSeek Harness sidebar, plus a read-only Agent Tool `bt_search`, aggregating the following **22 sources** (all enabled by default, with a 10-way concurrency limit and single-flight dedupe for in-flight requests):

- **Anime Garden** — JSON API aggregating 动漫花园 (dmhy), 蜜柑计划 (Mikan), 萌番组 (Moe) and ANi, exposing the raw provider.
- **Nyaa** — RSS index for anime / raw / audio, with seeders, leechers and `.torrent` direct links.
- **The Pirate Bay (apibay.org)** — JSON API for movies, TV, games and software, with seeders and file counts; pure non-ASCII queries (e.g. pure Chinese) short-circuit to an empty result so the upstream does not degrade into site-wide popular English noise.
- **磁力猫 / Cilimao** (`cilimao.app` v3.0) — Chinese BT index; mirrors `clm19.vip` / `clm17.vip` / `clm9.in` tried in order, with custom mirror support.
- **Knaben** — aggregate magnet index behind a POST JSON API, with seeders, size and magnet links.
- **AcgnX / 末日动漫 (share.acgnx.se)** — RSS feed with CDATA titles and magnet enclosures; size is parsed from the description.
- **DMHY RSS direct** — official DMHY RSS direct fallback with CDATA titles and magnet or `.torrent` enclosures.
- **EZTV** — latest TV stream API (English TV episodes with seeders).
- **TorrentsCSV (torrents-csv.com)** — open torrent index JSON with seeders, size and creation time.
- **YTS movies** — movie JSON API that expands each film into one item per quality (720p / 1080p / 2160p and more).
- **BT4G** — RSS magnet index whose item descriptions carry size, file format and InfoHash (no seeders).
- **SolidTorrents** — JSON API (`solidtorrents.eu`, falling back to `solidtorrents.to`), a general magnet library with seeders and numeric categories.
- **萌番组 / Bangumi.moe** — POST JSON API, a direct index of Chinese anime fansub groups with seeders, team name and `.torrent` download.
- **蜜柑计划 / Mikan** — RSS (`mikanani.me`, falling back to `mikanime.tv`), Chinese seasonal anime fansubs with `.torrent` download.
- **TokyoTosho** — RSS index for Japanese anime / raw / music / light novels; size, magnet and submitter are extracted from the description.
- **LimeTorrents** — RSS index for international movies, TV, games and software, with seeders and `.torrent` direct links.
- **TorrentDownloads** — RSS index for international general magnets, with `info_hash`, category, seeders and leechers.
- **BTDig** — DHT general magnet search; each hit carries a magnet link, size and file count (no seeders).
- **BitSearch** — JSON API (`bitsearch.eu`) general magnet library returning infoHash, size, seeders / leechers and update time; works with Chinese and English keywords.
- **BTGoogle** — meta-search partial HTML (`btgoogle.com`) aggregating indexes such as TorrentKitty; every row embeds a `data-magnet` magnet link, seeders, size and date.
- **AnimeTosho** — anime torrent index HTML (`animetosho.org`); each hit directly provides a magnet link (Base32 / Hex hash), `.torrent` link, exact bytes, seeders / leechers, file count and submit time.
- **Rutor** — Russian general magnet site HTML (`rutor.info`); each row directly provides a magnet link, size, seeders / leechers, Russian-formatted date and a `.torrent` download URL.

## Features

- **Multi-source search**: type a keyword and press Enter; switch between All / Anime Garden / Nyaa / Pirate Bay / 磁力猫 / Knaben / 末日动漫 / DMHY Direct / EZTV / TorrentsCSV / YTS电影 / BT4G / SolidTorrents / 萌番组 / 蜜柑计划 / TokyoTosho / LimeTorrents / TorrentDownloads / BTDig / BitSearch / BTGoogle / AnimeTosho / Rutor.
- **10-way concurrency limit + single-flight dedupe**: all 22 sources enter one concurrency scheduler with at most 10 requests in flight, so slow sources cannot occupy every connection; concurrent in-flight requests for the same source and keyword share a single Promise (single-flight) and never hit the upstream twice. First arrival renders first: each source renders as soon as it arrives; failed sources show a status chip with an individual Retry button, plus **one-click retry of all failed sources**, without blocking the others.
- **File-type filter**: in addition to content type (anime / manga / music / TV drama / RAW / batch / tokusatsu / game), results can be filtered locally by file type — **Video / Image / Audio / Archive / Document / Software / Games**; the source-provided format / category field is preferred, otherwise title keywords and extensions are used heuristically, and selecting a type filters immediately with zero network requests.
- **Cross-source dedupe**: merges items sharing a 40-char lowercase `infoHash` (handles both 32-char Base32 and 40-char Hex), combining source tags, max seeders and the best magnet / `.torrent`.
- **Request lifecycle**: per-source AbortController + timeout, instant Cancel, instant source switch; the Host aborts upstream fetches when the response closes.
- **`all` defaults to every source**: Anime Garden + Nyaa + The Pirate Bay + 磁力猫 + Knaben + 末日动漫 + DMHY direct + EZTV + TorrentsCSV + YTS movies + BT4G + SolidTorrents + 萌番组 + 蜜柑计划 + TokyoTosho + LimeTorrents + TorrentDownloads + BTDig + BitSearch + BTGoogle + AnimeTosho + Rutor — **all 22 sources participate by default**; under Source Settings you can freely pick which sources join `all` (with **batch select-all / clear-all toggles**), run a **one-click speed test / connectivity and latency check of all sources**, toggle **Auto-append public trackers** (on by default) and clear the **Taken** history.
- **Broad / precise matching**: broad matches any keyword; precise requires the title to contain all keywords.
- **Type filter & sorting**: anime / manga / music / TV drama / RAW / batch / tokusatsu / game; sorting by seeders (default selectable), date, size or name, with a `↓` / `↑` descending/ascending toggle (missing values always sink to the bottom).
- **Local-first view**: switching sort / type / file type / page size / secondary filter recomputes from the result pool without network calls (single-source 磁力猫 paging/sort still uses server windows).
- **Collapsible filter drawer**: a single compact toolbar keeps a single-line horizontally scrollable source-chip row, sort, filter drawer and card/compact view toggle; type, file type, match mode, page size, size range (`<1GB` / `1–5GB` / `5–20GB` / `>20GB`) and published-within presets (`24h` / `7 days` / `30 days` / `1 year`) live inside the drawer with remembered preference.
- **In-result secondary filter**: live local filter supporting space-separated AND and `-exclude` terms (e.g. `1080p -720p`), plus quick chips `1080p` / `4K` / `HEVC` / `合集` / `有种` / `≥5种` / `≥20种` / `隐藏死种` and a **Not taken** quick filter that hides resources you have already taken; **`≥5种` / `≥20种`** filter strictly by known seeder count threshold so items with unknown seeders (`null`) do not match — distinct from **隐藏死种**, which only removes confirmed 0-seeder torrents and keeps unknown-seeder sources. A one-click **Clear Filters** button clears the secondary filter query, all active quick chips, the file type and the size/time presets, resetting to page 1, with one-click recovery when filtered results are empty.
- **Card and compact views**: card view shows a 2px source stripe, type pill, multi-source sub-provider badges, 3-color seeder badge (≥20 green / 1–19 amber / 0 red), size, date, file count and publisher, and extracts up to 4 common spec micro-tags (`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`); clicking a micro-tag or the publisher name filters directly (`Shift` / `Alt` + click excludes); titles clamp to two lines with the full text kept in the `title` attribute; compact view shows dense rows for quick scanning.
- **One-click title copy**: every result has a Copy Title button that writes the full title to the clipboard and shows `✓ 已复制` feedback, handy for pasting into a search box, downloader or chat.
- **Action feedback**: Copy magnet flips to `✓ 已复制` for 1.6s; `.torrent` download and detail-page buttons; select all on page, batch-copy all magnets (newline-separated) and batch favorite; copying, opening a magnet, downloading a `.torrent` or batch-copying persistently marks the item as `✓ 已取` (last 1000 records). Copied / opened / batch-exported magnets have curated public trackers deduplicated and appended automatically to speed up metadata retrieval (on by default; can be disabled in Source Settings).
- **Click-to-copy short Hash**: at the end of each card's action row the first 8 characters of the 40-char `infoHash` are shown as `#xxxxxxxx` in monospace; clicking copies the full 40-char InfoHash, briefly flips the button to `✓ Hash` and shows an `已复制 InfoHash: xxxxxxxx…` toast.
- **Back to top**: once the panel is scrolled more than 360px, a floating `↑ 顶部` button appears at the bottom-right (shared by search results, history and favorites) and smoothly scrolls back to the top.
- **Streaming reading protection**: while sources are still arriving, once the user scrolls down more than 80px the current page is frozen — visible cards, page number and the "X items · a–b of p/q" stats stay exactly as being read — while the latest result pool keeps accumulating in the background behind a floating zero-height sticky capsule "↑ N new results · Update" (no layout shift). Clicking the capsule applies the latest pool, keeps the current page number (clamped to the last page if the page count shrank) and jumps back to the top; scrolling back to the top (≤80px) also auto-applies once; new searches, cancel, source switches, clearing or changing filters, sorting and paging all drop the freeze immediately and apply the latest pool at once. Staying at the top keeps the original live first-arrival-first-render behavior.
- **UI & accessibility**: toasts render as a zero-height, viewport-sticky floating pill at the top (no layout shift, visible at any scroll position); source chips and quick-filter chips each stay on one horizontally scrollable line; per-source status collapses into an "N/M sources done" summary plus a 2px progress bar, keeping only failed/cancelled badges visible by default (individual Retry and retry-all-failed stay visible) while "来源状态 ▾" expands every source badge; active states use a soft brand tint with brand text/underline (solid brand fill is reserved for primary CTAs); first load shows three static skeleton cards; small semantic text (copy-success, seeder badges, toast/status messages) uses high-contrast text tokens mixed with the theme `label-primary` (≥ 4.5:1 on both light and dark backgrounds) and copy-success feedback uses the brand color; clear ×, stars, history delete and other small icon buttons share a touch hit area (28px minimum, 32px on coarse pointers) plus the keyboard focus ring; a shared `:focus-visible` ring and `prefers-reduced-motion` handling disable transitions, animations and smooth scrolling when requested.
- **Copy for AI**: one click copies a compact prompt of the top 20 filtered items to paste into a DSH conversation for AI comparison of editions/fansubs.
- **History and favorites**: adding new favorites is capped at 500 — once full, additions are refused without evicting older entries, while existing over-limit records remain intact and deletable; batch favorite and JSON import report exact added/skipped counts (duplicates, over-limit, invalid), corrupted or unsupported JSON never overwrites existing favorites, and failed local storage writes report an error instead of claiming success; supports local search, batch magnet copy, `.txt` export, JSON backup export, confirmed clear and count badges; last 30 searches with per-item delete.
- **Bookmark search history as tags**: every search term on the home "Recent searches" list and the History tab can be starred (`☆` / `★`) to bookmark it as a tag — up to 30 tags, trimmed, case-insensitively de-duplicated, newest first and persisted locally. The favorite-tags strip stays on both the home view and the History tab: click a tag to search it instantly, or `×` to remove it. Clearing history removes only the search records and keeps bookmarked tags.
- **Shortcuts**: `/` focuses the search box, `←` / `→` page through results when no input is focused, `Esc` closes settings / cancels loading / clears filters (secondary filter, quick chips, file type, size and time presets) and the search box without hijacking DSH chat inputs.
- **Read-only Agent Tool `bt_search`**: accepts `query`, `source`, `type`, `sort` (default `seeders`), `order` (`desc` / `asc`), `mode`, `minSeeders`, `minSizeMB`, `maxSizeMB`, `recentDays`, `exclude` (exclusion terms), `fileType` (`video` / `image` / `audio` / `archive` / `doc` / `app`), `limit` (1–20, default 10), `includeMagnet` (default `false` to save tokens), and returns bounded summaries with 40-char `infoHash`; lets the AI filter by size, publication time, file type and exclusion terms in a single call.

## How the data is fetched

The browser cannot call 磁力猫 and similar sites directly (no CORS headers), so the plugin's Host half fetches every upstream inside the DSH process and answers same-origin routes `/plugins/dsh-plugin-bt-search/search` and `/plugins/dsh-plugin-bt-search/health`. The `bt_search` tool shares the exact same `sources.js` service. Endpoint details are in [SOURCES.md](SOURCES.md).

## Desktop client

The same search capability is also available as a standalone Windows desktop app (no DSH needed; **22 sources**: the same 22 sources as the plugin, all enabled by default).

- **Streaming incremental rendering**: all 22 sources are fetched concurrently; whichever returns first is appended and rendered immediately while the rest keep filling in, without waiting for the slowest source.
- **Manual light / dark theme switching**: the UI provides a Light / Dark theme toggle and remembers the choice instead of only following the system.
- **Source settings and one-click speed test**: batch-toggle search sources in Source Settings and probe connectivity and latency of every source in one click through `/api/probe`.
- **Bookmark search history as tags**: aligned with the plugin and Android apps — star (`☆` / `★`) any recent search on the home view or any History row to save it as a favorite tag (max 30, trimmed, case-insensitively de-duplicated, newest first, stored locally at `bt-favorite-tags-v1`). The favorite-tag strip stays on both the home view and the History tab: click a tag to search it instantly, click `×` to remove it; clearing history keeps favorite tags.
- Installer `BT-Search-Setup-1.2.2-win64.exe`: per-user install without admin rights, with desktop/Start-menu shortcuts and uninstall entry.
- Portable `BT-Search-Portable-1.2.2-win64.zip`: unzip and run.

Download from [GitHub Releases](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/tag/v1.2.2); sources and installer build scripts live in `desktop/`.

## Android app

The same search capability is also available as a native Kotlin + Jetpack Compose Android app (no DSH needed; **22 sources**: the same 22 sources as the plugin and desktop app, all enabled by default).

- **Connection-pool reuse**: the HTTP client reuses its connection pool, reducing handshake overhead during multi-source concurrent searches.
- **Multi-select sources**: freely pick one or more sources, or return to All in one tap.
- **File-type filter**: local filtering by **Video / Image / Audio / Archive / Document / Software / Games**.
- **Pull-to-refresh**: pull down on the results page to re-run the current keyword and sources.
- **Details page**: long-press text selection, one-click title copy and the system share sheet.
- **Favorites and history**: multiple sort orders for favorites; history searches can be bookmarked as tags and pinned.
- **Appearance**: an **independent pure-black AMOLED toggle** (decoupled from light/dark mode) and a **dual-mode adaptive icon** that switches automatically with the system dark mode.

The Android APK `BT-Search-Android-1.2.2.apk` is available on [GitHub Releases](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/tag/v1.2.2).

## Limitations

- **磁力猫**: click gate handled automatically via `POST act=challenge`; per-host cookie isolation, single-flight probe and a 5-minute mirror circuit breaker with half-open probing. 12 items/page, max 80 pages (~960 items); the API maps `offset/limit` windows to site pages (120 items max per request); `all` merges the top 120 for speed while single-source 磁力猫 can page all 960. Chinese index; broad mode sends only the longest effective keyword (AND semantics).
- **The Pirate Bay and pure Chinese keywords**: apibay.org strips pure non-ASCII queries and degrades to returning the site-wide Top 100 popular English items, so a pure Chinese keyword (no letters or digits) short-circuits to an empty result instead of issuing a meaningless request; other queries that may contain Chinese are also filtered locally by token relevance to drop upstream noise.
- **Sources without seeders**: BT4G, 蜜柑计划, TokyoTosho, Anime Garden / AcgnX / DMHY direct and 磁力猫 return `null` (unknown); they sort after "confirmed seeded" and before "confirmed 0 seeders", never mistaking unknown for dead.
- **TV / movie keywords**: Nyaa and The Pirate Bay work best with original English titles; EZTV only filters the latest 100 items locally, so niche older shows have low hit rates. Knaben / TorrentsCSV / YTS / SolidTorrents / LimeTorrents / TorrentDownloads lean towards English indexes; YTS only lists movies and expands each film into one entry per quality; 末日动漫 AcgnX, 萌番组, 蜜柑计划 and TokyoTosho focus on Chinese / Japanese anime resources; BT4G is a general magnet library without seeders.
- **Magnet links** are handed to the system BitTorrent client; the plugin never downloads files and stores no credentials.
- After updating the Host half, reload the plugin and refresh the browser page once to pick up the new panel.
