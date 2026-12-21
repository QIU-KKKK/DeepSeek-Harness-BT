# BT search

A BT / magnet resource search panel in the DeepSeek Harness sidebar, plus a read-only Agent Tool `bt_search`, aggregating 10 sources:

- **Anime Garden** — JSON API aggregating 动漫花园 (dmhy), 蜜柑计划 (Mikan), 萌番组 (Moe) and ANi, exposing the raw provider.
- **Nyaa** — RSS index for anime / raw / audio, with seeders, leechers and `.torrent` direct links.
- **The Pirate Bay (apibay.org)** — JSON API for movies, TV, games and software, with seeders and file counts.
- **磁力猫 / Cilimao** (`cilimao.app` v3.0) — Chinese BT index; mirrors `clm19.vip` / `clm17.vip` / `clm9.in` tried in order, with custom mirror support.
- **DMHY RSS direct** — official DMHY RSS fallback (off by default in `all`, selectable individually or in settings).
- **EZTV** — latest TV stream API (English TV episodes with seeders; off by default in `all`).
- **Knaben** — aggregate magnet index behind a POST JSON API, with seeders, size and magnet links (on by default in `all`).
- **AcgnX / 末日动漫 (share.acgnx.se)** — RSS feed with CDATA titles and magnet enclosures; size is parsed from the description (on by default in `all`).
- **TorrentsCSV (torrents-csv.com)** — open torrent index JSON with seeders, size and creation time (off by default in `all`).
- **YTS movies** — movie JSON API that expands each film into one item per quality (720p / 1080p / 2160p and more; off by default in `all`).

## Features

- **Multi-source search**: type a keyword and press Enter; switch between All / Anime Garden / Nyaa / Pirate Bay / 磁力猫 / Knaben / 末日动漫 / DMHY Direct / EZTV / TorrentsCSV / YTS电影.
- **Streaming results + per-source retry**: sources run in parallel and each renders as soon as it arrives; failed sources show a status chip with an individual Retry button.
- **Cross-source dedupe**: merges items sharing a 40-char lowercase `infoHash` (handles both 32-char Base32 and 40-char Hex), combining source tags, max seeders and the best magnet / `.torrent`.
- **Request lifecycle**: per-source AbortController + timeout, instant Cancel, instant source switch; the Host aborts upstream fetches when the response closes.
- **`all` defaults**: Anime Garden + Nyaa + The Pirate Bay + 磁力猫 + Knaben + 末日动漫 (6 sources in parallel; the other 4 can be enabled under Source Settings); under Source Settings you can configure enabled sources, test connectivity/latency of all 10 sources, toggle **Auto-append public trackers** (on by default) and clear the **Taken** history.
- **Broad / precise matching**, **type filter** (anime / manga / music / TV drama / RAW / batch / tokusatsu / game) and **sorting** (seeders, date, size, name) with a `↓` / `↑` descending/ascending toggle (missing values always sink to the bottom).
- **Local-first view**: switching sort / type / page size / secondary filter recomputes from the result pool without network calls (single-source 磁力猫 paging/sort still uses server windows).
- **Collapsible filter drawer**: a single compact toolbar keeps source chips, sort, filter drawer and card/compact view toggle; type, match mode, page size, size range (`<1GB` / `1–5GB` / `5–20GB` / `>20GB`) and published-within presets (`24h` / `7 days` / `30 days` / `1 year`) live inside the drawer with remembered preference.
- **In-result secondary filter**: live local filter supporting space-separated AND and `-exclude` terms (e.g. `1080p -720p`), plus quick chips `1080p` / `4K` / `HEVC` / `合集` / `有种` and a **Not taken** quick filter that hides resources you have already taken; a one-click **Clear Filters** button clears the secondary filter query, all active quick chips and the size/time presets, resetting to page 1, with one-click recovery when filtered results are empty.
- **Card and compact views**: card view shows source stripe, type pill, multi-source sub-provider badges, 3-color seeder badge (≥20 green / 1–19 amber / 0 red), size, date, file count and publisher, and extracts up to 4 common spec micro-tags (`4K` / `1080p` / `HEVC` / `10bit` / `BDRip` / `WEB-DL` / `HDR` / `简繁`); clicking a micro-tag or the publisher name filters directly (`Shift` / `Alt` + click excludes); compact view shows two dense lines.
- **Action feedback**: Copy magnet flips to `✓ 已复制` for 1.6s; `.torrent` download and detail-page buttons; select all on page, batch-copy all magnets (newline-separated) and batch favorite; copying, opening a magnet, downloading a `.torrent` or batch-copying persistently marks the item as `✓ 已取` (last 1000 records). Copied / opened / batch-exported magnets have curated public trackers deduplicated and appended automatically to speed up metadata retrieval (on by default; can be disabled in Source Settings).
- **Click-to-copy short Hash**: at the end of each card's action row the first 8 characters of the 40-char `infoHash` are shown as `#xxxxxxxx` in monospace; clicking copies the full 40-char InfoHash, briefly flips the button to `✓ Hash` and shows an `已复制 InfoHash: xxxxxxxx…` toast.
- **Back to top**: once the panel is scrolled more than 360px, a floating `↑ 顶部` button appears at the bottom-right (shared by search results, history and favorites) and smoothly scrolls back to the top.
- **Copy for AI**: one click copies a compact prompt of the top 20 filtered items to paste into a DSH conversation for AI comparison of editions/fansubs.
- **History and favorites**: up to 500 favorites with local search, batch magnet copy, `.txt` export, JSON backup export and validated incremental de-duplicating import, confirmed clear and count badges; last 30 searches with per-item delete.
- **Shortcuts**: `/` focuses the search box, `←` / `→` page through results when no input is focused, `Esc` closes settings / cancels loading / clears filters (secondary filter, quick chips, size and time presets) and the search box without hijacking DSH chat inputs.
- **Read-only Agent Tool `bt_search`**: accepts `query`, `source`, `type`, `sort` (default `seeders`), `order` (`desc` / `asc`), `mode`, `minSeeders`, `minSizeMB`, `maxSizeMB`, `recentDays`, `exclude` (exclusion terms), `limit` (1–20, default 10), `includeMagnet` (default `false` to save tokens), and returns bounded summaries with 40-char `infoHash`; lets the AI filter by size, publication time and exclusion terms in a single call.

## How the data is fetched

The browser cannot call 磁力猫 directly (no CORS headers), so the plugin's Host half fetches every upstream inside the DSH process and answers same-origin routes `/plugins/dsh-plugin-bt-search/search` and `/plugins/dsh-plugin-bt-search/health`. The `bt_search` tool shares the exact same `sources.js` service. Endpoint details are in [SOURCES.md](SOURCES.md).

## Desktop client

The same search capability is also available as a standalone Windows desktop app (no DSH needed; 11 sources: 磁力猫, Anime Garden, Nyaa, The Pirate Bay, DMHY direct, EZTV, BTDig, Knaben, 末日动漫 AcgnX, TorrentsCSV, YTS movies — the 10 plugin sources plus BTDig).

- Installer `BT-Search-Setup-1.2.2-win64.exe`: per-user install without admin rights, with desktop/Start-menu shortcuts and uninstall entry.
- Portable `BT-Search-Portable-1.2.2-win64.zip`: unzip and run.

Download from [GitHub Releases](https://github.com/QIU-KKKK/DeepSeek-Harness-BT-/releases/tag/v1.2.2); sources and installer build scripts live in `desktop/`.

## Limitations

- **磁力猫**: click gate handled automatically via `POST act=challenge`; per-host cookie isolation, single-flight probe and a 5-minute mirror circuit breaker with half-open probing. 12 items/page, max 80 pages (~960 items); the API maps `offset/limit` windows to site pages (120 items max per request); `all` merges the top 120 for speed while single-source 磁力猫 can page all 960. Chinese index; broad mode sends only the longest effective keyword (AND semantics).
- **English titles**: Nyaa and The Pirate Bay work best with original English titles; EZTV only filters the latest 100 items locally (off by default in `all`).
- **New sources**: Knaben / TorrentsCSV / YTS lean towards English indexes; YTS only lists movies and expands each film into one entry per quality/resolution (TorrentsCSV and YTS are off by default in `all`); 末日动漫 AcgnX is mostly Chinese-language anime.
- **Magnet links** are handed to the system BitTorrent client; the plugin never downloads files and stores no credentials.
- After updating the Host half, reload the plugin and refresh the browser page once to pick up the new panel.
