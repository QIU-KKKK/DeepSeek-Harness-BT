// Data layer for the BT search plugin (Host half).
//
// Zero-build plain ESM. Runs inside the DSH Host process so the Web panel
// and the `bt_search` Agent Tool share one single source of truth:
//   * animes       — Anime Garden JSON API (aggregates dmhy / mikan / moe / ani, exposes provider)
//   * nyaa         — Nyaa RSS (anime / raw / audio / drama, with seeders / leechers / .torrent)
//   * tpb          — The Pirate Bay via apibay.org JSON API (movies / TV / games / apps, with seeders)
//   * clm          — 磁力猫 (cilimao.app v3.0), per-host session, single-flight probe + circuit breaker
//   * knaben       — Knaben JSON API (aggregates TPB / 1337x / Nyaa, with seeders)
//   * acgnx        — 末日动漫资源库 RSS (Chinese anime / manga / music / raw)
//   * dmhy         — DMHY official RSS (direct fallback when Anime Garden is unavailable)
//   * eztv         — EZTV latest TV stream API (English TV episodes, with seeders)
//   * torrents_csv — TorrentsCSV open DHT JSON API (general torrents, with seeders)
//   * yts          — YTS Movies JSON API (HD movies, with seeders & fallback mirror)

import { spawn } from 'node:child_process';
import { connect as netConnect } from 'node:net';

const ANIMES_API = 'https://api.animes.garden/resources';
const NYAA_RSS = 'https://nyaa.si/?page=rss&c=0_0&f=0&q=';
const TPB_API = 'https://apibay.org/q.php?cat=0&q=';
const DMHY_RSS = 'https://www.dmhy.org/topics/rss/rss.xml?keyword=';
const EZTV_API = 'https://eztvx.to/api/get-torrents?limit=100&page=1';
const KNABEN_API = 'https://api.knaben.org/v1';
const ACGNX_RSS = 'https://share.acgnx.se/rss.xml?keyword=';
const TORRENTS_CSV_API = 'https://torrents-csv.com/service/search?size=50&q=';
const YTS_APIS = [
  'https://movies-api.accel.li/api/v2/list_movies.json',
  'https://yts.lt/api/v2/list_movies.json',
];
const BT4G_RSS = 'https://bt4gprx.com/search?page=rss&q=';
const SOLIDTORRENTS_APIS = [
  'https://solidtorrents.eu/api/v1/search',
  'https://solidtorrents.to/api/v1/search',
];
// 阶段37：SolidTorrents / BitSearch 的 JSON API 共用免费额度；额度耗尽时回退同站 HTML 搜索页。
const SOLIDTORRENTS_HTML = [
  'https://solidtorrents.eu/search',
  'https://solidtorrents.to/search',
];
const BANGUMI_MOE_API = 'https://bangumi.moe/api/v2/torrent/search';
const MIKAN_RSS_URLS = [
  'https://mikanani.me/RSS/Search?searchstr=',
  'https://mikanime.tv/RSS/Search?searchstr=',
];
// .se 走 Cloudflare；旧 .info 域名长期超时（2026-12 实测 Node fetch 12s+ 无响应）已弃用，
// 备用镜像改为实测可返回完整 RSS 的 tokyo-tosho.net。两个地址同时竞速。
const TOKYOTOSHO_RSS_URLS = [
  'https://www.tokyotosho.se/rss.php?terms=',
  'https://tokyo-tosho.net/rss.php?terms=',
];
const LIMETORRENTS_RSS = 'https://www.limetorrents.lol/searchrss/';
const TORRENTDOWNLOADS_RSS = 'https://www.torrentdownloads.pro/rss.xml?type=search&search=';
const BITSEARCH_API = 'https://bitsearch.eu/api/v1/search';
const BITSEARCH_HTML = 'https://bitsearch.eu/search';
const BTGOOGLE_API = 'https://btgoogle.com/partials/search/results';
const ANIMETOSHO_API = 'https://animetosho.org/search';
const RUTOR_API = 'https://rutor.info/search';
// 阶段37：BTDig 官方 onion（仅通过本机 Tor SOCKS 访问，HTTP 明文在 Tor 内传输）。
const BTDIG_CLEARNET_BASE = 'https://btdig.com';
const BTDIG_API = BTDIG_CLEARNET_BASE + '/search';
const BTDIG_ONION_HOST = 'btdigggink2pdqzqrik3blmqemsbntpzwxottujilcdjfz56jumzfsyd.onion';
const BTDIG_ONION_BASE = 'http://' + BTDIG_ONION_HOST;
// Tor SOCKS 探测：优先环境变量指定（如 127.0.0.1:9050），否则只探测本机 9050 / 9150。
// 探测只做 SOCKS5 无认证握手，单候选 350ms 超时，失败后短缓存，绝不长时间阻塞搜索。
const BTDIG_TOR_SOCKS_ENV = 'BT_SEARCH_TOR_SOCKS';
const BTDIG_TOR_DEFAULT_CANDIDATES = ['127.0.0.1:9050', '127.0.0.1:9150'];
const BTDIG_TOR_PROBE_TIMEOUT_MS = 350;
const BTDIG_TOR_CACHE_TTL_MS = 10000;
const BTDIG_TOR_FAILURE_TTL_MS = 3000;

export const DEFAULT_CLM_HOSTS = ['clm19.vip', 'clm17.vip', 'clm9.in'];

export const SOURCE_META = [
  { id: 'animes', label: '动漫花园', defaultInAll: true, paged: false, hasSeeders: false, desc: 'Anime Garden（聚合动漫花园/蜜柑/萌番组/ANi）' },
  { id: 'nyaa', label: 'Nyaa', defaultInAll: true, paged: false, hasSeeders: true, desc: 'Nyaa RSS（动画/生肉/音乐，带做种数与种子下载）' },
  { id: 'tpb', label: '海盗湾', defaultInAll: true, paged: false, hasSeeders: true, desc: 'The Pirate Bay JSON（欧美影视/游戏/软件，带做种数）' },
  { id: 'clm', label: '磁力猫', defaultInAll: true, paged: true, hasSeeders: false, desc: '磁力猫 v3.0 中文综合索引（支持自定义镜像）' },
  { id: 'knaben', label: 'Knaben', defaultInAll: true, paged: false, hasSeeders: true, desc: 'Knaben 聚合索引（覆盖 TPB/1337x/Nyaa 等，带做种数）' },
  { id: 'acgnx', label: '末日动漫', defaultInAll: true, paged: false, hasSeeders: false, desc: '末日动漫资源库 RSS（中文动漫/漫画/音乐/生肉）' },
  { id: 'dmhy', label: '动漫花园直连', defaultInAll: true, paged: false, hasSeeders: false, desc: 'DMHY 官方 RSS 直连备胎' },
  { id: 'eztv', label: 'EZTV', defaultInAll: true, paged: false, hasSeeders: true, desc: 'EZTV 最新美剧流（英文剧集，带做种数）' },
  { id: 'torrents_csv', label: 'TorrentsCSV', defaultInAll: true, paged: false, hasSeeders: true, desc: '开源 DHT 索引（综合磁力库，带做种数）' },
  { id: 'yts', label: 'YTS电影', defaultInAll: true, paged: false, hasSeeders: true, desc: 'YTS 高清电影库（1080p/2160p 电影，带做种数）' },
  { id: 'bt4g', label: 'BT4G', defaultInAll: true, paged: false, hasSeeders: false, desc: 'BT4G DHT 磁力索引 RSS（综合磁力库，带体积与文件类型）' },
  { id: 'solidtorrents', label: 'SolidTorrents', defaultInAll: true, paged: false, hasSeeders: true, desc: 'SolidTorrents JSON API（综合磁力库，带做种数与分类）' },
  { id: 'bangumi_moe', label: '萌番组', defaultInAll: true, paged: false, hasSeeders: true, desc: '萌番组 JSON API（中文动漫字幕组直连，带做种数）' },
  { id: 'mikan', label: '蜜柑计划', defaultInAll: true, paged: false, hasSeeders: false, desc: '蜜柑计划 RSS（中文新番字幕组，带种子下载）' },
  { id: 'tokyotosho', label: 'TokyoTosho', defaultInAll: true, paged: false, hasSeeders: false, desc: 'TokyoTosho RSS（日漫/生肉/音乐/轻小说综合站）' },
  { id: 'limetorrents', label: 'LimeTorrents', defaultInAll: true, paged: false, hasSeeders: true, desc: 'LimeTorrents RSS（国际综合影视/游戏/软件，带做种数）' },
  { id: 'torrentdownloads', label: 'TorrentDownloads', defaultInAll: true, paged: false, hasSeeders: true, desc: 'TorrentDownloads RSS（国际综合磁力库，带做种数）' },
  { id: 'bitsearch', label: 'BitSearch', defaultInAll: true, paged: false, hasSeeders: true, desc: 'BitSearch JSON API（国际综合磁力库，带做种数/下载数与精确体积）' },
  { id: 'btgoogle', label: 'BTGoogle', defaultInAll: true, paged: false, hasSeeders: true, desc: 'BTGoogle 元搜索（聚合 TorrentKitty/Tosho 等，带磁力链/做种数/体积/日期）' },
  { id: 'animetosho', label: 'AnimeTosho', defaultInAll: true, paged: false, hasSeeders: true, desc: 'AnimeTosho 动漫种子索引（磁力+精确体积+做种/下载+文件数+日期）' },
  { id: 'rutor', label: 'Rutor', defaultInAll: true, paged: false, hasSeeders: true, desc: 'Rutor 综合磁力站（磁力+做种/下载+体积+日期）' },
  { id: 'btdig', label: 'BTDig', defaultInAll: true, paged: false, hasSeeders: false, desc: 'BTDig DHT 磁力索引（国际综合磁力库，带体积与文件数）' },
];

export const SOURCE_IDS = SOURCE_META.map((s) => s.id);
export const DEFAULT_ALL_SOURCES = SOURCE_META.filter((s) => s.defaultInAll).map((s) => s.id);

const SOURCE_PRIORITY = {
  animes: 6, dmhy: 5, acgnx: 5, bangumi_moe: 5, mikan: 5,
  nyaa: 4, tokyotosho: 4,
  clm: 3, knaben: 3, bt4g: 3, solidtorrents: 3,
  tpb: 2, torrents_csv: 2, yts: 2, limetorrents: 2, torrentdownloads: 2,
  eztv: 1,
  animetosho: 4, bitsearch: 3, btgoogle: 2, rutor: 2, btdig: 2,
};

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
  '(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36';

const SOURCE_TIMEOUT_MS = 10000;
const SLOW_SOURCE_TIMEOUT_MS = 15000;
// BTDig：部分网络 Node fetch 连接 btdig.com 会 UND_ERR_CONNECT_TIMEOUT（实测 12s+ 失败），
// 而系统 curl 约 1.5s 返回。初次 fetch 6s + curl 最多 10s = 单次尝试 16s，为整体 20s deadline 留余量；
// deadline / 取消由 AbortSignal 传入 curl 并立即 kill 子进程。
const BTDIG_FETCH_TIMEOUT_MS = 6000;
const BTDIG_CURL_TIMEOUT_MS = 10000;
// 健康探测复用同一 fetch→curl 回退，但用更短预算（3.5s + 4.5s ≈ 8s）避免「一键测速」过慢；
// 真实网络下 Node fetch 连接超时后，curl 约 1.5s 取回 HTTP 200 CAPTCHA 页，人机验证错误可及时展现。
const BTDIG_HEALTH_FETCH_TIMEOUT_MS = 3500;
const BTDIG_HEALTH_CURL_TIMEOUT_MS = 4500;
const BTDIG_CURL_STATUS_MARK = '\n__DSH_BT_CURL_HTTP_STATUS__:';
const CLM_TIMEOUT_MS = 6000;
const HEALTH_TIMEOUT_MS = 5000;
// 健康检查总预算：一次「测试全部源连通性」最多等 25s（普通源 5s、TokyoTosho 15s、BTDig 约 8s、
// CLM 顺序多镜像都可能分多波叠加），到点后中止未完成探测并返回已完成结果 + 超时占位，绝不无限等待。
export const HEALTH_DEADLINE_MS = 25000;
// 调用方取消后等待在途探测响应 abort 的宽限期；即使个别探测不响应 signal 也能尽快按「已取消」收尾。
const HEALTH_CANCEL_GRACE_MS = 300;
const HEALTH_CACHE_TTL_MS = 20 * 1000;
const CACHE_TTL_MS = 60 * 1000;
const CACHE_SHORT_TTL_MS = 10 * 1000;
const CACHE_LIMIT = 80;
// 统一内容类型（顺序与 index.js / client.js 保持一致）。
export const TYPES = ['动画', '漫画', '音乐', '电影', '剧集', '日剧', 'RAW', '合集', '特摄', '游戏'];
// Anime Garden 上游接口自己的 types 枚举（不含新增的 电影 / 剧集）；不认识的类型不转发，
// 由 Host 在聚合后按本地内容类型过滤，避免上游因未知枚举报错。
const ANIMES_UPSTREAM_TYPES = new Set(['动画', '漫画', '音乐', '日剧', 'RAW', '合集', '特摄', '游戏', '其他']);

// 磁力猫常量：12 条/页、最多 80 页（约 960 条）；单次窗口上限 120 条（10 页）
const CLM_PAGE_SIZE = 12;
const CLM_DEFAULT_PAGES = 5;
const CLM_MAX_PAGES_PER_REQUEST = 10;
const CLM_MAX_PAGE = 80;
const CLM_PARALLEL = 4;
// 多源聚合（searchAll / checkSourcesHealth）的最大并发路数。
const AGGREGATE_CONCURRENCY = 10;
// 一次聚合搜索的整体截止时间：到点后中止未完成的上游，返回已到达的部分结果并标注超时来源。
// 默认 20s，略小于 bt_search 工具的 25s 执行超时，保证慢网络下工具仍能拿到 ok:true + 部分结果。
export const AGGREGATE_DEADLINE_MS = 20000;
// deadline 触发后等待已发起源响应 abort 的宽限期；超过即按「未完成」处理，保证按时返回。
export const AGGREGATE_DEADLINE_GRACE_MS = 300;
export const AGGREGATE_DEADLINE_MESSAGE = '整体搜索超时，已返回已到达的部分结果';
// 429 / 503 / 504 的调度层单次重试退避（遵守取消与 deadline，可被打断）。
export const AGGREGATE_RETRY_BACKOFF_MS = 400;
const CLM_DEFAULT_LIMIT = 20;
const CLM_MAX_LIMIT = CLM_MAX_PAGES_PER_REQUEST * CLM_PAGE_SIZE;
const CLM_SORT_MAP = { date: 'time', size: 'length', name: 'time', seeders: 'time' };

// 磁力猫熔断参数：连续 2 次真正失败后冷却 5 分钟；全熔断时允许半开探测冷却最早的一台。
const CLM_FAIL_THRESHOLD = 2;
const CLM_COOLDOWN_MS = 5 * 60 * 1000;
const CLM_COOKIE_TTL_MS = 20 * 60 * 1000;

const ITEM_RE =
  /href="\/information\/([a-z0-9]{32})"[^>]*class="SearchListTitle_result_title">([\s\S]*?)<\/a>[\s\S]*?<div class="Search_list_info">([\s\S]*?)<\/div>/g;
const SIZE_RE = /文件大小：\s*([\d.,]+\s*[KMGTP]i?B)/i;
const DATE_RE = /创建时间：\s*(\d{4}-\d{2}-\d{2})/;
const FORMAT_RE = /文件格式：\s*(\.\w+)/;
const FILES_RE = /Search_result_type[^>]*>\s*(?:<i[^>]*>\s*<\/i>)?\s*(\d+)/;
const CLM_TOTAL_RE = /相关结果\s*(\d+)\s*个/;

const cache = new Map();
const healthCache = new Map();
// 按 host 隔离磁力猫的会话与熔断状态，避免自定义镜像和并发请求互相踩踏。
const clmHostStates = new Map();
// 按规范化镜像列表键存储 Single-Flight 探测条目（{ promise, controller, consumers, settled }）。
const clmProbeFlights = new Map();
// searchAll 的 in-flight 单飞合并：相同 cacheKey 正在请求时共享同一个 flight 条目
// （{ promise, controller, consumers, settled, deadlineHit, cancelReason, … }）。
// 每个调用方是独立 consumer：单个调用方取消只让自己返回，最后一个活跃 consumer 取消才中止上游。
const searchFlights = new Map();
let clmLastGoodHost = null;
// 阶段37：SolidTorrents 与 BitSearch 共用同一个后端免费额度（同 IP 计数）。
// 任一源收到 429 + free-tier JSON 后记录 resetAt；重置前两个源的搜索与健康探测都直接走 HTML。
let solidBitsearchQuotaUntil = 0;
const QUOTA_NO_RESET_COOLDOWN_MS = 60 * 1000;

// ---------------------------------------------------------------------------
// Signal & error helpers
// ---------------------------------------------------------------------------

function makeAbortError(message = '请求已取消') {
  const err = new Error(message);
  err.name = 'AbortError';
  return err;
}

export function isAbortError(error) {
  if (!error) return false;
  if (error.name === 'AbortError' || error.code === 'ABORT_ERR') return true;
  return /aborted|abort/i.test(String(error.message || '')) && error.name !== 'TimeoutError';
}

export function isTimeoutError(error) {
  if (!error) return false;
  if (error.name === 'TimeoutError') return true;
  return /timed?\s*out|timeout/i.test(String(error.message || ''));
}

// 合并外部取消信号与单次请求超时；无论成功失败都彻底移除监听器与定时器，防止泄漏。
export function withTimeoutSignal(callerSignal, timeoutMs) {
  const ctrl = new AbortController();
  let timedOut = false;
  let timer = null;
  const onCallerAbort = () => {
    // 调用方取消后不再需要本次请求的超时定时器；即使 fetch 实现不响应 signal，也不留下悬挂 timer。
    if (timer) { clearTimeout(timer); timer = null; }
    try { ctrl.abort(callerSignal.reason || makeAbortError()); } catch { /* ignore */ }
  };
  if (callerSignal) {
    if (callerSignal.aborted) {
      onCallerAbort();
    } else {
      callerSignal.addEventListener('abort', onCallerAbort, { once: true });
    }
  }
  if (timeoutMs > 0 && !ctrl.signal.aborted) {
    timer = setTimeout(() => {
      timedOut = true;
      const err = new Error('请求超时 (' + Math.round(timeoutMs / 1000) + 's)');
      err.name = 'TimeoutError';
      try { ctrl.abort(err); } catch { /* ignore */ }
    }, timeoutMs);
  }
  return {
    signal: ctrl.signal,
    isTimedOut: () => timedOut,
    cleanup() {
      if (timer) { clearTimeout(timer); timer = null; }
      if (callerSignal) callerSignal.removeEventListener('abort', onCallerAbort);
    },
  };
}

// 让调用方各自响应自己的 AbortSignal，而不中断底层的共享 Single-Flight Promise。
function raceAbort(promise, callerSignal) {
  if (!callerSignal) return promise;
  if (callerSignal.aborted) return Promise.reject(makeAbortError());
  return new Promise((resolve, reject) => {
    const onAbort = () => reject(makeAbortError());
    callerSignal.addEventListener('abort', onAbort, { once: true });
    promise.then(
      (val) => { callerSignal.removeEventListener('abort', onAbort); resolve(val); },
      (err) => { callerSignal.removeEventListener('abort', onAbort); reject(err); },
    );
  });
}

function abortErrorOf(signal) {
  if (signal && signal.aborted && signal.reason && typeof signal.reason === 'object') {
    return signal.reason;
  }
  return makeAbortError();
}

// 可被 AbortSignal 打断的等待：用于 429/503/504 重试退避，避免取消 / deadline 后继续发起请求。
function abortableDelay(ms, signal) {
  return new Promise((resolve, reject) => {
    if (signal && signal.aborted) { reject(abortErrorOf(signal)); return; }
    if (!(ms > 0)) { resolve(); return; }
    let timer = null;
    const cleanup = () => { if (signal) signal.removeEventListener('abort', onAbort); };
    const onAbort = () => {
      if (timer) { clearTimeout(timer); timer = null; }
      cleanup();
      reject(abortErrorOf(signal));
    };
    timer = setTimeout(() => {
      timer = null;
      cleanup();
      resolve();
    }, ms);
    if (signal) signal.addEventListener('abort', onAbort, { once: true });
  });
}

// 等待 promise 至多 ms 毫秒；无论谁先结束都会清理定时器。
function waitAtMost(promise, ms) {
  return new Promise((resolve) => {
    let done = false;
    const timer = setTimeout(() => {
      if (done) return;
      done = true;
      resolve(false);
    }, ms);
    const finish = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      resolve(true);
    };
    promise.then(finish, finish);
  });
}

// 识别可自动重试一次的限流 / 暂不可用错误；timeout / abort / parse / 普通 4xx 不在此列。
function retryableStatusOf(error) {
  if (!error) return 0;
  const msg = error && error.message ? String(error.message) : String(error);
  if (/HTTP\s*429\b|（429）|\(429\)|触发限流|rate[\s_-]*limit|too\s+many\s+requests|请求过于频繁/i.test(msg)) return 429;
  const m = /HTTP\s*(503|504)\b/i.exec(msg);
  if (m) return Number(m[1]);
  if (/service[\s_-]*unavailable|服务暂不可用/i.test(msg)) return 503;
  return 0;
}

function isRetryableError(error) {
  if (!error) return false;
  if (isAbortError(error)) return false;
  if (!(retryableStatusOf(error) > 0)) return false;
  const msg = error && error.message ? String(error.message) : String(error);
  // 明确的 HTTP 429/503/504（即使文案里带 Gateway Timeout）仍属于「暂不可用」应重试；
  // 只有纯超时（无 HTTP 状态 / 限流信号）才按 timeout 处理、不重试。
  const explicitSignal = /HTTP\s*(?:429|503|504)\b|触发限流|（429）|\(429\)|rate[\s_-]*limit|too\s+many\s+requests|请求过于频繁|service[\s_-]*unavailable|服务暂不可用/i.test(msg);
  if (!explicitSignal && isTimeoutError(error)) return false;
  return true;
}

// 单飞 flight 条目管理：摘除条目、取消、以及按调用方计数的 attach/wait。
function detachFlightEntry(flight) {
  if (flight && flight.cacheKey && searchFlights.get(flight.cacheKey) === flight) {
    searchFlights.delete(flight.cacheKey);
  }
}

function cancelFlight(flight, reason) {
  if (!flight || flight.settled || flight.cancelled || flight.deadlineHit) return;
  flight.cancelled = true;
  flight.cancelReason = reason || makeAbortError();
  try { flight.controller.abort(flight.cancelReason); } catch { /* ignore */ }
  // 立刻摘掉单飞条目：取消后的新搜索必须重新请求上游，而不是加入这个正在中止的 flight。
  detachFlightEntry(flight);
  if (typeof flight.onCancel === 'function') {
    try { flight.onCancel(); } catch { /* ignore */ }
  }
}

function attachFlightConsumer(flight, callerSignal) {
  if (callerSignal && callerSignal.aborted) return Promise.reject(makeAbortError());
  flight.consumers += 1;
  let released = false;
  const release = () => {
    if (released) return false;
    released = true;
    flight.consumers -= 1;
    return true;
  };
  return new Promise((resolve, reject) => {
    let finished = false;
    const cleanup = () => {
      if (callerSignal) callerSignal.removeEventListener('abort', onAbort);
    };
    const onAbort = () => {
      if (finished) return;
      finished = true;
      cleanup();
      const wasActive = release();
      reject(makeAbortError());
      if (wasActive && flight.consumers <= 0 && !flight.settled) cancelFlight(flight);
    };
    if (callerSignal) callerSignal.addEventListener('abort', onAbort, { once: true });
    flight.promise.then(
      (value) => {
        if (finished) return;
        finished = true;
        cleanup();
        release();
        resolve(value);
      },
      (error) => {
        if (finished) return;
        finished = true;
        cleanup();
        release();
        reject(error);
      },
    );
  });
}

// 共享单飞条目（磁力猫镜像探测 / 人机验证）的等待者：同样按引用计数，
// 只有最后一个等待者取消时才通过 onLastAbort 中止底层请求；共享期间单个调用方取消不影响其他等待者。
function attachSharedWaiter(entry, callerSignal, onLastAbort) {
  if (callerSignal && callerSignal.aborted) return Promise.reject(abortErrorOf(callerSignal));
  entry.consumers += 1;
  let released = false;
  const release = () => {
    if (released) return false;
    released = true;
    entry.consumers -= 1;
    return true;
  };
  return new Promise((resolve, reject) => {
    let finished = false;
    const cleanup = () => {
      if (callerSignal) callerSignal.removeEventListener('abort', onAbort);
    };
    const onAbort = () => {
      if (finished) return;
      finished = true;
      cleanup();
      const wasActive = release();
      reject(abortErrorOf(callerSignal));
      if (wasActive && entry.consumers <= 0 && !entry.settled && typeof onLastAbort === 'function') {
        try { onLastAbort(abortErrorOf(callerSignal)); } catch { /* ignore */ }
      }
    };
    if (callerSignal) callerSignal.addEventListener('abort', onAbort, { once: true });
    entry.promise.then(
      (value) => {
        if (finished) return;
        finished = true;
        cleanup();
        release();
        resolve(value);
      },
      (error) => {
        if (finished) return;
        finished = true;
        cleanup();
        release();
        reject(error);
      },
    );
  });
}

// 多镜像并行竞速：同时发起所有镜像请求，第一个成功立即返回并 abort 其余请求。
// 全部失败时抛出聚合错误；若 callerSignal 已中止或过程中中止，立即抛 AbortError。
export async function raceMirrors(urls, worker, callerSignal, fallbackMessage = '所有镜像均不可用') {
  if (callerSignal && callerSignal.aborted) {
    throw callerSignal.reason || makeAbortError();
  }
  const list = Array.isArray(urls) ? urls.filter(Boolean) : [];
  if (!list.length) throw new Error(fallbackMessage);

  const ctrls = list.map(() => new AbortController());
  let settled = false;
  let rejectOuter = null;

  const abortAll = (reason) => {
    for (const c of ctrls) {
      try { c.abort(reason); } catch { /* ignore */ }
    }
  };
  const abortOthers = (winnerIndex) => {
    const reason = makeAbortError('其他镜像已率先返回');
    for (let i = 0; i < ctrls.length; i += 1) {
      if (i === winnerIndex) continue;
      try { ctrls[i].abort(reason); } catch { /* ignore */ }
    }
  };
  const onCallerAbort = () => {
    if (settled) return;
    settled = true;
    const reason = callerSignal.reason || makeAbortError();
    abortAll(reason);
    if (rejectOuter) rejectOuter(reason);
  };
  if (callerSignal) {
    callerSignal.addEventListener('abort', onCallerAbort, { once: true });
  }

  try {
    return await new Promise((resolve, reject) => {
      rejectOuter = reject;
      let remaining = list.length;
      const errors = new Array(list.length);
      let firstError = null;
      let lastError = null;

      const onReject = (idx, err) => {
        errors[idx] = err;
        if (!firstError) firstError = err;
        lastError = err;
        remaining -= 1;
        if (settled) return;
        if (callerSignal && callerSignal.aborted && isAbortError(err)) {
          settled = true;
          reject(callerSignal.reason || err);
          return;
        }
        if (remaining === 0) {
          settled = true;
          if (callerSignal && callerSignal.aborted) {
            reject(callerSignal.reason || makeAbortError());
            return;
          }
          if (list.length === 1) {
            reject(lastError || new Error(fallbackMessage));
            return;
          }
          const summary = errors
            .map((e, i) => '#' + (i + 1) + ': ' + msgOf(e))
            .join('；');
          const errOut = new Error(fallbackMessage + '（' + summary + '）');
          errOut.cause = lastError || firstError;
          reject(errOut);
        }
      };

      list.forEach((url, idx) => {
        Promise.resolve()
          .then(() => worker(url, ctrls[idx].signal, idx))
          .then(
            (val) => {
              if (settled) return;
              settled = true;
              abortOthers(idx);
              resolve(val);
            },
            (err) => {
              onReject(idx, err);
            },
          );
      });
    });
  } finally {
    if (callerSignal) callerSignal.removeEventListener('abort', onCallerAbort);
  }
}

function classifyError(error, timedOut) {
  if (timedOut) return { code: 'timeout', message: '请求超时' };
  const msg = error && error.message ? String(error.message) : String(error || '未知错误');
  const retryable = isAbortError(error) ? 0 : retryableStatusOf(error);
  if (retryable === 429) {
    // 保留 BTDig 页面内限流提示的原有措辞/意图；其余统一为友好的限流文案。
    if (/btdig|触发限流/i.test(msg)) return { code: 'rate_limit', message: 'BTDig 触发限流（429），请稍后重试' };
    return { code: 'rate_limit', message: '服务限流（HTTP 429），请稍后重试' };
  }
  if (retryable === 503 || retryable === 504) {
    return { code: 'unavailable', message: '服务暂不可用（HTTP ' + retryable + '），请稍后重试' };
  }
  if (isTimeoutError(error)) return { code: 'timeout', message: '请求超时' };
  if (isAbortError(error)) return { code: 'aborted', message: '已取消' };
  if (/HTTP\s+\d{3}/.test(msg)) return { code: 'http', message: msg };
  if (/解析|非 RSS|非 JSON|Cloudflare|验证|异常页面/.test(msg)) return { code: 'parse', message: msg };
  return { code: 'network', message: msg };
}

function msgOf(error) {
  return error && error.message ? error.message : String(error);
}

// ---------------------------------------------------------------------------
// Cache (LRU-ish bounded TTL, never caches aborted or all-failed responses)
// ---------------------------------------------------------------------------

function cacheGet(key) {
  const hit = cache.get(key);
  if (!hit) return null;
  if (hit.expires <= Date.now()) {
    cache.delete(key);
    return null;
  }
  return hit.value;
}

function cachePut(key, value, ttlMs = CACHE_TTL_MS) {
  if (cache.size >= CACHE_LIMIT) {
    const oldest = cache.keys().next();
    if (!oldest.done) cache.delete(oldest.value);
  }
  cache.set(key, { expires: Date.now() + ttlMs, value });
}

export function clearCaches() {
  cache.clear();
  healthCache.clear();
}

// ---------------------------------------------------------------------------
// 阶段37：SolidTorrents / BitSearch 免费额度识别与共享状态
// ---------------------------------------------------------------------------

// 真实 429 响应（2026-12-27 复核）：
// {"success":false,"error":"Free tier limit exceeded",
//  "limit":{"type":"free_tier_daily","limit":200,"current":448,"remaining":0,
//           "resetAt":"2026-12-28T00:00:00.000Z"}}
// 只认 429 + free-tier JSON；普通 429、HTTP 5xx、解析错误都不算额度耗尽。
function freeTierQuotaInfo(data) {
  if (!data || typeof data !== 'object') return { freeTier: false, resetAtMs: null };
  const limit = data.limit && typeof data.limit === 'object' ? data.limit : {};
  const type = String(limit.type || '');
  const message = [data.error, data.message].filter(Boolean).map((x) => String(x)).join(' ');
  const freeTier = /free_tier/i.test(type) || /free\s*tier/i.test(message);
  if (!freeTier) return { freeTier: false, resetAtMs: null };
  const resetRaw = limit.resetAt;
  const parsed = typeof resetRaw === 'string' && resetRaw ? Date.parse(resetRaw) : NaN;
  return { freeTier: true, resetAtMs: Number.isFinite(parsed) ? parsed : null };
}

function freeTierQuotaFromText(text) {
  let data;
  try { data = JSON.parse(String(text || '')); } catch { return { freeTier: false, resetAtMs: null }; }
  return freeTierQuotaInfo(data);
}

function recordSharedQuota(resetAtMs) {
  const now = Date.now();
  // resetAt 缺失/非法/已过期时给一个短冷却，避免同一进程里每次搜索都先撞 429。
  const until = Number.isFinite(resetAtMs) && resetAtMs > now ? resetAtMs : now + QUOTA_NO_RESET_COOLDOWN_MS;
  if (until > solidBitsearchQuotaUntil) solidBitsearchQuotaUntil = until;
  return until;
}

function sharedQuotaActive() {
  return Date.now() < solidBitsearchQuotaUntil;
}

// 仅 HTTP 429 且响应体是 free-tier JSON 才算额度耗尽，并记录共享 resetAt。
function noteFreeTierResponse(response, text) {
  if (!response || response.status !== 429) return false;
  const info = freeTierQuotaFromText(text);
  if (!info.freeTier) return false;
  recordSharedQuota(info.resetAtMs);
  return true;
}

// 同一 source 内按 infoHash 去重（保留先出现的条目）；不跨源合并、不伪造条目。
function dedupeByInfoHash(items) {
  const seen = new Set();
  const out = [];
  for (const item of items) {
    const hash = item && item.infoHash;
    if (hash && seen.has(hash)) continue;
    if (hash) seen.add(hash);
    out.push(item);
  }
  return out;
}

// ---------------------------------------------------------------------------
// SSRF-safe mirror validation
// ---------------------------------------------------------------------------

const PRIVATE_HOST_RE =
  /^(?:localhost|127\.\d+\.\d+\.\d+|10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|169\.254\.\d+\.\d+|172\.(?:1[6-9]|2\d|3[01])\.\d+\.\d+|0\.0\.0\.0|\[?::1?\]?)$/i;
const PUBLIC_HOSTNAME_RE =
  /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]{2,24}$/;

// 只接受公网域名（纯 hostname），拒绝 IP、localhost、内网后缀、端口、路径和 userinfo，防 SSRF。
export function sanitizeMirrorHost(raw) {
  let s = String(raw || '').trim().toLowerCase();
  if (!s) return null;
  s = s.replace(/^https?:\/\//i, '');
  s = s.replace(/\/+$/, '');
  if (!s || /[/\\?#@:\s]/.test(s)) return null;
  if (PRIVATE_HOST_RE.test(s)) return null;
  if (/\.(?:local|internal|lan|home|corp|arpa|localhost)$/i.test(s)) return null;
  if (!PUBLIC_HOSTNAME_RE.test(s)) return null;
  return s;
}

export function parseMirrors(input) {
  const rawList = Array.isArray(input)
    ? input
    : String(input || '').split(/[\s,;]+/);
  const seen = new Set();
  const out = [];
  for (const item of rawList) {
    const host = sanitizeMirrorHost(item);
    if (!host || seen.has(host)) continue;
    seen.add(host);
    out.push(host);
    if (out.length >= 6) break;
  }
  return out.length ? out : DEFAULT_CLM_HOSTS.slice();
}

// ---------------------------------------------------------------------------
// Text, XML, size, hash, and type helpers
// ---------------------------------------------------------------------------

function stripTags(html) {
  return String(html || '').replace(/<[^>]*>/g, '');
}

export function decodeXmlEntities(text) {
  let s = String(text || '');
  // 先剥离 CDATA，再统一反转义 XML/HTML 实体（避免磁力链里的 &amp; 损坏 tracker 参数）。
  s = s.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1');
  const named = {
    amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ',
    ldquo: '“', rdquo: '”', hellip: '…', middot: '·',
  };
  return s.replace(/&(#x?[0-9a-fA-F]+|[a-zA-Z]+);/g, (match, code) => {
    if (code[0] === '#') {
      const hex = code[1] === 'x' || code[1] === 'X';
      const num = parseInt(code.slice(hex ? 2 : 1), hex ? 16 : 10);
      return Number.isFinite(num) && num >= 0 && num <= 0x10ffff
        ? String.fromCodePoint(num)
        : match;
    }
    const hit = named[code.toLowerCase()];
    return hit === undefined ? match : hit;
  });
}

// 阶段 35 标题统一空白（插件 / 桌面 / Android 一致）：去除首尾 Unicode White_Space，
// 并把连续空白折叠为单个 ASCII 空格。只用于标题字段（及本地构造磁力的 dn），不改写其它字段。
// 显式字符类与 Android 的 Unicode White_Space 集合一致（不含 U+FEFF 与 C0 控制符 0x1c-0x1f）。
const TITLE_WS_RE = /[\t\n\v\f\r \u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+/g;
export function normalizeTitle(value) {
  const s = String(value == null ? '' : value).replace(TITLE_WS_RE, ' ');
  return s.replace(/^ /, '').replace(/ $/, '');
}

function textOf(html) {
  return normalizeTitle(decodeXmlEntities(stripTags(html)));
}

export function fmtSize(bytes) {
  if (bytes == null || Number.isNaN(Number(bytes))) return '未知大小';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let n = Number(bytes);
  let i = 0;
  while (n >= 1024 && i < units.length - 1) {
    n /= 1024;
    i += 1;
  }
  return (i === 0 ? Math.round(n) : n.toFixed(1)) + ' ' + units[i];
}

export function parseSize(text) {
  if (typeof text === 'number') return Number.isFinite(text) && text >= 0 ? Math.round(text) : null;
  const raw = String(text || '').trim();
  if (!raw) return null;
  if (/^\d+$/.test(raw)) {
    const n = Number(raw);
    return Number.isFinite(n) && n >= 0 ? n : null;
  }
  const m = /([\d,]+(?:\.\d+)?)\s*([KMGTP]?)(i?)B/i.exec(raw);
  if (!m) return null;
  // 逗号约定：`1,234.5` 这种带小数点的按千分位；只有 `15,74`（逗号后 1–2 位且无小数点）才按小数逗号。
  const numText = /^\d+,\d{1,2}$/.test(m[1]) ? m[1].replace(',', '.') : m[1].replace(/,/g, '');
  const num = parseFloat(numText);
  if (!Number.isFinite(num) || num < 0) return null;
  const prefix = (m[2] || '').toUpperCase();
  const pow = { '': 0, K: 1, M: 2, G: 3, T: 4, P: 5 }[prefix] ?? 0;
  return Math.round(num * (1024 ** pow));
}

// 带尺寸单位的字符串（`15.74 GB` / `4.71 GiB` / `800 KB` / `800 B`）；纯数字评论数（`5`）不算。
const SIZE_WITH_UNIT_RE = /\d[\d.,]*\s*(?:[KMGTP]i?)?B(?![a-z])/i;

function intOrNull(val) {
  if (val == null || val === '') return null;
  const n = Number.parseInt(String(val).trim(), 10);
  return Number.isFinite(n) && n >= 0 ? n : null;
}

// 做种/下载数（peer counts）的唯一清洗入口：只接受有限非负整数且 <= 10,000,000。
// 0 保留（明确死种）；溢出（如源返回 4294967327，~2^32）、负值、NaN、Infinity → null。
// 字符串数字/小数沿用 intOrNull 的 parseInt 语义（"12" → 12，"12.9" → 12）。
const MAX_PEER_COUNT = 10_000_000;
export function peerInt(val) {
  const n = intOrNull(val);
  return n != null && n <= MAX_PEER_COUNT ? n : null;
}

// 已清洗后的条目（数值类型、0..MAX_PEER_COUNT）才算已知做种/下载数。
function isPeerCount(val) {
  return typeof val === 'number' && Number.isFinite(val) && val >= 0 && val <= MAX_PEER_COUNT;
}

function isoFromDate(val) {
  if (!val) return null;
  const d = new Date(val);
  return Number.isNaN(d.getTime()) ? null : d.toISOString();
}

function isoFromUnix(val) {
  const n = intOrNull(val);
  if (!n) return null;
  return isoFromDate(n * 1000);
}

// 32 位 RFC 4648 Base32 → 40 位小写 Hex（20 字节 info hash）。
const B32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
export function base32ToHex(token) {
  if (!/^[a-zA-Z2-7]{32}$/.test(String(token || ''))) return null;
  let bits = '';
  for (const ch of String(token).toUpperCase()) {
    const idx = B32.indexOf(ch);
    if (idx < 0) return null;
    bits += idx.toString(2).padStart(5, '0');
  }
  let hex = '';
  for (let i = 0; i + 8 <= bits.length; i += 8) {
    hex += parseInt(bits.slice(i, i + 8), 2).toString(16).padStart(2, '0');
  }
  return hex.length === 40 ? hex.toLowerCase() : null;
}

// 孤立代理项 → U+FFFD；正常代理对（emoji 等）保持不变，保证 encodeURIComponent 不抛 URIError。
function wellFormedText(str) {
  const s = String(str == null ? '' : str);
  let out = '';
  for (let i = 0; i < s.length; i += 1) {
    const c = s.charCodeAt(i);
    if (c >= 0xD800 && c <= 0xDBFF) {
      const d = s.charCodeAt(i + 1);
      if (d >= 0xDC00 && d <= 0xDFFF) {
        out += s.charAt(i) + s.charAt(i + 1);
        i += 1;
      } else {
        out += '\uFFFD';
      }
    } else if (c >= 0xDC00 && c <= 0xDFFF) {
      out += '\uFFFD';
    } else {
      out += s.charAt(i);
    }
  }
  return out;
}

// 统一将 40 位 Hex、32 位 Base32（可带 urn:btih: 前缀）归一为 40 位小写 Hex；
// 全零（含全 A 的 Base32 解码结果）与非法值一律返回 null；64 位 v2 hash 不在此处理。
export function normalizeInfoHash(raw) {
  const s = String(raw == null ? '' : raw).trim().replace(/^urn:btih:/i, '').trim();
  let hex = null;
  if (/^[0-9a-fA-F]{40}$/.test(s)) hex = s.toLowerCase();
  else if (/^[a-zA-Z2-7]{32}$/.test(s)) hex = base32ToHex(s);
  return hex && !/^0{40}$/.test(hex) ? hex : null;
}

function decodeMagnetPart(v) {
  try { return decodeURIComponent(String(v)); } catch (e) { return null; }
}

// 只读取查询串里的 xt 参数（按 & 分段、key=value、分别安全 decode）；
// dn / tr / xl 等参数即使包含 "btih:" 文本也不会被当成哈希。
// 带 ? 时只解析 ? 之后的内容；不带 ? 时把整串当查询串（供非 magnet 前缀的字符串兜底提取）。
function magnetXtParams(magnet) {
  const s = String(magnet == null ? '' : magnet).trim();
  const q = s.indexOf('?');
  const query = q >= 0 ? s.slice(q + 1) : s;
  const hashAt = query.indexOf('#');
  const body = hashAt >= 0 ? query.slice(0, hashAt) : query;
  const out = [];
  for (const seg of body.split('&')) {
    if (!seg) continue;
    const eq = seg.indexOf('=');
    const rawKey = eq >= 0 ? seg.slice(0, eq) : seg;
    const key = decodeMagnetPart(rawKey);
    if (key == null || key.toLowerCase() !== 'xt') continue;
    out.push(decodeMagnetPart(eq >= 0 ? seg.slice(eq + 1) : ''));
  }
  return out;
}

// 解析单个 xt 值：urn:btih:<40hex|32base32>（规范化非全零）、v2 纯 sha2-256 multihash
// urn:btmh:1220<64hex>（大小写不敏感、全零拒绝，与桌面 magnetXtKind 一致）、旧式 urn:sha1:<40hex>。
// 返回 { ok, btih }；btih 为规范化后的 40 位小写 hex（非 btih 形式为 null）。
function parseXtValue(value) {
  if (typeof value !== 'string') return { ok: false, btih: null };
  const v = value.trim();
  if (/^urn:btih:/i.test(v)) {
    const h = normalizeInfoHash(v);
    return h ? { ok: true, btih: h } : { ok: false, btih: null };
  }
  const btmh = /^urn:btmh:1220([0-9a-f]{64})$/i.exec(v);
  if (btmh && !/^0{64}$/.test(btmh[1])) {
    return { ok: true, btih: null };
  }
  if (/^urn:sha1:[0-9a-f]{40}$/i.test(v) && !/^urn:sha1:0{40}$/i.test(v)) {
    return { ok: true, btih: null };
  }
  return { ok: false, btih: null };
}

// 仅从 xt 参数提取 btih 并规范化：先出现的合法 btih 作为结果；任一 btih 非法（全零 / 长度异常 /
// 非 hex / 编码损坏）都判为无效，避免 "合法 + 非法" 多值绕过；dn/tr 中的 btih 文本不参与。
export function infoHashOf(magnet) {
  let first = null;
  for (const v of magnetXtParams(magnet)) {
    if (typeof v !== 'string') return null;
    const isBtih = /^urn:btih:/i.test(v.trim());
    const parsed = parseXtValue(v);
    if (!parsed.ok) {
      if (isBtih) return null;
      continue;
    }
    if (parsed.btih && !first) first = parsed.btih;
  }
  return first;
}

export function magnetOf(infoHash, name) {
  const h = normalizeInfoHash(infoHash);
  if (!h) return null;
  const base = 'magnet:?xt=urn:btih:' + h;
  // 阶段 35：本地构造的 dn 使用规范标题；上游自带的完整 magnet 不经过这里、保持原样。
  const cleanName = normalizeTitle(name);
  return cleanName ? base + '&dn=' + encodeURIComponent(wellFormedText(cleanName)) : base;
}

export function compactMagnetOf(infoHash) {
  const h = normalizeInfoHash(infoHash);
  return h ? 'magnet:?xt=urn:btih:' + h : null;
}

export const PUBLIC_TRACKERS = [
  'udp://tracker.opentrackr.org:1337/announce',
  'udp://open.stealth.si:80/announce',
  'udp://tracker.torrent.eu.org:451/announce',
  'udp://exodus.desync.com:6969/announce',
  'udp://tracker.dler.org:6969/announce',
  'https://tracker.moeblog.cn:443/announce',
];

export function appendPublicTrackers(magnet, trackers = PUBLIC_TRACKERS) {
  if (!magnet || typeof magnet !== 'string' || !/^magnet:\?/i.test(magnet)) {
    return magnet || null;
  }
  const existing = new Set();
  let totalTrackers = 0;
  const trRegex = /[?&]tr=([^&]*)/gi;
  let m;
  while ((m = trRegex.exec(magnet)) !== null) {
    totalTrackers += 1;
    let decoded = m[1];
    try {
      decoded = decodeURIComponent(decoded);
    } catch {
      // keep raw on malformed percent-encoding
    }
    existing.add(decoded.trim().toLowerCase());
  }
  if (!Array.isArray(trackers) || !trackers.length) return magnet;
  let out = magnet;
  for (const raw of trackers) {
    if (totalTrackers >= 10) break;
    const tr = String(raw || '').trim();
    if (!tr) continue;
    const key = tr.toLowerCase();
    if (existing.has(key)) continue;
    const chunk = '&tr=' + encodeURIComponent(tr);
    if (out.length + chunk.length > 1800) continue;
    out += chunk;
    existing.add(key);
    totalTrackers += 1;
  }
  return out;
}

// 标题强特征：
// - 动画只有明确的中文 / 英文动画词或常见动漫发布组才算；分辨率 / 封装 / 片源只证明是视频。
// - StudioBand（Студийная банда）为俄语动漫配音组，与 AniLibria / AniBaza / AniDub 同列；
//   允许 Studio Band / studio-band / studio.band / studio_band；JS \b 基于 ASCII 词字符，
//   因而 StudioBandit、The Studio Bandits 不会命中。DreamCast 兼作 Sega 游戏品牌，故意不加入。
// 英文词/发布组统一用 ASCII 边界（而不是 JS 的 \b）：\b 把 `_` 当词字符，
// `...MSubs_ToonsHub_.mkv` 会漏判动画；`StudioBandit` 仍因后随字母被拒绝。
const ANIME_TITLE_RE = /(?<![a-z0-9])(?:anime|animation|cartoon)(?![a-z0-9])|动画|動畫|卡通|(?<![a-z0-9])(?:subsplease|erai[-_ ]?raws|toonshub|horriblesubs|anilibria|anibaza|anidub|studio[\s._-]*band)(?![a-z0-9])/;
// - 剧集靠集数 / 季标记、TV 或明确剧集词；单独的英文 drama 不再归日剧。
//   SxxExx、独立季标记 S05 / S2、Season N、2nd Season、Episode N、EPxx、第N集 / 第N话 / 第N話 / 第N期 / 第N季（含中文数字）、TV / Series。
//   第N 数字字符集与桌面/Android 统一为超集：ASCII + 全角数字 + 中文数字（含繁体 萬 / 兩）。
//   合集「全N集」不在此列，仍保持 ASCII 数字语义。
//   ASCII 边界与桌面/Android 对齐；SxxExx 允许 `S01.E20` 与版本后缀 `v2`
//   （`S01E20v2` 命中，`S01E20x` / 4 位集数 `S01E2000` 不命中）。
const SERIES_TITLE_RE = /(?<![a-z0-9])s\d{1,2}\s*\.?\s*e\d{1,3}(?=(?:v\d+)?(?![a-z0-9]))|(?<![a-z0-9])s\d{1,2}(?![a-z0-9])|(?<![a-z0-9])season\s*\.?\s*\d{1,2}(?![a-z0-9])|(?<![a-z0-9])\d{1,2}(?:st|nd|rd|th)\s+season(?![a-z0-9])|(?<![a-z0-9])episode\s*\.?\s*\d{1,4}(?![a-z0-9])|(?<![a-z0-9])ep\.?\s*\d{1,4}(?![a-z0-9])|第\s*[0-9０-９一二三四五六七八九十百千万萬千零〇两兩]+\s*(?:集|话|話|期|季)|(?<![a-z0-9])(?:tv|series)(?![a-z0-9])|电视剧|電視劇|剧集|劇集|美剧|美劇|英剧|英劇|韩剧|韓劇|连续剧|連續劇/;
// - 电影靠明确电影词，或「4 位年份 + 画质 / 片源规格」。
const MOVIE_TITLE_RE = /电影|電影|(?<![a-z0-9])(?:movies?|films?)(?![a-z0-9])/;
const YEAR_TITLE_RE = /(?<!\d)(?:19|20)\d{2}(?!\d)/;
// 资源规格（可证明是视频，但不证明是动画）。阶段 26 终版与 Android RE_TYPE_VIDEO_SPEC 对齐：
// 补入 avc / 10bit / brrip / webdl / hdtv / 常见容器词以及 1920x1080 / 1280x720 / 3840x2160；
// 阶段 31 与桌面 `_VIDEOISH_RE` 对齐：加入独立 `hdr`（ASCII 边界，仅精确 hdr，不含 hdr10）。
// 原有 VIDEO_EXT_RE 继续独立处理带点的扩展名（如 .mov / .ts / .rmvb），保持既有行为。
// 英文规格 token 同样用 ASCII 边界：`BDRip_1.46.gb_...` 的 `_` 不再阻断命中。
const VIDEO_SPEC_RE = /(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|blu-?ray|bdrip|brrip|web-?rip|web-?dl|webdl|remux|dvdrip|hdtv|hdrip|x26[45]|h\.?26[45]|hevc|av1|avc|10bit|mp4|mkv|avi|m4v|wmv|flv|webm|m2ts|1920x1080|1280x720|3840x2160|hdr)(?![a-z0-9])/;
// `.iso` 是通用光盘镜像（Linux 发行版 / Windows 安装盘 / 软件介质），单凭扩展名不能证明是电影；
// 只有年份 + 视频规格 / 片源或视频封装等其他证据才会判电影（如 Some.Movie.2024.1080p.BluRay.ISO）。
// 文件类型筛选（detectFileType）仍把 .iso 视为视频镜像候选，与本内容类型判断相互独立。
const VIDEO_EXT_RE = /\.(?:mp4|mkv|avi|mov|wmv|flv|webm|m2ts|ts|rmvb|mpg|mpeg|m4v)\b/;
// 明确游戏信号：中文游戏词、PC Game(s)、FitGirl 与 Switch ROM 标记 NSP / XCI —— 无条件归游戏。
// 英文词统一 ASCII 边界（与桌面/Android 一致）：`_FitGirl_` / `_NSP_` 命中，`FitGirlRepack` 不误命中。
const GAME_EXPLICIT_RE = /游戏|遊戲|(?<![a-z0-9])(?:pc\s*games?|fitgirl|nsp|xci)(?![a-z0-9])/;
// 泛化词：只有非视频资源且不命中剧集特征时才归游戏（例如 `Dune ... REPACK 2160p` 是电影）。
const GAME_SOFT_RE = /(?<![a-z0-9])(?:repack|switch)(?![a-z0-9])/;

function hasAnimeTitleFeature(title) {
  return ANIME_TITLE_RE.test(String(title || '').toLowerCase());
}

// 来源本身的“内容类别”足以证明是动画的站点（猜测型综合源需要标题强特征才会被判成动画）。
// 合并去重时，只有这些来源吐出的「动画」才无条件可信，避免旧的标题式误判覆盖明确的电影 / 剧集。
const ANIME_AUTHORITATIVE_SOURCES = new Set([
  'animes', 'nyaa', 'dmhy', 'acgnx', 'bangumi_moe', 'mikan', 'tokyotosho', 'animetosho', 'knaben', 'yts',
]);

function isTrustedAnimeRow(row) {
  if (!row || row.type !== '动画') return false;
  if (ANIME_AUTHORITATIVE_SOURCES.has(String(row.source || ''))) return true;
  return ANIME_TITLE_RE.test(String(row.title || '').toLowerCase());
}

// 合并类型冲突：普通冲突按来源优先级；动画 vs 电影 / 剧集时，只有可信动画来源或标题强特征能保留动画。
function resolveMergedType(currentType, incomingType, currentTrustedAnime, incomingTrustedAnime, incomingHigher) {
  const cur = currentType && currentType !== '其他' ? currentType : '';
  const inc = incomingType && incomingType !== '其他' ? incomingType : '';
  if (!inc) return cur || '其他';
  if (!cur) return inc;
  if (cur === inc) return cur;
  const curIsAnime = cur === '动画';
  const incIsAnime = inc === '动画';
  const curIsFeature = cur === '电影' || cur === '剧集';
  const incIsFeature = inc === '电影' || inc === '剧集';
  if (curIsAnime && incIsFeature) return currentTrustedAnime ? '动画' : inc;
  if (incIsAnime && curIsFeature) return incomingTrustedAnime ? '动画' : cur;
  return incomingHigher ? inc : cur;
}

export function guessType(title) {
  const raw = String(title || '');
  // 传入的标题本身就是合法类型名（含新增的 电影 / 剧集）时直接返回。
  if (TYPES.includes(raw)) return raw;
  const t = raw.toLowerCase();
  const videoish = VIDEO_SPEC_RE.test(t) || VIDEO_EXT_RE.test(t);
  if (/漫画|漫畫|comic|manga/.test(t)) return '漫画';
  // 明确音乐主题 / 标签始终优先（即使同时带视频规格）：'Ghost' 不能命中 'ost'，
  // 'Remastered' 不能命中 'master'，但 '(OST)' / 'OST Album FLAC' / 'Apple Music ...' 仍命中。
  // 英文词统一 ASCII 边界（与桌面/Android 一致）：`_OST_` / `_FLAC_` 命中，字母相邻的更长单词不命中。
  if (/音乐|音樂|(?<![a-z0-9])(?:ost|album|soundtrack|music)(?![a-z0-9])/.test(t)) return '音乐';
  // 仅音频编码格式（FLAC/MP3/无损）不是音乐主题证据：带 1080p/BDRip/REMUX/x265 等
  // 视频规格的动画或影片仍按视频类型判断（阶段 26 修复 Frieren FLAC 误判音乐）。
  if (!videoish && /(?<![a-z0-9])(?:flac|mp3|lossless)(?![a-z0-9])/.test(t)) return '音乐';
  // 合集：补「全季」「全N集/话/話/期」（真实样例「三体 第一季[全8集]」），与桌面/Android 对齐。
  if (/合集|batch|complete|全集|全季|全\s*\d+\s*[集话話期]/.test(t)) return '合集';
  // 只有独立的 ASCII `raw` 标签或中文「生肉」算 RAW（阶段 32 与 Android RE_TYPE_RAW / 桌面 _RAW_RE 统一）：
  // `_RAW_` / `raw` 命中；`Erai-raws` / `Erai_raws` / `Some.RAWs`（raws 非独立 raw）与 `draw` 不命中。
  if (/(?<![a-z0-9])raw(?![a-z0-9])|生肉/.test(t)) return 'RAW';
  if (hasTokusatsuTitle(t)) return '特摄';
  // 明确日剧标记保留；单独的英文 drama 不再强行归日剧（后续按剧集 / 电影 / 其他规则处理）。
  // jdrama / j-drama / dorama 用 ASCII 边界，与桌面/Android 对齐（`_jdrama_`、`_j-drama_` 命中）。
  if (/日剧|日劇|真人|(?<![a-z0-9])(?:j-?drama|dorama)(?![a-z0-9])/.test(t)) return '日剧';
  // 动画只在有强特征时判定；bdrip / webrip / 1080p / 720p / 2160p / .mp4 / .mkv 本身不再证明是动画。
  if (hasAnimeTitleFeature(t)) return '动画';
  if (SERIES_TITLE_RE.test(t)) return '剧集';
  // 阶段 34：游戏移到动画 / 剧集之后、电影之前，与 Android guessTypeFromTitle / 桌面 _guess_type_from_title 完整顺序一致：
  // 漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
  // 明确游戏信号无条件归游戏；泛化词 repack / switch 只在非视频且不命中剧集特征时归游戏。
  // 裸 game(s) 不再作为游戏依据（PC Game(s) 已被上方覆盖），避免 Game of Thrones / The Game 被误判。
  if (GAME_EXPLICIT_RE.test(t)) return '游戏';
  if (GAME_SOFT_RE.test(t) && !videoish && !SERIES_TITLE_RE.test(t)) return '游戏';
  if (MOVIE_TITLE_RE.test(t)) return '电影';
  // 年份 + 资源规格，或只有视频规格但没有剧集特征时，兜底为电影。
  if ((YEAR_TITLE_RE.test(t) && VIDEO_SPEC_RE.test(t)) || videoish) return '电影';
  return '其他';
}

// 阶段 33：特摄精确词表（DSH 插件 / Windows 桌面 / Android 三端一致）。
// 中文：特摄 / 特攝 / 假面骑士 / 假面騎士 / 奥特曼 / 奧特曼 / 超级战队 / 超級戰隊；
// 英文：ASCII 边界的 ultraman / kamen rider / super sentai / tokusatsu（允许空格/多空格）。
// 不再使用裸 rider / sentai：避免 Easy Rider / Rider 1080p / Sentai 1080p 等误判特摄。
export const TOKUSATSU_RE = /特摄|特攝|假面骑士|假面騎士|奥特曼|奧特曼|超级战队|超級戰隊|(?<![a-z0-9])(?:ultraman|kamen\s*rider|super\s*sentai|tokusatsu)(?![a-z0-9])/;

export function hasTokusatsuTitle(title) {
  return TOKUSATSU_RE.test(String(title || '').toLowerCase());
}

function mapNyaaCategory(catId, title) {
  const c = String(catId || '');
  if (c === '1_4') return 'RAW';
  if (c.startsWith('1_')) return '动画';
  if (c.startsWith('2_')) return '音乐';
  if (c.startsWith('3_')) return '漫画';
  // 4_* 默认日剧；标题命中特摄精确词表时归特摄（如 4_4 的奥特曼 / 假面骑士）。
  if (c.startsWith('4_')) return hasTokusatsuTitle(title) ? '特摄' : '日剧';
  if (c === '6_2') return '游戏';
  return guessType(title);
}

function mapTpbCategory(cat, title) {
  const n = Number.parseInt(String(cat || '0'), 10);
  if (n >= 100 && n < 200) return '音乐';
  // TPB 205 / 208 = TV shows；201 / 202 / 207 = Movies / Movies DVDR / HD Movies。
  // 205 / 208 默认剧集；标题命中特摄精确词表时归特摄（201 / 202 / 207 仍固定电影）。
  if (n === 205 || n === 208) return hasTokusatsuTitle(title) ? '特摄' : '剧集';
  if (n === 201 || n === 202 || n === 207) return '电影';
  if (n >= 200 && n < 300) return guessType(title);
  if (n >= 400 && n < 500) return '游戏';
  if (n === 602) return '漫画';
  return guessType(title);
}

function mapDmhyCategory(cat, title) {
  const s = String(cat || '');
  if (/漫畫|漫画/.test(s)) return '漫画';
  if (/音樂|音乐/.test(s)) return '音乐';
  if (/日劇|日剧|特攝/.test(s)) return /特攝/.test(s) ? '特摄' : '日剧';
  if (/RAW/i.test(s)) return 'RAW';
  if (/遊戲|游戏/.test(s)) return '游戏';
  if (/合集|季度全集/.test(s)) return '合集';
  if (/動畫|动画/.test(s)) return '动画';
  return guessType(title);
}

// Knaben（以及复用它的 TokyoTosho / LimeTorrents / TorrentDownloads）的类别映射：
// TV / television / series 只在标题带动画强特征时归动画，否则归剧集（不再直接判日剧）；
// movie / film 只在标题带动画强特征时归动画，否则归电影；没有匹配再回退标题启发式。
function knabenCategoryOf(cat) {
  const s = Array.isArray(cat) ? cat.join(' ') : String(cat || '');
  // TokyoTosho 的 Raws / Batch 以及可能的组合类别（如 Anime / Raw）必须先于 anime 判断；
  // 单纯的 Anime 不含 raw / batch，不受影响。
  // 类别 token 统一用 ASCII 边界（与桌面 / Android 的 raw/raws、batch token 语义一致）：
  // `Raws`、`Anime / Raw`、`Raw / Batch`、`Some_Raws` 命中；`draw` 不命中。
  if (/(?<![a-z0-9])raws?(?![a-z0-9])|生肉/i.test(s)) return 'RAW';
  if (/(?<![a-z0-9])batch(?![a-z0-9])|合集|全集/i.test(s)) return '合集';
  if (/anime|animation/i.test(s)) return '动画';
  if (/audio|music/i.test(s)) return '音乐';
  if (/(?<![a-z0-9])games?(?![a-z0-9])/i.test(s)) return '游戏';
  // Books 不能直接归漫画：Knaben Books 里混有小说/技术书。先认明确的 manga/comic/漫画，
  // 再给 Books 打标记，由 mapKnabenCategory 按标题漫画特征（卷号/manga/comic）决定漫画或「其他」。
  if (/(?<![a-z0-9])(?:comics?|manga)(?![a-z0-9])/i.test(s) || /漫画|漫畫/.test(s)) return '漫画';
  if (/(?<![a-z0-9])books?(?![a-z0-9])/i.test(s)) return '__books__';
  // `TV_Shows` / `Series_HD` / `Movies_HD` 等下划线、连字符分隔的类别同样命中。
  if (/(?<![a-z0-9])tv(?![a-z0-9])|television|(?<![a-z0-9])series(?![a-z0-9])/i.test(s)) return '__series__';
  if (/(?<![a-z0-9])(?:movies?|films?)(?![a-z0-9])/i.test(s)) return '__movie__';
  return '';
}

function mapKnabenCategory(cat, title) {
  const base = knabenCategoryOf(cat);
  if (base === '__books__') return hasMangaTitleCue(title) ? '漫画' : '其他';
  // 阶段 34 三端统一策略：特摄覆盖只用于 TV / Series 类别；明确电影类别（Movies / Film）保持
  // 强动画→动画、否则→电影，使同一部特摄电影在 Knaben Movies / TPB / YTS 等明确电影类别一致为电影。
  // RAW / Batch / Anime / Books / Music / Games 等类别的既有优先级不变。
  if (base === '__series__') {
    if (hasTokusatsuTitle(title)) return '特摄';
    return hasAnimeTitleFeature(title) ? '动画' : '剧集';
  }
  if (base === '__movie__') {
    return hasAnimeTitleFeature(title) ? '动画' : '电影';
  }
  return base || guessType(title);
}

// Books 类别的标题漫画特征：显式 manga/comic/漫画，或卷号（v01-14 / vol. 1 / volume 3）。
// 只用于 Books 类别内部消歧，不参与 guessType，避免普通标题被误判漫画。
const MANGA_TITLE_CUE_RE = /漫画|漫畫|(?<![a-z0-9])(?:manga|comics?)(?![a-z0-9])|(?<![a-z0-9])(?:v\d{2,}(?:\s*[-~–]\s*v?\d+)?|vol\.?\s*\d{1,4}|volume\s*\d{1,4})(?![a-z0-9])/;

function hasMangaTitleCue(title) {
  return MANGA_TITLE_CUE_RE.test(String(title || '').toLowerCase());
}

// 纯动画来源（萌番组 / 蜜柑计划 / AnimeTosho）没有可依赖的类别时：标题推断出的通用视频兜底
// 类型（电影 / 剧集 / 其他）按来源属性归为动画，同时保留音乐 / 漫画 / 合集 / RAW 等明确特征。
function animeSourceType(title) {
  const guessed = guessType(title);
  if (guessed === '电影' || guessed === '剧集' || guessed === '其他') return '动画';
  return guessed;
}

function normalizeKnabenProvider(origin) {
  const raw = String(origin || '').trim().toLowerCase();
  if (!raw) return 'knaben';
  if (raw.includes('pirate') || raw === 'tpb') return 'tpb';
  if (raw.includes('1337x')) return '1337x';
  if (raw.includes('nyaa')) return 'nyaa';
  if (raw.includes('rutracker')) return 'rutracker';
  if (raw.includes('yts')) return 'yts';
  if (raw.includes('eztv')) return 'eztv';
  const clean = raw.replace(/[^a-z0-9]+/g, '');
  return clean || 'knaben';
}

const GENERIC_TOKEN =
  /^(?:\d{3,4}[pi]|\d{3,4}x\d{3,4}|x26[45]|h26[45]|hevc|avc|10bit|8bit|4k|uhd|web|webrip|web-dl|bluray|blu-ray|bdrip|dvdrip|hdrip|remux|hdr|hdr10|\bdv\b|dolby|ddp?|aac|ac3|dts|flac|truehd|atmos|iso|mkv|mp4|avi|m2ts|chd|yts|internal|proper|repack|v\d)$/i;

export function broadKeyword(q) {
  const text = String(q || '').trim();
  const tokens = text.split(/\s+/).filter(Boolean);
  if (tokens.length < 2) return text;
  const useful = tokens.filter((t) => !GENERIC_TOKEN.test(t) && !/^\d+$/.test(t));
  if (!useful.length) return text;
  return useful.reduce((a, b) => (b.length > a.length ? b : a), useful[0]);
}

function xmlTag(block, tagPattern) {
  const re = new RegExp('<(?:' + tagPattern + ')(?:\\s[^>]*)?>([\\s\\S]*?)<\\/(?:' + tagPattern + ')>', 'i');
  const m = re.exec(block);
  return m ? m[1] : '';
}

function safeHref(url) {
  const s = String(url || '').trim();
  if (!s) return null;
  if (/^https?:\/\//i.test(s)) return s;
  if (s.startsWith('//')) return 'https:' + s;
  return null;
}

function safeMagnet(url) {
  const s = String(url || '').trim();
  return /^magnet:\?/i.test(s) ? s : null;
}

async function fetchText(url, { timeoutMs = SOURCE_TIMEOUT_MS, signal, headers = {}, method = 'GET', body } = {}) {
  const guard = withTimeoutSignal(signal, timeoutMs);
  try {
    const response = await fetch(url, {
      method,
      body,
      redirect: 'follow',
      headers: { 'User-Agent': UA, ...headers },
      signal: guard.signal,
    });
    const text = await response.text();
    return { response, text };
  } catch (error) {
    if (guard.isTimedOut()) {
      const err = new Error('请求超时 (' + Math.round(timeoutMs / 1000) + 's)');
      err.name = 'TimeoutError';
      throw err;
    }
    throw error;
  } finally {
    guard.cleanup();
  }
}

// ---------------------------------------------------------------------------
// BTDig curl fallback
// ---------------------------------------------------------------------------
//
// 仅当 Node fetch 发生网络 / 连接失败或超时时，searchBtDig 才回退到系统 curl；
// HTTP 非 2xx、解析失败、取消都不会触发 curl，保持阶段 14 的重试 / 错误 / 取消语义。
// curl 用 spawn 直接传参数（不经过 shell），并用 -w 把最终 HTTP 状态码附在 stdout 末尾，
// 避免额外请求或猜测响应状态；Windows 设置 windowsHide 防止弹出控制台窗口。

const CURL_BINARY = process.platform === 'win32' ? 'curl.exe' : 'curl';

// 官方 onion 校验：SOCKS 参数只允许与 BTDig 官方 onion 的 HTTP URL 一起使用，
// 其它任何主机（clearnet / 第三方 Tor2web 代理）都拒绝走 Tor。
function isOfficialBtDigOnionUrl(url) {
  try {
    const parsed = new URL(String(url));
    return parsed.protocol === 'http:' && parsed.hostname === BTDIG_ONION_HOST;
  } catch {
    return false;
  }
}

function buildCurlArgs(url, { timeoutMs = BTDIG_CURL_TIMEOUT_MS, headers = {}, socks = null } = {}) {
  if (socks) {
    if (!isOfficialBtDigOnionUrl(url)) throw new Error('SOCKS 仅用于 BTDig 官方 onion');
  }
  const maxTimeSec = Math.max(1, Math.ceil((Number(timeoutMs) || 0) / 1000));
  const args = ['-sS', '--compressed', '--max-time', String(maxTimeSec), '-A', UA];
  if (socks) {
    // --socks5-hostname 让 Tor 侧解析 .onion；onion 请求不允许跟随重定向，
    // 避免 3xx 把 SOCKS 用在非官方 onion 目标上（实测 search 直接 200）。
    args.push('--socks5-hostname', String(socks));
  } else {
    args.push('-L');
  }
  for (const [name, value] of Object.entries(headers || {})) {
    if (String(name).toLowerCase() === 'user-agent') continue;
    args.push('-H', String(name) + ': ' + String(value));
  }
  args.push('-w', BTDIG_CURL_STATUS_MARK + '%{http_code}', String(url));
  return args;
}

// 解析 spawn 的原始输出；curl 退出码非 0（DNS / TLS / 超时 / 无法连接等）视为失败。
function parseCurlResult(raw) {
  const exitCode = raw && raw.code != null ? Number(raw.code) : null;
  const stderr = String((raw && raw.stderr) || '').trim().replace(/\s+/g, ' ').slice(0, 300);
  if (exitCode !== 0) {
    throw new Error('curl 抓取失败（exit ' + (raw && raw.code != null ? raw.code : '?') + '）'
      + (stderr ? '：' + stderr : ''));
  }
  const stdout = String((raw && raw.stdout) || '');
  const idx = stdout.lastIndexOf(BTDIG_CURL_STATUS_MARK);
  if (idx < 0) throw new Error('curl 抓取失败（未返回 HTTP 状态码）');
  const statusText = stdout.slice(idx + BTDIG_CURL_STATUS_MARK.length).trim();
  const status = Number(statusText);
  if (!Number.isInteger(status) || status <= 0) {
    throw new Error('curl 抓取失败（无效的 HTTP 状态码：' + statusText.slice(0, 20) + '）');
  }
  return { status, body: stdout.slice(0, idx) };
}

// 真正启动系统 curl：signal 取消时立即 kill 子进程并以 AbortError 结束；清理监听器与定时器。
function runCurl(url, { timeoutMs = BTDIG_CURL_TIMEOUT_MS, signal, headers = {}, socks = null } = {}) {
  return new Promise((resolve, reject) => {
    if (signal && signal.aborted) { reject(abortErrorOf(signal)); return; }
    const maxTimeSec = Math.max(1, Math.ceil((Number(timeoutMs) || 0) / 1000));
    let child;
    try {
      child = spawn(CURL_BINARY, buildCurlArgs(url, { timeoutMs, headers, socks }), {
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
    } catch (error) {
      reject(error);
      return;
    }
    let stdout = '';
    let stderr = '';
    let settled = false;
    let hardTimer = null;
    const cleanup = () => {
      if (signal) signal.removeEventListener('abort', onAbort);
      if (hardTimer) { clearTimeout(hardTimer); hardTimer = null; }
    };
    const settle = (fn, value) => {
      if (settled) return;
      settled = true;
      cleanup();
      fn(value);
    };
    const killChild = () => {
      try { child.kill(); } catch { /* ignore */ }
    };
    const onAbort = () => {
      killChild();
      settle(reject, abortErrorOf(signal));
    };
    if (signal) signal.addEventListener('abort', onAbort, { once: true });
    // 兜底：即使 --max-time 失效，也不能让子进程无限挂住调用方。
    hardTimer = setTimeout(() => {
      killChild();
      const err = new Error('curl 抓取超时 (' + maxTimeSec + 's)');
      err.name = 'TimeoutError';
      settle(reject, err);
    }, maxTimeSec * 1000 + 2000);
    if (child.stdout && typeof child.stdout.setEncoding === 'function') child.stdout.setEncoding('utf8');
    if (child.stderr && typeof child.stderr.setEncoding === 'function') child.stderr.setEncoding('utf8');
    if (child.stdout) child.stdout.on('data', (chunk) => { stdout += chunk; });
    if (child.stderr) child.stderr.on('data', (chunk) => { stderr += chunk; });
    child.on('error', (error) => {
      const code = error && error.code ? '（' + error.code + '）' : '';
      settle(reject, new Error('无法启动 curl' + code + '：' + msgOf(error)));
    });
    child.on('close', (code) => {
      if (signal && signal.aborted) { settle(reject, abortErrorOf(signal)); return; }
      settle(resolve, { stdout, stderr, code });
    });
  });
}

// 可注入的 curl 传输层：返回 { status, body }。测试通过 __test.setCurlFetcher 替换，
// 默认实现调用系统 curl（runCurl + parseCurlResult）。
async function defaultCurlFetcher({ url, timeoutMs, signal, headers, socks }) {
  const raw = await runCurl(url, { timeoutMs, signal, headers, socks });
  return parseCurlResult(raw);
}

let curlFetcher = defaultCurlFetcher;

// searchBtDig 的 curl 回退：非 2xx 抛 `HTTP <code>`（交给阶段 14 的限流重试 / 友好文案），
// 其它失败抛出同时包含原 fetch 错误与 curl 错误的可读信息；取消始终是 AbortError。
async function fetchTextViaCurl(url, { timeoutMs = BTDIG_CURL_TIMEOUT_MS, signal, headers = {}, fetchError = null, socks = null } = {}) {
  if (signal && signal.aborted) throw abortErrorOf(signal);
  const fail = (detail) => new Error(
    'BTDig 抓取失败（' + (fetchError ? 'Node fetch：' + msgOf(fetchError) + '；' : '') + 'curl 回退：' + detail + '）',
  );
  let result;
  try {
    result = await raceAbort(Promise.resolve().then(() => curlFetcher({ url, timeoutMs, signal, headers, socks })), signal);
  } catch (error) {
    if (signal && signal.aborted) throw abortErrorOf(signal);
    if (isAbortError(error)) throw error;
    throw fail(msgOf(error));
  }
  if (signal && signal.aborted) throw abortErrorOf(signal);
  const status = Number(result && result.status);
  if (!Number.isInteger(status) || status <= 0) throw fail('未返回有效 HTTP 状态码');
  if (status < 200 || status >= 300) throw new Error('HTTP ' + status);
  return result && result.body != null ? String(result.body) : '';
}

// Node fetch 的网络 / 连接失败 / 超时才允许回退 curl；AbortError 永不回退。
function isCurlFallbackError(error) {
  if (!error || isAbortError(error)) return false;
  if (error.name === 'TimeoutError' || isTimeoutError(error)) return true;
  if (error.name === 'TypeError') return true;
  const cause = error.cause || {};
  const text = msgOf(error) + ' ' + msgOf(cause) + ' ' + String(cause.code || '');
  return /fetch failed|UND_ERR|ECONN|ENOTFOUND|EAI_AGAIN|ETIMEDOUT|EPIPE|socket hang up|network|超时/i.test(text);
}

// ---------------------------------------------------------------------------
// BTDig Tor SOCKS 探测（官方 onion 优先）
// ---------------------------------------------------------------------------
//
// 只接受本机回环 SOCKS（127.0.0.1 / localhost / ::1），不做端口扫描；
// 环境变量 BT_SEARCH_TOR_SOCKS 可显式指定或设为 off/none/0/false/disabled 强制关闭。
// 用 SOCKS5 无认证握手确认对端确实是 SOCKS（而不是恰好占用的其它本地服务），
// 单候选 350ms 超时；成功缓存 10s、失败缓存 3s，避免每次搜索都重复探测。

function normalizeTorSocksEndpoint(value) {
  let raw = String(value == null ? '' : value).trim();
  if (!raw) return null;
  let host = '127.0.0.1';
  let portText = raw;
  if (raw.startsWith('[')) {
    // [::1]:9050
    const end = raw.indexOf(']');
    if (end < 0 || raw[end + 1] !== ':') return null;
    host = raw.slice(1, end).toLowerCase();
    portText = raw.slice(end + 2);
  } else if (raw.includes(':')) {
    const idx = raw.lastIndexOf(':');
    host = raw.slice(0, idx).trim().toLowerCase();
    portText = raw.slice(idx + 1).trim();
  }
  if (host === 'localhost' || host === '::1') host = host === 'localhost' ? '127.0.0.1' : '::1';
  // 仅允许本机回环地址；不做任意远程代理转发。
  if (host !== '127.0.0.1' && host !== '::1') return null;
  if (!/^\d{1,5}$/.test(portText)) return null;
  const port = Number(portText);
  if (!Number.isInteger(port) || port < 1 || port > 65535) return null;
  return (host === '::1' ? '[::1]' : '127.0.0.1') + ':' + port;
}

function parseTorSocksCandidate(text) {
  const idx = text.lastIndexOf(':');
  const host = text.startsWith('[') ? '::1' : '127.0.0.1';
  return { host, port: Number(text.slice(idx + 1)) };
}

// SOCKS5 问候（05 01 00 → 05 00）探测；总预算 timeoutMs 内完成连接 + 握手。
function probeTorSocks(endpoint, timeoutMs = BTDIG_TOR_PROBE_TIMEOUT_MS) {
  return new Promise((resolve) => {
    const startedAt = Date.now();
    const target = parseTorSocksCandidate(endpoint);
    let socket = null;
    let done = false;
    let timer = null;
    const finish = (ok) => {
      if (done) return;
      done = true;
      if (timer) { clearTimeout(timer); timer = null; }
      if (socket) {
        try {
          socket.removeAllListeners();
          socket.on('error', () => {});
          socket.destroy();
        } catch { /* ignore */ }
      }
      resolve(ok);
    };
    timer = setTimeout(() => finish(false), Math.max(1, timeoutMs));
    try {
      socket = netConnect({ host: target.host, port: target.port });
    } catch {
      finish(false);
      return;
    }
    let buf = Buffer.alloc(0);
    socket.on('connect', () => {
      const remaining = Math.max(1, timeoutMs - (Date.now() - startedAt));
      try {
        socket.setTimeout(remaining, () => finish(false));
        socket.write(Buffer.from([0x05, 0x01, 0x00]));
      } catch {
        finish(false);
      }
    });
    socket.on('data', (chunk) => {
      buf = Buffer.concat([buf, chunk]);
      if (buf.length < 2) return;
      finish(buf[0] === 0x05 && buf[1] === 0x00);
    });
    socket.on('error', () => finish(false));
    socket.on('close', () => finish(false));
  });
}

let torSocksProbe = probeTorSocks;
let torSocksCache = { key: null, endpoint: null, expires: 0 };
let torSocksPending = null;
let torSocksPendingKey = null;

function torSocksCandidates(envRaw) {
  const raw = String(envRaw == null ? '' : envRaw).trim();
  if (/^(off|none|false|0|disabled)$/i.test(raw)) return [];
  if (raw) {
    const endpoint = normalizeTorSocksEndpoint(raw);
    return endpoint ? [endpoint] : [];
  }
  return BTDIG_TOR_DEFAULT_CANDIDATES.slice();
}

// 返回可用的本机 SOCKS 端点（如 127.0.0.1:9050），不可用返回 null。
function resolveBtDigTorSocks() {
  const envRaw = String(process.env[BTDIG_TOR_SOCKS_ENV] || '').trim();
  const cacheKey = envRaw.toLowerCase();
  const now = Date.now();
  if (torSocksCache.key === cacheKey && torSocksCache.expires > now) {
    return Promise.resolve(torSocksCache.endpoint);
  }
  if (torSocksPending && torSocksPendingKey === cacheKey) return torSocksPending;
  const candidates = torSocksCandidates(envRaw);
  const pending = (async () => {
    let endpoint = null;
    for (const candidate of candidates) {
      let ok = false;
      try {
        ok = await torSocksProbe(candidate, BTDIG_TOR_PROBE_TIMEOUT_MS);
      } catch {
        ok = false;
      }
      if (ok) { endpoint = candidate; break; }
    }
    torSocksCache = {
      key: cacheKey,
      endpoint,
      expires: Date.now() + (endpoint ? BTDIG_TOR_CACHE_TTL_MS : BTDIG_TOR_FAILURE_TTL_MS),
    };
    return endpoint;
  })();
  torSocksPending = pending;
  torSocksPendingKey = cacheKey;
  pending.then(() => {
    if (torSocksPending === pending) { torSocksPending = null; torSocksPendingKey = null; }
  }, () => {
    if (torSocksPending === pending) { torSocksPending = null; torSocksPendingKey = null; }
  });
  return pending;
}

// 路由决策：Tor SOCKS 可用 → 官方 onion（仅 curl）；否则保持既有 clearnet fetch→curl 行为。
async function resolveBtDigRoute(signal) {
  let socks = null;
  try {
    socks = await raceAbort(resolveBtDigTorSocks(), signal);
  } catch (error) {
    if ((signal && signal.aborted) || isAbortError(error)) throw error;
    socks = null;
  }
  if (socks) return { socks, base: BTDIG_ONION_BASE };
  return { socks: null, base: BTDIG_CLEARNET_BASE };
}

// BTDig 页面抓取（searchBtDig 与健康探测共用）：返回响应正文，由调用方再做
// CAPTCHA / 限流 / 结果解析判定。仅在 Node fetch 网络 / 连接失败或超时时回退 curl；
// HTTP 非 2xx、解析失败、取消（AbortError）都不会触发 curl，取消 / deadline 经 signal 传给 curl。
// socks 非空时直接走系统 curl + --socks5-hostname，且只允许官方 onion URL；不经过 clearnet/第三方代理。
async function fetchBtDigPage(url, {
  signal,
  fetchTimeoutMs = BTDIG_FETCH_TIMEOUT_MS,
  curlTimeoutMs = BTDIG_CURL_TIMEOUT_MS,
  socks = null,
} = {}) {
  const headers = { Accept: 'text/html' };
  if (socks) {
    if (!isOfficialBtDigOnionUrl(url)) throw new Error('SOCKS 仅用于 BTDig 官方 onion');
    return fetchTextViaCurl(url, {
      timeoutMs: curlTimeoutMs,
      signal,
      headers,
      socks,
    });
  }
  let fetched = null;
  let fetchError = null;
  try {
    fetched = await fetchText(url, { timeoutMs: fetchTimeoutMs, signal, headers });
  } catch (error) {
    // 已取消 / AbortError 绝不启动 curl；非网络类错误也不回退。
    if ((signal && signal.aborted) || isAbortError(error)) throw error;
    if (!isCurlFallbackError(error)) throw error;
    fetchError = error;
  }
  if (fetched) {
    // HTTP 状态与解析失败保持原语义：不改为 curl，阶段 14 的限流重试 / 友好文案照常生效。
    if (!fetched.response.ok) throw new Error('HTTP ' + fetched.response.status);
    return fetched.text;
  }
  return fetchTextViaCurl(url, {
    timeoutMs: curlTimeoutMs,
    signal,
    headers,
    fetchError,
  });
}

// 测试钩子：替换 / 恢复 curl 传输实现并暴露纯函数，便于离线覆盖参数与状态码解析。
export const __test = {
  BTDIG_FETCH_TIMEOUT_MS,
  BTDIG_CURL_TIMEOUT_MS,
  BTDIG_HEALTH_FETCH_TIMEOUT_MS,
  BTDIG_HEALTH_CURL_TIMEOUT_MS,
  BTDIG_ONION_HOST,
  BTDIG_ONION_BASE,
  BTDIG_CLEARNET_BASE,
  BTDIG_TOR_SOCKS_ENV,
  BTDIG_TOR_PROBE_TIMEOUT_MS,
  HEALTH_TIMEOUT_MS,
  HEALTH_DEADLINE_MS,
  HEALTH_CANCEL_GRACE_MS,
  SLOW_SOURCE_TIMEOUT_MS,
  buildCurlArgs,
  parseCurlResult,
  normalizeTorSocksEndpoint,
  probeTorSocks,
  isOfficialBtDigOnionUrl,
  defaultCurlFetcher,
  resolveBtDigTorSocks,
  resolveBtDigRoute,
  setTorSocksProbe(fn) {
    if (typeof fn !== 'function') throw new TypeError('Tor SOCKS 探测器必须是函数');
    torSocksProbe = fn;
    torSocksCache = { key: null, endpoint: null, expires: 0 };
    torSocksPending = null;
    torSocksPendingKey = null;
  },
  resetBtDigTor() {
    torSocksProbe = probeTorSocks;
    torSocksCache = { key: null, endpoint: null, expires: 0 };
    torSocksPending = null;
    torSocksPendingKey = null;
  },
  setCurlFetcher(fn) {
    if (typeof fn !== 'function') throw new TypeError('curl fetcher 必须是函数');
    curlFetcher = fn;
  },
  resetCurlFetcher() {
    curlFetcher = defaultCurlFetcher;
  },
  getSolidBitsearchQuotaUntil() {
    return solidBitsearchQuotaUntil;
  },
  setSolidBitsearchQuotaUntil(ms) {
    solidBitsearchQuotaUntil = Number.isFinite(Number(ms)) ? Number(ms) : 0;
  },
  resetSolidBitsearchQuota() {
    solidBitsearchQuotaUntil = 0;
  },
};

// ---------------------------------------------------------------------------
// Source 1: Anime Garden (JSON API, exposes raw provider dmhy/mikan/moe/ani)
// ---------------------------------------------------------------------------

export async function searchAnimeGarden(q, type, signal) {
  let url = ANIMES_API + '?search=' + encodeURIComponent(q) + '&limit=50';
  if (type && type !== 'all' && ANIMES_UPSTREAM_TYPES.has(type)) url += '&types=' + encodeURIComponent(type);
  const { response, text } = await fetchText(url, {
    timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
    signal,
    headers: { Accept: 'application/json' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  const rows = (data && data.resources) || [];
  return rows.map((r) => {
    const magnet = safeMagnet(r.magnet);
    const hash = infoHashOf(magnet);
    const provider = String(r.provider || '').trim().toLowerCase() || '';
    // 阶段 35：发布者优先 fan-sub 名（去空白后非空），否则 publisher.name，否则空串。
    // 真实样本：fansub.name=喵萌奶茶屋、publisher.name=nekomoekissaten → 取前者。
    const fansubName = r.fansub && typeof r.fansub.name === 'string' ? r.fansub.name.trim() : '';
    const publisherName = r.publisher && typeof r.publisher.name === 'string' ? r.publisher.name.trim() : '';
    const pubName = fansubName || publisherName || '';
    return {
      id: 'animes:' + (r.id == null ? r.title : r.id),
      title: normalizeTitle(r.title),
      source: 'animes',
      provider,
      sources: ['animes'],
      providers: provider ? [provider] : [],
      type: r.type || '其他',
      size: typeof r.size === 'number' ? r.size : parseSize(r.size),
      createdAt: isoFromDate(r.createdAt),
      magnet: magnet || magnetOf(hash, r.title),
      torrent: safeHref(r.torrent),
      href: safeHref(r.href),
      publisher: pubName,
      seeders: null,
      leechers: null,
      infoHash: hash,
      fileCount: null,
      format: null,
    };
  }).filter((r) => r.title);
}

// ---------------------------------------------------------------------------
// Source 2: Nyaa RSS (with seeders / leechers / .torrent / size)
// ---------------------------------------------------------------------------

export function parseNyaaRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('Nyaa 返回异常 HTML（可能被拦截）');
    throw new Error('Nyaa 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const torrent = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'guid')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const hashRaw = decodeXmlEntities(xmlTag(block, 'nyaa:infoHash|infoHash'));
        const hash = normalizeInfoHash(hashRaw);
        const seeders = peerInt(decodeXmlEntities(xmlTag(block, 'nyaa:seeders|seeders')));
        const leechers = peerInt(decodeXmlEntities(xmlTag(block, 'nyaa:leechers|leechers')));
        const sizeText = decodeXmlEntities(xmlTag(block, 'nyaa:size|size'));
        const catId = decodeXmlEntities(xmlTag(block, 'nyaa:categoryId|categoryId'));
        const viewId = href ? href.split('/').pop() : title;
        out.push({
          id: 'nyaa:' + viewId,
          title,
          source: 'nyaa',
          provider: 'nyaa',
          sources: ['nyaa'],
          providers: ['nyaa'],
          type: mapNyaaCategory(catId, title),
          size: parseSize(sizeText),
          createdAt: isoFromDate(pubDate),
          magnet: magnetOf(hash, title),
          torrent,
          href,
          publisher: '',
          seeders,
          leechers,
          infoHash: hash,
          fileCount: null,
          format: null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchNyaa(q, signal) {
  const url = NYAA_RSS + encodeURIComponent(q);
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseNyaaRss(text);
}

// ---------------------------------------------------------------------------
// Source 3: The Pirate Bay (apibay.org JSON API, with seeders / leechers)
// ---------------------------------------------------------------------------

const TPB_STOP_WORDS = new Set([
  '1080p', '720p', '2160p', '4k',
  'x264', 'x265', 'hevc', 'h264', 'h265',
  'webrip', 'webdl', 'web-dl', 'bdrip',
  'mp4', 'mkv', 'aac', 'hdr', '10bit',
]);

export function filterTpbRelevant(items, query) {
  if (!Array.isArray(items) || !items.length) return [];
  const tokens = String(query || '')
    .normalize('NFKC')
    .toLowerCase()
    .split(/[\s.,;:!?()[\]{}"'/\\|_+~`@#$%^&*=<>，。！？、；：“”‘’（）【】《》]+/)
    .map((t) => t.replace(/^-+|-+$/g, ''))
    .filter(Boolean);
  if (!tokens.length) return [];
  const nonStop = tokens.filter((t) => !TPB_STOP_WORDS.has(t));
  const coreTokens = nonStop.length ? nonStop : tokens;
  return items.filter((item) => {
    const title = String((item && item.title) || '').normalize('NFKC').toLowerCase();
    return coreTokens.some((tok) => title.includes(tok));
  });
}

export function parseTpbJson(data) {
  if (!Array.isArray(data)) return [];
  const out = [];
  for (const r of data) {
    if (!r || String(r.id) === '0') continue;
    // apibay 标题可能带 HTML/XML 实体（真实样例 `...-R&amp;H`）：先解码一次再用于展示、类型与磁力 dn。
    const title = normalizeTitle(decodeXmlEntities(String(r.name || '')));
    if (!title || title === 'No results returned') continue;
    const hash = normalizeInfoHash(r.info_hash);
    if (!hash) continue;
    out.push({
      id: 'tpb:' + String(r.id),
      title,
      source: 'tpb',
      provider: 'tpb',
      sources: ['tpb'],
      providers: ['tpb'],
      type: mapTpbCategory(r.category, title),
      size: parseSize(r.size),
      createdAt: isoFromUnix(r.added),
      magnet: magnetOf(hash, title),
      torrent: null,
      href: 'https://thepiratebay.org/description.php?id=' + encodeURIComponent(String(r.id)),
      publisher: String(r.username || '').trim(),
      seeders: peerInt(r.seeders),
      leechers: peerInt(r.leechers),
      infoHash: hash,
      fileCount: intOrNull(r.num_files),
      format: null,
    });
  }
  return out;
}

export async function searchTpb(q, signal) {
  const rawQ = String(q || '').trim();
  // apibay.org 会剥空纯非 ASCII（如纯中文）查询并退化为返回全站 Top 100 英文热门，直接跳过请求。
  if (!/[a-zA-Z0-9]/.test(rawQ)) return [];
  const url = TPB_API + encodeURIComponent(q);
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/json' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  return filterTpbRelevant(parseTpbJson(data), rawQ);
}

// ---------------------------------------------------------------------------
// Source 4: DMHY Official RSS (direct fallback, Base32 hash normalized)
// ---------------------------------------------------------------------------

export function parseDmhyRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('DMHY 返回异常 HTML（可能被拦截）');
    throw new Error('DMHY 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const author = decodeXmlEntities(xmlTag(block, 'author')).trim();
        const cat = decodeXmlEntities(xmlTag(block, 'category')).trim();
        const encUrlM = /<enclosure\b[^>]*\burl="([^"]+)"/i.exec(block);
        const encLenM = /<enclosure\b[^>]*\blength="(\d+)"/i.exec(block);
        const encUrl = encUrlM ? decodeXmlEntities(encUrlM[1]).trim() : '';
        const magnet = safeMagnet(encUrl);
        const torrent = magnet ? null : safeHref(encUrl);
        const hash = infoHashOf(magnet || encUrl);
        // DMHY RSS 经常把 enclosure length 填成 "1" 占位，大于 1024 才视为有效体积。
        const encBytes = encLenM ? Number.parseInt(encLenM[1], 10) : 0;
        const size = Number.isFinite(encBytes) && encBytes > 1024 ? encBytes : null;
        const idPart = (href && href.split('/').pop()) || hash || title;
        out.push({
          id: 'dmhy:' + idPart,
          title,
          source: 'dmhy',
          provider: 'dmhy',
          sources: ['dmhy'],
          providers: ['dmhy'],
          type: mapDmhyCategory(cat, title),
          size,
          createdAt: isoFromDate(pubDate),
          magnet: magnet || magnetOf(hash, title),
          torrent,
          href,
          publisher: author,
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format: null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchDmhy(q, signal) {
  const clean = String(q || '').trim().replace(/\s+/g, ' ');
  const url = DMHY_RSS + encodeURIComponent(clean);
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseDmhyRss(text);
}

// ---------------------------------------------------------------------------
// Source 5: EZTV (latest TV stream API, unified local token matcher)
// ---------------------------------------------------------------------------

// EZTV 本地匹配规则（与桌面 server.py `_eztv_match` 逐条一致，Android 同步）：
// 1. NFKC + lowercase 后按 Unicode 字母/数字连续段切分 token（标点/点/连字符/括号都是分隔）。
// 2. 停用词仅在查询还有其它内容词时忽略；全部是停用词时按普通词处理。
// 3. 年份、季、集、技术规格是 HARD 强约束，其余为 SOFT 片名内容词。
// 4. 普通 Latin/数字 token 与标题 token 精确相等（不做子串匹配，避免 us→house、the→other）；
//    含 CJK 的 token 用标题归一化字符串 includes；季/集 token 允许季集前缀匹配。
// 5. broad 忽略英文虚词但要求全部内容词命中（与 precise 在本地 matcher 内一致，避免 soft OR 噪声）；
//    precise 仍经全局逐词字面过滤；空查询/无 token 返回 true。
const EZTV_STOP_WORDS = new Set([
  'the', 'a', 'an', 'of', 'and', 'or', 'to', 'in', 'on', 'at', 'for', 'from', 'with', 'by',
  'vs', 'v', 'feat', 'ft',
]);
const EZTV_HARD_TAGS = new Set([
  '480p', '576p', '720p', '1080p', '1080i', '2160p', '4k', 'uhd', 'hdr', 'hdr10', 'dv', 'dovi',
  'x264', 'x265', 'h264', 'h265', 'hevc', 'avc', 'av1', '10bit', '8bit', 'web', 'webrip', 'webdl',
  'bluray', 'bdrip', 'bdremux', 'remux', 'hdtv', 'dvdrip', 'aac', 'ac3', 'eac3', 'dts', 'truehd',
  'atmos', 'mp4', 'mkv', 'avi', 'flac', 'mp3', 'proper', 'repack', 'extended', 'unrated',
  'internal', 'dl',
]);
const EZTV_YEAR_RE = /^(19|20)\d{2}$/;
const EZTV_SEASON_RE = /^s\d{1,2}$/;
const EZTV_EPISODE_RE = /^s\d{1,2}e\d{1,3}$/;
const EZTV_X_EPISODE_RE = /^\d{1,2}x\d{1,2}$/;
const EZTV_CJK_RE = /[\u3400-\u9fff\u3040-\u30ff\uac00-\ud7af]/;
const EZTV_TOKEN_RE = /[\p{L}\p{N}]+/gu;

function eztvTokens(text) {
  const normalized = String(text == null ? '' : text).normalize('NFKC').toLowerCase();
  const tokens = normalized.match(EZTV_TOKEN_RE) || [];
  return { normalized, tokens };
}

function eztvIsHardToken(tok) {
  return EZTV_YEAR_RE.test(tok)
    || EZTV_SEASON_RE.test(tok)
    || EZTV_EPISODE_RE.test(tok)
    || EZTV_X_EPISODE_RE.test(tok)
    || EZTV_HARD_TAGS.has(tok);
}

function eztvTokenMatches(qtok, titleTokens, titleSet, normalizedTitle) {
  if (EZTV_CJK_RE.test(qtok)) return normalizedTitle.includes(qtok);
  if (EZTV_SEASON_RE.test(qtok)) {
    return titleSet.has(qtok) || titleTokens.some((t) => t.startsWith(qtok + 'e'));
  }
  if (EZTV_EPISODE_RE.test(qtok) || EZTV_X_EPISODE_RE.test(qtok)) {
    return titleSet.has(qtok) || titleTokens.some((t) => t.startsWith(qtok));
  }
  return titleSet.has(qtok);
}

export function eztvQueryMatches(title, keyword, mode = 'broad') {
  const q = eztvTokens(keyword);
  if (!q.tokens.length) return true;
  const seen = new Set();
  const deduped = [];
  for (const tok of q.tokens) {
    if (seen.has(tok)) continue;
    seen.add(tok);
    deduped.push(tok);
  }
  const hasContent = deduped.some((tok) => !EZTV_STOP_WORDS.has(tok));
  const tokens = hasContent
    ? deduped.filter((tok) => !EZTV_STOP_WORDS.has(tok))
    : deduped;
  if (!tokens.length) return true;
  const t = eztvTokens(title);
  const titleSet = new Set(t.tokens);
  const matches = (tok) => eztvTokenMatches(tok, t.tokens, titleSet, t.normalized);
  // broad 忽略英文虚词但要求全部内容词命中，避免 soft OR 噪声（如 The Last Ship 仅因 last 混入）；
  // precise 仍经全局逐词字面过滤；未知 mode 按 broad 处理，同样要求全部内容词命中。
  return tokens.every(matches);
}

export function parseEztvJson(data, keyword, mode = 'broad') {
  const list = (data && data.torrents) || [];
  const out = [];
  for (const t of list) {
    const title = normalizeTitle(t.title || t.filename || '');
    if (!title) continue;
    if (!eztvQueryMatches(title, keyword, mode)) continue;
    const magnet = safeMagnet(t.magnet_url);
    const hash = normalizeInfoHash(t.hash) || infoHashOf(magnet);
    out.push({
      id: 'eztv:' + String(t.id),
      title,
      source: 'eztv',
      provider: 'eztv',
      sources: ['eztv'],
      providers: ['eztv'],
      type: '剧集',
      size: parseSize(t.size_bytes),
      createdAt: isoFromUnix(t.date_released_unix),
      magnet: magnet || magnetOf(hash, title),
      torrent: safeHref(t.torrent_url),
      href: t.id ? 'https://eztvx.to/ep/' + encodeURIComponent(String(t.id)) + '/' : null,
      publisher: 'EZTV',
      seeders: peerInt(t.seeds),
      leechers: peerInt(t.peers),
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchEztv(q, mode, signal) {
  const { response, text } = await fetchText(EZTV_API, {
    signal,
    headers: { Accept: 'application/json' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  return parseEztvJson(data, q, mode);
}

// ---------------------------------------------------------------------------
// Source 6: 磁力猫 (cilimao v3.0) — per-host session, single-flight, circuit breaker
// ---------------------------------------------------------------------------

function getHostState(host) {
  let st = clmHostStates.get(host);
  if (!st) {
    st = { cookie: '', cookieAt: 0, fails: 0, cooldownUntil: 0, challengeFlight: null };
    clmHostStates.set(host, st);
  }
  if (st.cookie && Date.now() - st.cookieAt > CLM_COOKIE_TTL_MS) {
    st.cookie = '';
    st.cookieAt = 0;
  }
  return st;
}

function recordHostSuccess(host) {
  const st = getHostState(host);
  st.fails = 0;
  st.cooldownUntil = 0;
  clmLastGoodHost = host;
}

function recordHostFailure(host) {
  const st = getHostState(host);
  if (st.cooldownUntil > Date.now()) return; // 冷却期内不叠加计数
  st.fails += 1;
  st.cookie = '';
  st.cookieAt = 0;
  if (st.fails >= CLM_FAIL_THRESHOLD) {
    st.cooldownUntil = Date.now() + CLM_COOLDOWN_MS;
  }
}

function rememberHostCookie(host, jar) {
  const st = getHostState(host);
  for (const raw of jar || []) {
    const pair = String(raw).split(';')[0].trim();
    if (!pair) continue;
    if (/^server_name_session=/i.test(pair)) {
      st.cookie = pair;
      st.cookieAt = Date.now();
      return;
    }
    if (!st.cookie) {
      st.cookie = pair;
      st.cookieAt = Date.now();
    }
  }
}

async function clmRawRequest(host, path, { method = 'GET', body, signal } = {}) {
  const st = getHostState(host);
  const url = 'https://' + host + path;
  const headers = {
    Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
    'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
  };
  if (st.cookie) headers.Cookie = st.cookie;
  if (body) headers['Content-Type'] = 'application/x-www-form-urlencoded';
  const { response, text } = await fetchText(url, {
    timeoutMs: CLM_TIMEOUT_MS,
    signal,
    method,
    body,
    headers,
  });
  const jar = typeof response.headers.getSetCookie === 'function'
    ? response.headers.getSetCookie()
    : [response.headers.get('set-cookie')].filter(Boolean);
  rememberHostCookie(host, jar);
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return text;
}

// 按 host 做单飞 challenge：多个等待者共享一次 POST；单个等待者取消不影响其他等待者，
// 只有最后一个等待者也取消时才中止该 POST。
function clmPassGateSingleFlight(host, path, callerSignal) {
  if (callerSignal && callerSignal.aborted) return Promise.reject(abortErrorOf(callerSignal));
  const st = getHostState(host);
  let entry = st.challengeFlight;
  if (!entry) {
    const controller = new AbortController();
    entry = { controller, consumers: 0, settled: false, promise: null };
    entry.promise = (async () => {
      const body = await clmRawRequest(host, path, {
        method: 'POST',
        body: 'act=challenge',
        signal: controller.signal,
      });
      let parsed = null;
      try { parsed = JSON.parse(body); } catch {
        throw new Error('验证返回非 JSON：' + body.slice(0, 80));
      }
      if (Number(parsed && parsed.code) !== 1) {
        throw new Error('验证未通过：' + body.slice(0, 80));
      }
      return true;
    })().then(
      (value) => {
        entry.settled = true;
        if (st.challengeFlight === entry) st.challengeFlight = null;
        return value;
      },
      (error) => {
        entry.settled = true;
        if (st.challengeFlight === entry) st.challengeFlight = null;
        throw error;
      },
    );
    // 所有等待者都取消后 entry 会以 AbortError 结束且无人等待；显式标记为已处理。
    entry.promise.catch(() => {});
    st.challengeFlight = entry;
  }
  return attachSharedWaiter(entry, callerSignal, (reason) => {
    // 最后一个等待者取消：立刻摘除条目，后续调用方会重新发起 challenge，而不是加入正在中止的 POST。
    if (st.challengeFlight === entry) st.challengeFlight = null;
    try { entry.controller.abort(reason); } catch { /* ignore */ }
  });
}

// 选择一个可用镜像：按上次成功优先；跳过熔断冷却中的镜像；全部冷却时对冷却最早的做半开探测。
function orderedClmHosts(mirrors) {
  const now = Date.now();
  const base = mirrors.slice();
  if (clmLastGoodHost && base.includes(clmLastGoodHost)) {
    base.splice(base.indexOf(clmLastGoodHost), 1);
    base.unshift(clmLastGoodHost);
  }
  const healthy = [];
  const cooling = [];
  for (const host of base) {
    const st = getHostState(host);
    if (st.cooldownUntil > now) cooling.push({ host, until: st.cooldownUntil });
    else healthy.push(host);
  }
  if (healthy.length) return { hosts: healthy, allCooling: false };
  // 全部冷却：若最早冷却还有 >15s，仍允许 1 台半开探测以自愈（避免永久死锁），但其余直接跳过。
  cooling.sort((a, b) => a.until - b.until);
  return { hosts: cooling.length ? [cooling[0].host] : [], allCooling: true };
}

async function clmFetchOnHost(host, path, callerSignal) {
  let html = await clmRawRequest(host, path, { signal: callerSignal });
  if (html.includes('challenge-c')) {
    await clmPassGateSingleFlight(host, path, callerSignal);
    html = await clmRawRequest(host, path, { signal: callerSignal });
  }
  if (html.includes('challenge-c')) throw new Error('验证未通过');
  return html;
}

// Single-Flight 镜像探测：当多个并发请求同时到达且无已知健康主机时，共享一次探测。
async function clmFetch(path, mirrors, callerSignal) {
  if (callerSignal && callerSignal.aborted) throw abortErrorOf(callerSignal);
  const list = parseMirrors(mirrors);
  const { hosts } = orderedClmHosts(list);

  // 若已有已验证的健康 host 在首位，直接走它，失败再切备用镜像。
  if (hosts.length && clmLastGoodHost && hosts[0] === clmLastGoodHost) {
    try {
      const html = await clmFetchOnHost(hosts[0], path, callerSignal);
      recordHostSuccess(hosts[0]);
      return { host: hosts[0], html };
    } catch (error) {
      if (isAbortError(error) && callerSignal && callerSignal.aborted) throw error;
      recordHostFailure(hosts[0]);
      clmLastGoodHost = null;
    }
  }

  // 探测阶段使用按镜像列表隔离的 Single-Flight 条目：多个等待者共享一次探测；
  // 探测请求绑定该条目的 controller.signal，只有最后一个等待者取消时才中止探测。
  const flightKey = list.join(',');
  let probe = clmProbeFlights.get(flightKey);
  if (!probe) {
    const controller = new AbortController();
    probe = { controller, consumers: 0, settled: false, promise: null };
    probe.promise = (async () => {
      const { hosts: candidates } = orderedClmHosts(list);
      let lastError = null;
      for (const host of candidates) {
        if (controller.signal.aborted) throw abortErrorOf(controller.signal);
        try {
          const html = await clmFetchOnHost(host, path, controller.signal);
          recordHostSuccess(host);
          return { host, html, probePath: path };
        } catch (error) {
          // 取消 / deadline 导致的中止不记为该镜像失败，也不再尝试后续镜像。
          if (controller.signal.aborted) throw abortErrorOf(controller.signal);
          lastError = error;
          recordHostFailure(host);
        }
      }
      throw new Error('磁力猫镜像均不可用（已尝试 ' + candidates.join(', ') + '）：' + msgOf(lastError));
    })().then(
      (value) => {
        probe.settled = true;
        if (clmProbeFlights.get(flightKey) === probe) clmProbeFlights.delete(flightKey);
        return value;
      },
      (error) => {
        probe.settled = true;
        if (clmProbeFlights.get(flightKey) === probe) clmProbeFlights.delete(flightKey);
        throw error;
      },
    );
    // 所有等待者都取消后 probe 会以 AbortError 结束且无人等待；显式标记为已处理。
    probe.promise.catch(() => {});
    clmProbeFlights.set(flightKey, probe);
  }

  const probeResult = await attachSharedWaiter(probe, callerSignal, (reason) => {
    // 最后一个等待者取消：立刻摘除条目并中止共享探测，后续调用方会重新探测。
    if (clmProbeFlights.get(flightKey) === probe) clmProbeFlights.delete(flightKey);
    try { probe.controller.abort(reason); } catch { /* ignore */ }
  });
  if (probeResult.probePath === path) {
    return { host: probeResult.host, html: probeResult.html };
  }
  const html = await clmFetchOnHost(probeResult.host, path, callerSignal);
  recordHostSuccess(probeResult.host);
  return { host: probeResult.host, html };
}

async function mapLimit(items, limit, fn, signal) {
  const out = new Array(items.length);
  let cursor = 0;
  const worker = async () => {
    while (cursor < items.length) {
      // 调度层检查：已中止时不再发起后续条目（已发起的仍会各自响应同一 signal）。
      if (signal && signal.aborted) return;
      const index = cursor;
      cursor += 1;
      out[index] = await fn(items[index], index);
    }
  };
  const size = Math.max(1, Math.min(limit, items.length));
  await Promise.all(Array.from({ length: size }, () => worker()));
  return out;
}

function clmTotalOf(html) {
  const m = CLM_TOTAL_RE.exec(html);
  return m ? Number(m[1]) : null;
}

function clmMaxPageOf(html) {
  const hrefRe = /href="([^"]*?\/search\?[^"]*?)"/g;
  const pRe = /[?&](?:amp;)?p=(\d+)/g;
  let max = 0;
  let href = hrefRe.exec(html);
  while (href) {
    pRe.lastIndex = 0;
    let p = pRe.exec(href[1]);
    while (p) {
      const n = Number(p[1]);
      if (Number.isFinite(n) && n > max) max = n;
      p = pRe.exec(href[1]);
    }
    href = hrefRe.exec(html);
  }
  return max ? Math.min(CLM_MAX_PAGE, max) : null;
}

export function parseClmPage(html, host) {
  const results = [];
  const sourceHtml = String(html || '');
  const re = new RegExp(ITEM_RE.source, ITEM_RE.flags);
  let m = re.exec(sourceHtml);
  while (m) {
    try {
      const id = m[1];
      const title = textOf(m[2]);
      const rawInfo = m[3];
      const info = textOf(rawInfo);
      const infoHash = base32ToHex(id);
      const size = SIZE_RE.exec(info);
      const date = DATE_RE.exec(info);
      const format = FORMAT_RE.exec(info);
      const files = FILES_RE.exec(rawInfo);
      if (title) {
        results.push({
          id: 'clm:' + id,
          title,
          source: 'clm',
          provider: 'clm',
          sources: ['clm'],
          providers: ['clm'],
          type: guessType(title),
          size: size ? parseSize(size[1]) : null,
          createdAt: date ? date[1] + 'T00:00:00Z' : null,
          magnet: magnetOf(infoHash, title),
          torrent: null,
          href: 'https://' + host + '/information/' + id,
          publisher: '',
          seeders: null,
          leechers: null,
          infoHash,
          fileCount: files ? Number(files[1]) : null,
          format: format ? format[1] : null,
        });
      }
    } catch { /* skip malformed item */ }
    m = re.exec(sourceHtml);
  }
  return { items: results, total: clmTotalOf(sourceHtml), maxPage: clmMaxPageOf(sourceHtml) };
}

export async function searchClmWindow(q, mode = 'broad', offset = 0, limit = CLM_DEFAULT_LIMIT, sort = 'date', mirrors, signal) {
  const keyword = mode === 'broad' ? broadKeyword(q) : String(q || '').trim();
  if (!keyword) {
    return { items: [], total: null, maxPage: null, offset: 0, limit, page: 1, pages: 0, pageErrors: ['没有可用的搜索词'] };
  }
  const word = encodeURIComponent(Buffer.from(keyword, 'utf8').toString('base64'));
  const siteSort = CLM_SORT_MAP[sort] || 'time';
  const off = Math.max(0, Number(offset) || 0);
  const lim = Math.max(1, Math.min(CLM_MAX_LIMIT, Number(limit) || CLM_DEFAULT_LIMIT));
  let start = Math.floor(off / CLM_PAGE_SIZE) + 1;
  let end = Math.floor((off + lim - 1) / CLM_PAGE_SIZE) + 1;
  start = Math.max(1, Math.min(CLM_MAX_PAGE, start));
  end = Math.max(start, Math.min(CLM_MAX_PAGE, end));
  if (end - start + 1 > CLM_MAX_PAGES_PER_REQUEST) {
    end = start + CLM_MAX_PAGES_PER_REQUEST - 1;
  }

  const urlOf = (p) => '/search?word=' + word + '&sort=' + siteSort + '&p=' + p;
  const head = await clmFetch(urlOf(start), mirrors, signal);
  const first = parseClmPage(head.html, head.host);

  let last = end;
  if (first.maxPage) last = Math.min(last, first.maxPage);
  const wanted = [];
  for (let p = start + 1; p <= last; p += 1) wanted.push(p);

  const pageErrors = [];
  const chunks = [first.items];
  if (wanted.length) {
    const got = await mapLimit(wanted, CLM_PARALLEL, async (p) => {
      if (signal && signal.aborted) return { p, error: makeAbortError() };
      try {
        const res = await clmFetch(urlOf(p), mirrors, signal);
        return { p, items: parseClmPage(res.html, res.host).items };
      } catch (error) {
        return { p, error };
      }
    });
    for (const entry of got) {
      if (entry.error) {
        if (isAbortError(entry.error) && signal && signal.aborted) throw entry.error;
        pageErrors.push('第 ' + entry.p + ' 页获取失败：' + msgOf(entry.error));
      } else {
        chunks.push(entry.items);
      }
    }
  }

  const items = [];
  for (const chunk of chunks) items.push(...chunk);
  const skip = Math.max(0, off - (start - 1) * CLM_PAGE_SIZE);
  return {
    items: items.slice(skip, skip + lim),
    total: first.total,
    maxPage: first.maxPage,
    offset: off,
    limit: lim,
    page: start,
    pages: end - start + 1,
    pageErrors,
  };
}

// 旧接口兼容：page/pages（1 基站点页，12 条/页）换算成 offset/limit 再取窗口。
export async function searchClm(q, mode = 'broad', page = 1, pages = 1, mirrors, signal) {
  const start = Math.max(1, Math.min(CLM_MAX_PAGE, Number(page) || 1));
  const count = Math.max(1, Math.min(CLM_MAX_PAGES_PER_REQUEST, Number(pages) || 1));
  return searchClmWindow(q, mode, (start - 1) * CLM_PAGE_SIZE, count * CLM_PAGE_SIZE, 'date', mirrors, signal);
}

// ---------------------------------------------------------------------------
// Source 7: Knaben (JSON POST API, aggregates TPB / 1337x / Nyaa with seeders)
// ---------------------------------------------------------------------------

export function parseKnabenJson(data) {
  const hits = (data && Array.isArray(data.hits)) ? data.hits : [];
  const out = [];
  for (const r of hits) {
    if (!r || typeof r !== 'object') continue;
    // 标题 / description 兜底来自上游 XML 转义文本（如 R&amp;H）：先解码一次，再用于 id、
    // 类型判断和磁力 fallback 的 dn。textOf 内部已解码，不能重复解码。
    const rawTitle = String(r.title || '').trim();
    const title = rawTitle ? normalizeTitle(decodeXmlEntities(rawTitle)) : textOf(r.description);
    if (!title) continue;
    const magnetRaw = safeMagnet(r.magnetUrl);
    const hash = normalizeInfoHash(r.hash) || infoHashOf(magnetRaw);
    const magnet = magnetRaw || magnetOf(hash, title);
    // provider 来源：非空 cachedOrigin 优先，缺失/空白时回退非空 origin；归一化后仍为空 → knaben。
    // publisher 保持插件既有语义：仅使用原始 cachedOrigin（不回退 origin）。
    const originRaw = String(r.cachedOrigin || '').trim() || String(r.origin || '').trim();
    const provider = normalizeKnabenProvider(originRaw);
    out.push({
      id: 'knaben:' + String(r.id || hash || title),
      title,
      source: 'knaben',
      provider,
      sources: ['knaben'],
      providers: provider ? [provider] : [],
      type: mapKnabenCategory(r.category, title),
      size: parseSize(r.bytes),
      createdAt: isoFromDate(r.date),
      magnet,
      torrent: safeHref(r.link),
      href: safeHref(r.details),
      publisher: String(r.cachedOrigin || '').trim(),
      seeders: peerInt(r.liveSeeders ?? r.seeders),
      leechers: peerInt(r.livePeers ?? r.peers),
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchKnaben(q, signal) {
  const payload = JSON.stringify({
    query: String(q || '').trim(),
    size: 50,
    order_by: 'seeders',
    order_direction: 'desc',
  });
  const { response, text } = await fetchText(KNABEN_API, {
    method: 'POST',
    body: payload,
    signal,
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/json',
    },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  return parseKnabenJson(data);
}

// ---------------------------------------------------------------------------
// Source 8: 末日动漫 (share.acgnx.se RSS)
// ---------------------------------------------------------------------------

const ACGNX_SIZE_RE = /\|\s*([\d.,]+\s*[KMGTP]i?B)\s*\|/i;

export function parseAcgnxRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('末日动漫返回异常 HTML（可能被拦截）');
    throw new Error('末日动漫返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const author = decodeXmlEntities(xmlTag(block, 'author')).trim();
        const cat = decodeXmlEntities(xmlTag(block, 'category')).trim();
        const desc = decodeXmlEntities(xmlTag(block, 'description'));
        const encUrlM = /<enclosure\b[^>]*\burl="([^"]+)"/i.exec(block);
        const encLenM = /<enclosure\b[^>]*\blength="(\d+)"/i.exec(block);
        const encUrl = encUrlM ? decodeXmlEntities(encUrlM[1]).trim() : '';
        const magnet = safeMagnet(encUrl);
        const torrent = magnet ? null : safeHref(encUrl);
        const hash = infoHashOf(magnet || encUrl);
        const sizeM = ACGNX_SIZE_RE.exec(desc);
        const encBytes = encLenM ? Number.parseInt(encLenM[1], 10) : 0;
        const size = sizeM ? parseSize(sizeM[1]) : (Number.isFinite(encBytes) && encBytes > 1024 ? encBytes : null);
        const idPart = (href && href.split('/').pop()) || hash || title;
        out.push({
          id: 'acgnx:' + idPart,
          title,
          source: 'acgnx',
          provider: 'acgnx',
          sources: ['acgnx'],
          providers: ['acgnx'],
          type: mapDmhyCategory(cat, title),
          size,
          createdAt: isoFromDate(pubDate),
          magnet: magnet || magnetOf(hash, title),
          torrent,
          href,
          publisher: author,
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format: null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchAcgnx(q, signal) {
  const clean = String(q || '').trim().replace(/\s+/g, ' ');
  const url = ACGNX_RSS + encodeURIComponent(clean);
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseAcgnxRss(text);
}

// ---------------------------------------------------------------------------
// Source 9: TorrentsCSV (open DHT JSON API, with seeders / leechers)
// ---------------------------------------------------------------------------

export function parseTorrentsCsvJson(data) {
  const list = (data && Array.isArray(data.torrents)) ? data.torrents : [];
  const out = [];
  for (const r of list) {
    if (!r || typeof r !== 'object') continue;
    const title = normalizeTitle(r.name);
    if (!title) continue;
    const hash = normalizeInfoHash(r.infohash);
    if (!hash) continue;
    out.push({
      id: 'torrents_csv:' + hash,
      title,
      source: 'torrents_csv',
      provider: 'torrents_csv',
      sources: ['torrents_csv'],
      providers: ['torrents_csv'],
      type: guessType(title),
      size: parseSize(r.size_bytes),
      createdAt: isoFromUnix(r.created_unix),
      magnet: magnetOf(hash, title),
      torrent: null,
      href: null,
      publisher: '',
      seeders: peerInt(r.seeders),
      leechers: peerInt(r.leechers),
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchTorrentsCsv(q, signal) {
  const url = TORRENTS_CSV_API + encodeURIComponent(String(q || '').trim());
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/json' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  return parseTorrentsCsvJson(data);
}

// ---------------------------------------------------------------------------
// Source 10: YTS Movies (JSON API with fallback mirror, expands per-quality torrents)
// ---------------------------------------------------------------------------

export function parseYtsJson(data) {
  const movies = (data && data.data && Array.isArray(data.data.movies)) ? data.data.movies : [];
  const out = [];
  for (const movie of movies) {
    if (!movie || typeof movie !== 'object') continue;
    const baseTitle = normalizeTitle(movie.title_long || movie.title);
    if (!baseTitle) continue;
    const genres = Array.isArray(movie.genres) ? movie.genres : [];
    const itemType = genres.some((g) => /animation|anime/i.test(String(g))) ? '动画' : '电影';
    const href = safeHref(movie.url);
    const torrents = Array.isArray(movie.torrents) ? movie.torrents : [];
    for (const t of torrents) {
      if (!t || typeof t !== 'object') continue;
      const hash = normalizeInfoHash(t.hash);
      if (!hash) continue;
      const tag = (t.quality || '') + (t.type ? ' ' + t.type : '');
      const title = tag.trim() ? baseTitle + ' [' + tag.trim() + ']' : baseTitle;
      out.push({
        id: 'yts:' + String(movie.id || '') + ':' + hash,
        title,
        source: 'yts',
        provider: 'yts',
        sources: ['yts'],
        providers: ['yts'],
        type: itemType,
        size: parseSize(t.size_bytes),
        createdAt: isoFromUnix(t.date_uploaded_unix),
        magnet: magnetOf(hash, title),
        torrent: safeHref(t.url),
        href,
        publisher: 'YTS',
        seeders: peerInt(t.seeds),
        leechers: peerInt(t.peers),
        infoHash: hash,
        fileCount: null,
        format: null,
      });
    }
  }
  return out;
}

export async function searchYts(q, signal) {
  const qs = '?query_term=' + encodeURIComponent(String(q || '').trim()) + '&limit=20';
  return raceMirrors(
    YTS_APIS,
    async (base, mirrorSignal) => {
      const { response, text } = await fetchText(base + qs, {
        signal: mirrorSignal,
        headers: { Accept: 'application/json' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      let data;
      try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
      return parseYtsJson(data);
    },
    signal,
    'YTS 不可用',
  );
}

// ---------------------------------------------------------------------------
// Source 11: BT4G (RSS, magnet + size/format/hash in description)
// ---------------------------------------------------------------------------

export function parseBt4gRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('BT4G 返回异常 HTML（可能被拦截）');
    throw new Error('BT4G 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const linkRaw = decodeXmlEntities(xmlTag(block, 'link')).trim();
        const magnetRaw = safeMagnet(linkRaw);
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'guid')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const descRaw = xmlTag(block, 'description').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1');
        const parts = descRaw.split(/<br\s*\/?>/i).map((p) => textOf(p)).filter(Boolean);
        let size = null;
        let format = null;
        let descHash = null;
        for (let i = 0; i < parts.length; i += 1) {
          const part = parts[i];
          const h = normalizeInfoHash(part);
          if (h && !descHash) {
            descHash = h;
            continue;
          }
          if (size == null && /^[\d.,]+\s*[KMGTP]?i?B$/i.test(part)) {
            size = parseSize(part);
            continue;
          }
          if (i > 0 && !format && part.toLowerCase() !== title.toLowerCase()) {
            format = part;
          }
        }
        const hash = infoHashOf(magnetRaw) || descHash;
        const magnet = magnetRaw || magnetOf(hash, title);
        const idPart = hash || (href && href.split('/').pop()) || title;
        out.push({
          id: 'bt4g:' + idPart,
          title,
          source: 'bt4g',
          provider: 'bt4g',
          sources: ['bt4g'],
          providers: ['bt4g'],
          type: guessType(title),
          size,
          createdAt: isoFromDate(pubDate),
          magnet,
          torrent: null,
          href,
          publisher: '',
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchBt4g(q, signal) {
  const url = BT4G_RSS + encodeURIComponent(String(q || '').trim());
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseBt4gRss(text);
}

// ---------------------------------------------------------------------------
// Source 12: SolidTorrents (JSON API with fallback mirror, with seeders)
// ---------------------------------------------------------------------------

// SolidTorrents 真实数字类别（2026-12 用 /api/v1/search?category=all 实测）：
// 1=General/Other（混合内容）、2=Movies、3=TV、4=Anime、5=Software/Apps、
// 6=Games、7=Music、9=Books/Documents、10=Adult/XXX；8 未确认，按未知处理。
// 旧映射（1 Video / 2 Audio / 3 Document / 4 Image / 5 Application / 6 Archive）
// 与真实类别错位，会让电影变音乐、电视变文档，已废弃。
const SOLID_CAT_MAP = {
  2: 'Video',        // Movies
  3: 'Video',        // TV
  4: 'Video',        // Anime
  5: 'Application',  // Software / Apps
  6: 'Application',  // Games
  7: 'Audio',        // Music
  9: 'Document',     // Books / Documents
};

// 阶段37：HTML 搜索页的类别文本（真实样例 Other/Audio、Music/Lossless、AudioBook/Fiction、
// Movies/BluRay、Ebook/Course/Ebook 等）→ 现有 Solid 数字类别语义。
// 规则：取第一个 / 之前的顶层类别为准；Other→1、Movies→2、TV→3、Anime→4、Softwares→5、
// Games→6、Music/AudioBook→7、Ebook/Course→9、XXX→10。AudioBook 统一按 7（与现有 7=Music/Audio
// 的 Solid JSON 语义一致，不启用未确认的 8），插件 / 桌面同一份决策。
const SOLID_CATEGORY_TEXT_MAP = {
  other: 1, general: 1,
  movies: 2, movie: 2, films: 2, film: 2,
  tv: 3, television: 3, series: 3,
  anime: 4, animation: 4,
  softwares: 5, software: 5, apps: 5, app: 5, application: 5, applications: 5,
  games: 6, game: 6, gaming: 6,
  music: 7, audiobook: 7, audiobooks: 7, 'audio book': 7, 'audio books': 7,
  ebook: 9, ebooks: 9, 'e-book': 9, 'e-books': 9, book: 9, books: 9,
  course: 9, courses: 9, document: 9, documents: 9,
  xxx: 10, adult: 10, porn: 10,
};

export function solidCategoryNumberFromText(cat) {
  const raw = String(cat == null ? '' : cat).trim();
  if (!raw) return null;
  const numeric = solidCategoryNumber(raw);
  if (numeric !== null) return numeric;
  const lower = raw.toLowerCase();
  const top = lower.split(/[\/|>]/)[0].trim();
  if (Object.prototype.hasOwnProperty.call(SOLID_CATEGORY_TEXT_MAP, top)) {
    return SOLID_CATEGORY_TEXT_MAP[top];
  }
  // 顶层标签未知（如 "HD Movies"）时再按完整文本里的明确类别词兜底；不把裸 "Audio" 当 Music，
  // 因此 "Other/Audio" 仍由顶层 Other 判为 1。
  if (/(?:^|[^a-z])(?:movies?|films?)(?![a-z])/.test(lower)) return 2;
  if (/(?:^|[^a-z])(?:tv|television|series)(?![a-z])/.test(lower)) return 3;
  if (/(?:^|[^a-z])(?:anime|animation)(?![a-z])/.test(lower)) return 4;
  if (/(?:^|[^a-z])(?:softwares?|applications?|apps?)(?![a-z])/.test(lower)) return 5;
  if (/(?:^|[^a-z])(?:games?|gaming)(?![a-z])/.test(lower)) return 6;
  if (/(?:^|[^a-z])(?:music|audiobooks?)(?![a-z])/.test(lower)) return 7;
  if (/(?:^|[^a-z])(?:ebooks?|e-books?|books?|courses?|documents?)(?![a-z])/.test(lower)) return 9;
  if (/(?:^|[^a-z])(?:xxx|adult|porn)(?![a-z])/.test(lower)) return 10;
  return null;
}

function solidCategoryNumber(cat) {
  if (typeof cat === 'number') return Number.isFinite(cat) ? cat : null;
  if (typeof cat === 'string') {
    const s = cat.trim();
    if (!s) return null;
    const n = Number(s);
    return Number.isFinite(n) ? n : null;
  }
  return null;
}

// format（文件类型提示）：数字类别按真实映射；只有非数字字符串类别（例如 "Video"）
// 才原样回退。未知数字（8 等）、缺失与其它类型一律 null，不再乱标 Image / Archive / Audio。
function solidFormatFromCategory(cat) {
  const n = solidCategoryNumber(cat);
  if (n !== null) return SOLID_CAT_MAP[n] || null;
  if (typeof cat === 'string' && cat.trim()) return cat.trim();
  return null;
}

// content type：4 动画、7 音乐、6 游戏；2 标题含动画强特征则动画否则电影；
// 3 标题含动画强特征则动画否则剧集；5（Software/Apps）固定「其他」，不调用 guessType，
// 避免 Windows ISO / PC 游戏安装包等软件标题被误分到电影 / 游戏（format 仍为 Application）；
// 1/8/9/10/缺失/其它类别沿用标题启发式（1 General 里的 Ubuntu ISO 也因 .iso 不再单独算视频而归「其他」）。
export function solidTypeFromCategory(cat, title) {
  const n = solidCategoryNumber(cat);
  if (n === 4) return '动画';
  if (n === 7) return '音乐';
  if (n === 6) return '游戏';
  if (n === 5) return '其他';
  if (n === 2) return hasAnimeTitleFeature(title) ? '动画' : '电影';
  if (n === 3) return hasAnimeTitleFeature(title) ? '动画' : '剧集';
  return guessType(title);
}

// 阶段37：HTML 搜索页（SolidTorrents / BitSearch 共用同一套卡片结构）。
// 真实卡片字段：h3 a[href="/torrent/<listingId>"][data-listed-torrent] 标题；
// 首个 .torrent-result-meta 内的 <span> 依次为类别 / 大小 / MM/DD/YYYY 日期；
// data-swarm-field="seeders|leechers"；/download/torrent/<hash> 下载链接；
// HTML 实体编码的原始 magnet（含 tr tracker 参数）。

function absoluteHttpUrl(href, base) {
  const raw = String(href == null ? '' : href).trim();
  if (!raw) return null;
  try {
    const baseUrl = new URL(base || 'https://solidtorrents.eu');
    const parsed = new URL(raw, baseUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
    // 阶段38：详情 / 种子链接只允许与实际成功页面同 host（含端口）的相对或绝对 URL；
    // 外域绝对 URL（https://evil.example/...）、协议相对外域（//evil.example/...）一律丢弃。
    if (parsed.hostname.toLowerCase() !== baseUrl.hostname.toLowerCase()) return null;
    if (parsed.port !== baseUrl.port) return null;
    return parsed.href;
  } catch {
    return null;
  }
}

// MM/DD/YYYY → UTC ISO（例：12/3/2018 → 2018-12-03T00:00:00.000Z）；非法日历日期返回 null。
function isoFromUsDate(text) {
  const m = /^\s*(\d{1,2})\/(\d{1,2})\/(\d{4})\s*$/.exec(String(text == null ? '' : text));
  if (!m) return null;
  const month = Number(m[1]);
  const day = Number(m[2]);
  const year = Number(m[3]);
  if (month < 1 || month > 12 || day < 1 || day > 31) return null;
  const d = new Date(Date.UTC(year, month - 1, day));
  if (d.getUTCFullYear() !== year || d.getUTCMonth() !== month - 1 || d.getUTCDate() !== day) return null;
  return d.toISOString();
}

function parseSolidStyleCard(block, { source, baseUrl, defaultBase }) {
  const h3 = /<h3\b[^>]*>([\s\S]*?)<\/h3>/i.exec(block);
  const anchor = h3 ? /<a\b([^>]*)>([\s\S]*?)<\/a>/i.exec(h3[1]) : null;
  if (!anchor) return null;
  const attrs = anchor[1];
  const hrefMatch = /\bhref="([^"]*)"/i.exec(attrs);
  if (!hrefMatch) return null;
  const title = textOf(anchor[2]);
  if (!title) return null;
  const listingMatch = /\bdata-listed-torrent="([^"]*)"/i.exec(attrs);
  const listingId = listingMatch ? decodeXmlEntities(listingMatch[1]).trim() : '';
  const base = baseUrl || defaultBase;
  const detailHref = absoluteHttpUrl(decodeXmlEntities(hrefMatch[1]), base);

  // 原始 magnet 是 HTML 实体编码的 href；先反转义，保留全部 tracker 参数（不重建）。
  const magnetMatch = /\bhref="(magnet:[^"]*)"/i.exec(block);
  const magnetCandidate = magnetMatch ? safeMagnet(decodeXmlEntities(magnetMatch[1]).trim()) : null;
  const magnetHash = magnetCandidate ? infoHashOf(magnetCandidate) : null;

  // 下载链接 /download/torrent/<HASH>?title=... 是 hash 的第二来源。
  const dlMatch = /\bhref="(\/download\/torrent\/[^"]*)"/i.exec(block);
  const downloadHref = dlMatch ? decodeXmlEntities(dlMatch[1]).trim() : '';
  let downloadHash = null;
  if (downloadHref) {
    const hm = /\/download\/torrent\/([0-9a-fA-F]{40}|[a-zA-Z2-7]{32})/.exec(downloadHref);
    if (hm) downloadHash = normalizeInfoHash(hm[1]);
  }
  const hash = magnetHash || downloadHash;
  if (!hash) return null;
  const torrent = downloadHref ? absoluteHttpUrl(downloadHref, base) : null;

  // 首个 meta 块的文本：类别 / 大小 / 日期（顺序固定，按形状定位大小与日期更稳）。
  const meta = /<div\b[^>]*class="[^"]*torrent-result-meta[^"]*"[^>]*>([\s\S]*?)<\/div>/i.exec(block);
  const metaTexts = meta
    ? [...meta[1].matchAll(/<span(?:\s[^>]*)?>([\s\S]*?)<\/span>/gi)].map((m) => textOf(m[1]))
    : [];
  const categoryText = metaTexts.length ? metaTexts[0] : '';
  const sizeText = metaTexts.find((t) => parseSize(t) !== null && /\d[\d.,]*\s*(?:[KMGTP]i?)?B(?![a-z])/i.test(t)) || '';
  const dateText = metaTexts.find((t) => isoFromUsDate(t) !== null) || '';
  const category = solidCategoryNumberFromText(categoryText);

  const seedersMatch = /<span\b[^>]*\bdata-swarm-field="seeders"[^>]*>([\s\S]*?)<\/span>/i.exec(block);
  const leechersMatch = /<span\b[^>]*\bdata-swarm-field="leechers"[^>]*>([\s\S]*?)<\/span>/i.exec(block);

  return {
    id: source + ':' + (listingId || hash),
    title,
    source,
    provider: source,
    sources: [source],
    providers: [source],
    type: solidTypeFromCategory(category, title),
    size: parseSize(sizeText),
    createdAt: isoFromUsDate(dateText),
    // 原始 magnet 的 hash 无效时，才用下载链接的 hash 重建含 dn 的 magnet。
    magnet: magnetHash ? magnetCandidate : magnetOf(hash, title),
    torrent,
    href: detailHref,
    publisher: '',
    seeders: seedersMatch ? peerInt(textOf(seedersMatch[1])) : null,
    leechers: leechersMatch ? peerInt(textOf(leechersMatch[1])) : null,
    infoHash: hash,
    fileCount: null,
    format: solidFormatFromCategory(category),
  };
}

function parseSolidStyleListingHtml(html, { source, baseUrl, defaultBase, label }) {
  const raw = String(html == null ? '' : html);
  if (!raw.trim()) throw new Error(label + ' 返回空响应');
  const starts = [];
  const cardRe = /<div\b[^>]*class="[^"]*\btorrent-result-card\b[^"]*"[^>]*>/gi;
  let m;
  while ((m = cardRe.exec(raw)) !== null) starts.push(m.index);
  if (!starts.length) {
    // 真实 0 结果页：空 .torrent-results 容器 + "Found 0 results" / 可见 "No results found"。
    const hasContainer = /class="[^"]*\btorrent-results\b[^"]*"/i.test(raw);
    const countMatch = /Found\s*(?:<[^>]+>\s*)*([0-9,]+)\s*(?:<\/[^>]+>\s*)*results/i.exec(raw);
    const count = countMatch ? Number(countMatch[1].replace(/,/g, '')) : null;
    const noResults = /<h3\b[^>]*>\s*No results found\s*<\/h3>/i.test(raw);
    if (hasContainer && ((count !== null && count === 0) || noResults)) return [];
    throw new Error(label + ' 页面结构异常（可能被验证页或拦截页替换）');
  }
  const out = [];
  const seen = new Set();
  for (let i = 0; i < starts.length; i += 1) {
    const block = raw.slice(starts[i], i + 1 < starts.length ? starts[i + 1] : raw.length);
    const item = parseSolidStyleCard(block, { source, baseUrl, defaultBase });
    if (!item) continue;
    if (seen.has(item.infoHash)) continue;
    seen.add(item.infoHash);
    out.push(item);
  }
  if (!out.length) throw new Error(label + ' 页面结构异常（结果卡片无法解析）');
  return out;
}

export function parseSolidTorrentsHtml(html, baseUrl = 'https://solidtorrents.eu') {
  return parseSolidStyleListingHtml(html, {
    source: 'solidtorrents',
    baseUrl,
    defaultBase: 'https://solidtorrents.eu',
    label: 'SolidTorrents',
  });
}

export function parseSolidTorrentsJson(data) {
  const list = (data && Array.isArray(data.results)) ? data.results : [];
  const out = [];
  for (const r of list) {
    if (!r || typeof r !== 'object') continue;
    const title = normalizeTitle(r.title);
    if (!title) continue;
    const hash = normalizeInfoHash(r.infohash || r.infoHash);
    if (!hash) continue;
    const format = solidFormatFromCategory(r.category);
    const itemType = solidTypeFromCategory(r.category, title);
    const createdAt = isoFromDate(r.createdAt || r.updatedAt);
    out.push({
      id: 'solidtorrents:' + String(r._id || hash),
      title,
      source: 'solidtorrents',
      provider: 'solidtorrents',
      sources: ['solidtorrents'],
      providers: ['solidtorrents'],
      type: itemType,
      size: parseSize(r.size),
      createdAt,
      magnet: safeMagnet(r.magnet) || magnetOf(hash, title),
      torrent: null,
      href: r._id ? 'https://solidtorrents.eu/torrents/' + encodeURIComponent(String(r._id)) : null,
      publisher: '',
      seeders: peerInt(r.seeders),
      leechers: peerInt(r.leechers),
      infoHash: hash,
      fileCount: null,
      format,
    });
  }
  return out;
}

export async function searchSolidTorrents(q, signal) {
  const rawQ = String(q || '').trim();
  const qs = '?q=' + encodeURIComponent(rawQ) + '&category=all&sort=seeders';
  const finish = (items) => dedupeByInfoHash(rawQ ? filterTpbRelevant(items, rawQ) : items);
  const searchHtml = async () => {
    const items = await raceMirrors(
      SOLIDTORRENTS_HTML,
      async (base, mirrorSignal) => {
        const url = base + '?q=' + encodeURIComponent(rawQ) + '&sortBy=seeders&order=desc&page=1';
        const { response, text } = await fetchText(url, {
          timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
          signal: mirrorSignal,
          headers: { Accept: 'text/html,application/xhtml+xml' },
        });
        if (!response.ok) throw new Error('HTTP ' + response.status);
        // 用实际成功页面的 URL 解析相对链接（镜像重定向时域名以成功页为准）。
        return parseSolidTorrentsHtml(text, response.url || url);
      },
      signal,
      'SolidTorrents HTML 回退不可用',
    );
    return finish(items);
  };
  if (sharedQuotaActive()) return searchHtml();
  let quotaInThisCall = false;
  try {
    const items = await raceMirrors(
      SOLIDTORRENTS_APIS,
      async (base, mirrorSignal) => {
        const { response, text } = await fetchText(base + qs, {
          timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
          signal: mirrorSignal,
          headers: { Accept: 'application/json' },
        });
        if (noteFreeTierResponse(response, text)) {
          quotaInThisCall = true;
          throw new Error('SolidTorrents API 免费额度已用尽（429）');
        }
        if (!response.ok) throw new Error('HTTP ' + response.status);
        let data;
        try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
        return parseSolidTorrentsJson(data);
      },
      signal,
      'SolidTorrents 不可用',
    );
    return finish(items);
  } catch (error) {
    if ((signal && signal.aborted) || isAbortError(error)) throw error;
    // 只有本轮/此前已确认为 free-tier 额度耗尽才回退；HTTP 5xx、普通 429、解析错误原样抛出。
    if (quotaInThisCall || sharedQuotaActive()) return searchHtml();
    throw error;
  }
}

// ---------------------------------------------------------------------------
// Source 13: 萌番组 (bangumi.moe JSON POST API, with seeders)
// ---------------------------------------------------------------------------

export function parseBangumiMoeJson(data) {
  const list = (data && Array.isArray(data.torrents)) ? data.torrents : [];
  const out = [];
  for (const r of list) {
    if (!r || typeof r !== 'object') continue;
    const title = normalizeTitle(r.title);
    if (!title) continue;
    const magnetRaw = safeMagnet(r.magnet);
    const hash = normalizeInfoHash(r.infoHash) || infoHashOf(magnetRaw);
    const magnet = magnetRaw || magnetOf(hash, title);
    const publisher = String((r.team && r.team.name) || (r.uploader && r.uploader.username) || '').trim();
    out.push({
      id: 'bangumi_moe:' + String(r._id || hash || title),
      title,
      source: 'bangumi_moe',
      provider: 'bangumi_moe',
      sources: ['bangumi_moe'],
      providers: ['bangumi_moe'],
      type: animeSourceType(title),
      size: parseSize(r.size),
      createdAt: isoFromDate(r.publish_time),
      magnet,
      torrent: r._id ? 'https://bangumi.moe/download/torrent/' + encodeURIComponent(String(r._id)) + '/' + encodeURIComponent(wellFormedText(title)) + '.torrent' : null,
      href: r._id ? 'https://bangumi.moe/torrent/' + encodeURIComponent(String(r._id)) : null,
      publisher,
      seeders: peerInt(r.seeders),
      leechers: peerInt(r.leechers),
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchBangumiMoe(q, signal) {
  const payload = JSON.stringify({ query: String(q || '').trim(), p: 1 });
  const { response, text } = await fetchText(BANGUMI_MOE_API, {
    method: 'POST',
    body: payload,
    signal,
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/json',
    },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  let data;
  try { data = JSON.parse(text); } catch { throw new Error('解析 JSON 失败'); }
  return parseBangumiMoeJson(data);
}

// ---------------------------------------------------------------------------
// Source 14: 蜜柑计划 (mikanani.me / mikanime.tv RSS)
// ---------------------------------------------------------------------------

export function parseMikanRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('蜜柑计划返回异常 HTML（可能被拦截）');
    throw new Error('蜜柑计划返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const contentLen = decodeXmlEntities(xmlTag(block, 'contentLength')).trim();
        const encUrlM = /<enclosure\b[^>]*\burl="([^"]+)"/i.exec(block);
        const encLenM = /<enclosure\b[^>]*\blength="(\d+)"/i.exec(block);
        const encUrl = encUrlM ? decodeXmlEntities(encUrlM[1]).trim() : '';
        const torrent = safeHref(encUrl);
        const hashM = /\b([0-9a-fA-F]{40})\b/.exec(encUrl) || /\b([0-9a-fA-F]{40})\b/.exec(href || '');
        const hash = hashM ? normalizeInfoHash(hashM[1]) : null;
        const encBytes = encLenM ? Number.parseInt(encLenM[1], 10) : 0;
        const size = parseSize(contentLen) ?? (Number.isFinite(encBytes) && encBytes > 1024 ? encBytes : null);
        const idPart = hash || (href && href.split('/').pop()) || title;
        out.push({
          id: 'mikan:' + idPart,
          title,
      source: 'mikan',
      provider: 'mikan',
      sources: ['mikan'],
      providers: ['mikan'],
      type: animeSourceType(title),
          size,
          createdAt: isoFromDate(pubDate),
          magnet: magnetOf(hash, title),
          torrent,
          href,
          publisher: '',
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format: null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchMikan(q, signal) {
  const encoded = encodeURIComponent(String(q || '').trim());
  return raceMirrors(
    MIKAN_RSS_URLS,
    async (base, mirrorSignal) => {
      const { response, text } = await fetchText(base + encoded, {
        timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
        signal: mirrorSignal,
        headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return parseMikanRss(text);
    },
    signal,
    '蜜柑计划不可用',
  );
}

// ---------------------------------------------------------------------------
// Source 15: TokyoTosho (RSS, magnet + size + submitter in description)
// ---------------------------------------------------------------------------

export function parseTokyoToshoRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('TokyoTosho 返回异常 HTML（可能被拦截）');
    throw new Error('TokyoTosho 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const cat = decodeXmlEntities(xmlTag(block, 'category')).trim();
        const torrent = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'guid')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const desc = decodeXmlEntities(xmlTag(block, 'description'));
        const magM = /(magnet:\?[^"'\s<>]+)/i.exec(desc);
        const magnetRaw = magM ? safeMagnet(decodeXmlEntities(magM[1])) : null;
        const hash = infoHashOf(magnetRaw);
        const sizeM = /Size:\s*([\d.,]+\s*[KMGTP]i?B)/i.exec(desc);
        const subM = /Submitter:\s*([^<\n|]+)/i.exec(desc);
        const publisher = subM ? subM[1].trim() : '';
        const idPart = hash || (href && href.split('=').pop()) || title;
        out.push({
          id: 'tokyotosho:' + idPart,
          title,
          source: 'tokyotosho',
          provider: 'tokyotosho',
          sources: ['tokyotosho'],
          providers: ['tokyotosho'],
          type: mapKnabenCategory(cat, title),
          size: sizeM ? parseSize(sizeM[1]) : null,
          createdAt: isoFromDate(pubDate),
          magnet: magnetRaw || magnetOf(hash, title),
          torrent,
          href,
          publisher,
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format: cat || null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchTokyoTosho(q, signal) {
  const term = encodeURIComponent(String(q || '').trim());
  return raceMirrors(
    TOKYOTOSHO_RSS_URLS,
    async (base, mirrorSignal) => {
      const { response, text } = await fetchText(base + term, {
        timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
        signal: mirrorSignal,
        headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return parseTokyoToshoRss(text);
    },
    signal,
    'TokyoTosho 不可用',
  );
}

// ---------------------------------------------------------------------------
// Source 16: LimeTorrents (RSS, with seeders / leechers & 40-char hash)
// ---------------------------------------------------------------------------

export function parseLimeTorrentsRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('LimeTorrents 返回异常 HTML（可能被拦截）');
    throw new Error('LimeTorrents 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const cat = decodeXmlEntities(xmlTag(block, 'category')).trim();
        const href = safeHref(decodeXmlEntities(xmlTag(block, 'link')));
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const sizeText = decodeXmlEntities(xmlTag(block, 'size')).trim();
        const desc = decodeXmlEntities(xmlTag(block, 'description'));
        const seedsM = /Seeds:\s*(\d+)/i.exec(desc);
        const leechM = /Leechers\s*:?\s*(\d+)/i.exec(desc);
        const encUrlM = /<enclosure\b[^>]*\burl="([^"]+)"/i.exec(block);
        const encUrl = encUrlM ? decodeXmlEntities(encUrlM[1]).trim() : '';
        const hashM = /\b([0-9a-fA-F]{40})\b/.exec(encUrl);
        const hash = hashM ? normalizeInfoHash(hashM[1]) : null;
        const idPart = hash || (href && href.split('/').pop()) || title;
        out.push({
          id: 'limetorrents:' + idPart,
          title,
          source: 'limetorrents',
          provider: 'limetorrents',
          sources: ['limetorrents'],
          providers: ['limetorrents'],
          type: mapKnabenCategory(cat, title),
          size: parseSize(sizeText),
          createdAt: isoFromDate(pubDate),
          magnet: magnetOf(hash, title),
          torrent: safeHref(encUrl),
          href,
          publisher: '',
          seeders: seedsM ? peerInt(seedsM[1]) : null,
          leechers: leechM ? peerInt(leechM[1]) : null,
          infoHash: hash,
          fileCount: null,
          format: cat || null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchLimeTorrents(q, signal) {
  const rawQ = String(q || '').trim();
  const url = LIMETORRENTS_RSS + encodeURIComponent(rawQ) + '/';
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  const items = parseLimeTorrentsRss(text);
  return rawQ ? filterTpbRelevant(items, rawQ) : items;
}

// ---------------------------------------------------------------------------
// Source 17: TorrentDownloads (RSS, with info_hash / seeders / leechers)
// ---------------------------------------------------------------------------

export function parseTorrentDownloadsRss(xml) {
  const raw = String(xml || '');
  if (!/<rss[\s>]/i.test(raw) && !/<item[\s>]/i.test(raw)) {
    if (/<html[\s>]/i.test(raw)) throw new Error('TorrentDownloads 返回异常 HTML（可能被拦截）');
    throw new Error('TorrentDownloads 返回非 RSS 内容');
  }
  const out = [];
  const itemRe = /<item[\s>][\s\S]*?<\/item>/gi;
  let m = itemRe.exec(raw);
  while (m) {
    try {
      const block = m[0];
      const title = normalizeTitle(decodeXmlEntities(xmlTag(block, 'title')));
      if (title) {
        const hash = normalizeInfoHash(decodeXmlEntities(xmlTag(block, 'info_hash')));
        const cat = decodeXmlEntities(xmlTag(block, 'category')).trim();
        let linkRaw = decodeXmlEntities(xmlTag(block, 'link')).trim();
        if (linkRaw && linkRaw.startsWith('/')) {
          linkRaw = 'https://www.torrentdownloads.pro' + linkRaw;
        }
        const href = safeHref(linkRaw);
        const pubDate = decodeXmlEntities(xmlTag(block, 'pubDate'));
        const sizeText = decodeXmlEntities(xmlTag(block, 'size')).trim();
        const seeders = peerInt(decodeXmlEntities(xmlTag(block, 'seeders')));
        const leechers = peerInt(decodeXmlEntities(xmlTag(block, 'leechers')));
        const idPart = hash || (href && href.split('/').pop()) || title;
        out.push({
          id: 'torrentdownloads:' + idPart,
          title,
          source: 'torrentdownloads',
          provider: 'torrentdownloads',
          sources: ['torrentdownloads'],
          providers: ['torrentdownloads'],
          type: mapKnabenCategory(cat, title),
          size: parseSize(sizeText),
          createdAt: isoFromDate(pubDate),
          magnet: magnetOf(hash, title),
          torrent: null,
          href,
          publisher: '',
          seeders,
          leechers,
          infoHash: hash,
          fileCount: null,
          format: cat || null,
        });
      }
    } catch { /* skip malformed item */ }
    m = itemRe.exec(raw);
  }
  return out;
}

export async function searchTorrentDownloads(q, signal) {
  const rawQ = String(q || '').trim();
  const url = TORRENTDOWNLOADS_RSS + encodeURIComponent(rawQ);
  const { response, text } = await fetchText(url, {
    signal,
    headers: { Accept: 'application/rss+xml, application/xml, text/xml, */*' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  const items = parseTorrentDownloadsRss(text);
  return rawQ ? filterTpbRelevant(items, rawQ) : items;
}

// ---------------------------------------------------------------------------
// Source 18: BitSearch (JSON API, seeders / leechers / size / updatedAt)
// ---------------------------------------------------------------------------

export function parseBitSearchJson(data) {
  if (!data || typeof data !== 'object' || data.success !== true) {
    throw new Error('BitSearch 返回错误');
  }
  const list = Array.isArray(data.results) ? data.results : [];
  const out = [];
  for (const r of list) {
    if (!r || typeof r !== 'object') continue;
    const title = normalizeTitle(r.title);
    const hash = normalizeInfoHash(r.infohash);
    if (!title || !hash) continue;
    const created = r.createdAt || r.updatedAt;
    // 阶段37：BitSearch API 的 category 与 SolidTorrents 同一数字类别语义（真实样本 5=Software、
    // 9=Books、1=General）；HTML 回退解析出的类别文本也归一成同一数字后复用这套决策。
    const category = solidCategoryNumberFromText(r.category);
    out.push({
      id: 'bitsearch:' + (r.id != null ? String(r.id) : hash),
      title,
      source: 'bitsearch',
      provider: 'bitsearch',
      sources: ['bitsearch'],
      providers: ['bitsearch'],
      type: solidTypeFromCategory(category, title),
      size: parseSize(r.size),
      createdAt: created ? isoFromDate(created) : null,
      magnet: magnetOf(hash, title),
      torrent: null,
      href: null,
      publisher: '',
      seeders: peerInt(r.seeders),
      leechers: peerInt(r.leechers),
      infoHash: hash,
      fileCount: null,
      format: solidFormatFromCategory(category),
    });
  }
  return out;
}

export function parseBitSearchHtml(html, baseUrl = 'https://bitsearch.eu') {
  return parseSolidStyleListingHtml(html, {
    source: 'bitsearch',
    baseUrl,
    defaultBase: 'https://bitsearch.eu',
    label: 'BitSearch',
  });
}

export async function searchBitSearch(q, signal) {
  const rawQ = String(q || '').trim();
  const searchHtml = async () => {
    const url = BITSEARCH_HTML + '?q=' + encodeURIComponent(rawQ)
      + '&sortBy=seeders&order=desc&page=1';
    let response;
    let text;
    try {
      ({ response, text } = await fetchText(url, {
        timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
        signal,
        headers: { Accept: 'text/html,application/xhtml+xml' },
      }));
      if (!response.ok) throw new Error('HTTP ' + response.status);
      // 上游查询语义保持不变：不做 Solid 那样的相关性后过滤。
      return dedupeByInfoHash(parseBitSearchHtml(text, response.url || url));
    } catch (error) {
      if ((signal && signal.aborted) || isAbortError(error)) throw error;
      throw new Error('BitSearch HTML 回退不可用：' + msgOf(error));
    }
  };
  if (sharedQuotaActive()) return searchHtml();
  let quotaInThisCall = false;
  try {
    const url = BITSEARCH_API + '?q=' + encodeURIComponent(rawQ)
      + '&page=1&limit=100&sort=seeders&order=desc';
    const { response, text } = await fetchText(url, {
      timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
      signal,
      headers: { Accept: 'application/json' },
    });
    if (noteFreeTierResponse(response, text)) {
      quotaInThisCall = true;
      throw new Error('BitSearch API 免费额度已用尽（429）');
    }
    if (!response.ok) throw new Error('HTTP ' + response.status);
    let data;
    try { data = JSON.parse(text); } catch { throw new Error('BitSearch 返回非 JSON'); }
    return dedupeByInfoHash(parseBitSearchJson(data));
  } catch (error) {
    if ((signal && signal.aborted) || isAbortError(error)) throw error;
    if (quotaInThisCall || sharedQuotaActive()) return searchHtml();
    throw error;
  }
}

// ---------------------------------------------------------------------------
// Source 19: BTGoogle (meta-search partial HTML, magnet / seeders / size / date)
// ---------------------------------------------------------------------------

export function parseBtGoogleHtml(html) {
  const raw = String(html || '');
  if (!raw.trim()) throw new Error('BTGoogle 返回空响应');
  const rows = raw.split('<div class="row">').slice(1);
  if (!rows.length) {
    const low = raw.toLowerCase();
    if (low.includes('no results') || low.includes('found <strong>0')) return [];
    throw new Error('BTGoogle 返回异常页面');
  }
  const out = [];
  for (const block of rows) {
    const tm = /<a class="rname" href="([^"]+)">([\s\S]*?)<\/a>/i.exec(block);
    const mm = /data-magnet="([^"]+)"/i.exec(block);
    if (!tm || !mm) continue;
    const title = textOf(tm[2]);
    const magnet = decodeXmlEntities(mm[1]).trim();
    let hash = infoHashOf(magnet);
    if (!hash) {
      const hm = /\/info\/([0-9a-fA-F]{40})/.exec(tm[1]);
      hash = hm ? normalizeInfoHash(hm[1]) : null;
    }
    if (!title || !hash) continue;
    const sm = /<span class="size">([\s\S]*?)<\/span>/i.exec(block);
    const sd = /<span class="seed[^"]*">\s*(\d+)\s*<\/span>/i.exec(block);
    const dt = /<span class="src">(\d{4}-\d{2}-\d{2})<\/span>/i.exec(block);
    const hrefRaw = tm[1].trim();
    const href = hrefRaw.startsWith('/') ? 'https://btgoogle.com' + hrefRaw : safeHref(hrefRaw);
    out.push({
      id: 'btgoogle:' + hash,
      title,
      source: 'btgoogle',
      provider: 'btgoogle',
      sources: ['btgoogle'],
      providers: ['btgoogle'],
      type: guessType(title),
      size: sm ? parseSize(textOf(sm[1])) : null,
      createdAt: dt ? dt[1] + 'T00:00:00Z' : null,
      magnet: magnetOf(hash, title),
      torrent: null,
      href,
      publisher: '',
      seeders: sd ? peerInt(sd[1]) : null,
      leechers: null,
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchBtGoogle(q, signal) {
  const url = BTGOOGLE_API + '?q=' + encodeURIComponent(String(q || '').trim())
    + '&sort=relevance&page=1';
  const { response, text } = await fetchText(url, {
    timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
    signal,
    headers: { Accept: 'text/html' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseBtGoogleHtml(text);
}

// ---------------------------------------------------------------------------
// Source 20: AnimeTosho (anime torrent index HTML, magnet + bytes + S/L + date + files)
// ---------------------------------------------------------------------------

export function parseAnimeToshoHtml(html) {
  const raw = String(html || '');
  const starts = [];
  const re = /<div class="home_list_entry[^"]*"/g;
  let m;
  while ((m = re.exec(raw)) !== null) starts.push(m.index);
  if (!starts.length) {
    if (raw.toLowerCase().includes('animetosho')) return [];
    throw new Error('AnimeTosho 返回异常页面');
  }
  const out = [];
  for (let i = 0; i < starts.length; i += 1) {
    const block = raw.slice(starts[i], i + 1 < starts.length ? starts[i + 1] : raw.length);
    const lm = /<div class="link">\s*<a\s+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/i.exec(block);
    const mm = /<a\s+href="(magnet:\?[^"]+)"/i.exec(block);
    if (!lm || !mm) continue;
    const title = textOf(lm[2]);
    const magnet = decodeXmlEntities(mm[1]).trim();
    const hash = infoHashOf(magnet);
    if (!title || !hash) continue;
    let sizeVal = null;
    const sm = /<div class="size" title="([^"]*)"/i.exec(block);
    if (sm) {
      const bm = /([\d,]+)\s*bytes/i.exec(sm[1]);
      if (bm) sizeVal = intOrNull(bm[1].replace(/,/g, ''));
      else sizeVal = parseSize(sm[1]);
    }
    if (sizeVal == null) {
      const sz = /<div class="size"[^>]*>([\s\S]*?)<\/div>/i.exec(block);
      if (sz) sizeVal = parseSize(textOf(sz[1]));
    }
    const pm = /<span title="Seeders:\s*(\d+)\s*\/\s*Leechers:\s*(\d+)"/i.exec(block);
    const dm = /<div class="date" title="([^"]+)"/i.exec(block);
    let createdAt = null;
    if (dm) {
      const dtm = /(\d{2})\/(\d{2})\/(\d{4})\s+(\d{2}):(\d{2})/.exec(dm[1]);
      if (dtm) {
        const d = new Date(Date.UTC(Number(dtm[3]), Number(dtm[2]) - 1, Number(dtm[1]), Number(dtm[4]), Number(dtm[5])));
        createdAt = Number.isNaN(d.getTime()) ? null : d.toISOString();
      }
    }
    const fm = /<em>\((\d+)\s+files?\)<\/em>/i.exec(block);
    const torm = /<a\s+href="([^"]+\.torrent)"[^>]*class="dllink"/i.exec(block)
      || /<a\s+href="([^"]+\.torrent)"/i.exec(block);
    out.push({
      id: 'animetosho:' + hash,
      title,
      source: 'animetosho',
      provider: 'animetosho',
      sources: ['animetosho'],
      providers: ['animetosho'],
      type: animeSourceType(title),
      size: sizeVal,
      createdAt,
      magnet,
      torrent: torm ? decodeXmlEntities(torm[1]) : null,
      href: decodeXmlEntities(lm[1]),
      publisher: '',
      seeders: pm ? peerInt(pm[1]) : null,
      leechers: pm ? peerInt(pm[2]) : null,
      infoHash: hash,
      fileCount: fm ? intOrNull(fm[1]) : null,
      format: null,
    });
  }
  return out;
}

export async function searchAnimeTosho(q, signal) {
  const url = ANIMETOSHO_API + '?q=' + encodeURIComponent(String(q || '').trim()) + '&page=0';
  const { response, text } = await fetchText(url, {
    timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
    signal,
    headers: { Accept: 'text/html' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseAnimeToshoHtml(text);
}

// ---------------------------------------------------------------------------
// Source 21: Rutor (Russian magnet site HTML, magnet / S/L / size / date)
// ---------------------------------------------------------------------------

const RUTOR_MONTHS = {
  'янв': 1, 'фев': 2, 'мар': 3, 'апр': 4, 'май': 5, 'июн': 6,
  'июл': 7, 'авг': 8, 'сен': 9, 'окт': 10, 'ноя': 11, 'дек': 12,
};

function rutorDate(text) {
  const s = textOf(text);
  const m = /^(\d{1,2})\s+([^\s]+)\s+(\d{2,4})/.exec(s);
  if (!m) return null;
  const month = RUTOR_MONTHS[String(m[2]).slice(0, 3).toLowerCase()];
  if (!month) return null;
  let year = Number(m[3]);
  if (year < 100) year += 2000;
  const d = new Date(Date.UTC(year, month - 1, Number(m[1])));
  return Number.isNaN(d.getTime()) ? null : d.toISOString();
}

function firstInt(fragment) {
  const m = /\d+/.exec(textOf(fragment));
  return m ? Number(m[0]) : null;
}

// Rutor 结果行里的 `<td align="right">` 既用于体积也用于评论数（如只有数字 `5`）。
// 必须遍历所有 right 单元格，只取带有效尺寸单位的那个；否则会把评论数当字节数。
export function parseRutorSize(block) {
  const raw = String(block || '');
  const re = /<td align="right">([\s\S]*?)<\/td>/gi;
  let m;
  while ((m = re.exec(raw)) !== null) {
    const text = textOf(m[1]);
    if (!SIZE_WITH_UNIT_RE.test(text)) continue;
    const bytes = parseSize(text);
    if (bytes != null) return bytes;
  }
  return null;
}

export function parseRutorHtml(html) {
  const raw = String(html || '');
  const out = [];
  const re = /<tr class="(?:gai|tum)">([\s\S]*?)<\/tr>/gi;
  let m;
  while ((m = re.exec(raw)) !== null) {
    const block = m[1];
    const mm = /href="(magnet:\?[^"]+)"/i.exec(block);
    const tm = /<a href="(\/torrent\/[^"]+)"[^>]*>([\s\S]*?)<\/a>/i.exec(block);
    if (!mm || !tm) continue;
    const title = textOf(tm[2]);
    const magnet = decodeXmlEntities(mm[1]).trim();
    const hash = infoHashOf(magnet);
    if (!title || !hash) continue;
    const gm = /<span class="green">([\s\S]*?)<\/span>/i.exec(block);
    const rm = /<span class="red">([\s\S]*?)<\/span>/i.exec(block);
    const dm = /<td[^>]*>([\s\S]*?)<\/td>/i.exec(block);
    const dl = /<a class="downgif" href="([^"]+)"/i.exec(block);
    let torrent = null;
    if (dl) {
      const t = decodeXmlEntities(dl[1]);
      if (t.startsWith('//')) torrent = 'https:' + t;
      else if (t.startsWith('/')) torrent = 'https://rutor.info' + t;
      else torrent = safeHref(t);
    }
    out.push({
      id: 'rutor:' + hash,
      title,
      source: 'rutor',
      provider: 'rutor',
      sources: ['rutor'],
      providers: ['rutor'],
      type: guessType(title),
      size: parseRutorSize(block),
      createdAt: dm ? rutorDate(dm[1]) : null,
      magnet,
      torrent,
      href: 'https://rutor.info' + decodeXmlEntities(tm[1]),
      publisher: '',
      seeders: peerInt(gm ? firstInt(gm[1]) : null),
      leechers: peerInt(rm ? firstInt(rm[1]) : null),
      infoHash: hash,
      fileCount: null,
      format: null,
    });
  }
  return out;
}

export async function searchRutor(q, signal) {
  const term = String(q || '').replace(/&/g, 'AND');
  const url = RUTOR_API + '/0/0/100/0/' + encodeURIComponent(term);
  const { response, text } = await fetchText(url, {
    timeoutMs: SLOW_SOURCE_TIMEOUT_MS,
    signal,
    headers: { Accept: 'text/html' },
  });
  if (!response.ok) throw new Error('HTTP ' + response.status);
  return parseRutorHtml(text);
}

// ---------------------------------------------------------------------------
// Source 22: BTDig (DHT magnet index HTML, magnet / size / file count)
// ---------------------------------------------------------------------------

// BTDig 在部分网络会返回 HTTP 200 的 reCAPTCHA / Cloudflare 安全校验页（无任何结果块）。
// 仅在「无 one_result / 无 magnet」且存在挑战特征时才判为验证页，避免误伤正常结果页中
// 标题里出现 captcha / security check 等普通文案；普通空结果页仍返回 []。
const BTDIG_CHALLENGE_MESSAGE = 'BTDig 需要完成人机验证，当前不可用';
const BTDIG_CHALLENGE_RE = /recaptcha|security check|one more step|captcha|challenge-platform|just a moment|cf-chl|checking your browser|verify you are human|attention required|human verification/i;
const BTDIG_ANOMALY_MESSAGE = 'BTDig 返回异常页面';

// 阶段38：与 Android BtdigParser.ZERO_RESULT_RE 对齐。无 one_result 块时，只有页面含
// 明确的 0 结果文案才视为真实 0 条；维护页 / 软 404 / 空正文 / 其它未知 200 页面必须抛错。
const BTDIG_ZERO_RESULT_RE = /no results(?: found)?|nothing found|没有找到|未找到|找不到|无结果|結果が見つかりません|該当する結果はありません|\b0\s*(?:개의\s*결과|results?|résultats?|resultados?|risultati|wyniki|ergebnisse|resultaten|výsledk\w*|результат\w*|kết quả)|0\s*条(?:结果|记录)?|找到\s*0\s*(?:条|个|個)/i;

export function isBtDigChallengePage(html) {
  const raw = String(html || '');
  const low = raw.toLowerCase();
  if (low.includes('one_result') || low.includes('magnet:')) return false;
  return BTDIG_CHALLENGE_RE.test(raw);
}

// 详情链接基址：优先用调用方给定的实际请求基址（Tor 路由传官方 onion base），
// 其次从页面 canonical / 第一个结果块的绝对链接推断；都没有才退回 btdig.com。
// 这样 onion 页面上的绝对 href（http://<onion>/<hash>/<slug>）与相对 href 都保持原样/正确拼接。
function detectBtDigBase(html) {
  const raw = String(html || '');
  const canonical = /<link[^>]+rel="canonical"[^>]*href="(https?:\/\/[^"\/]+)[^"]*"/i.exec(raw)
    || /<link[^>]+href="(https?:\/\/[^"\/]+)[^"]*"[^>]*rel="canonical"/i.exec(raw);
  if (canonical) return canonical[1].replace(/\/+$/, '');
  const firstBlock = raw.indexOf('<div class="one_result"');
  if (firstBlock >= 0) {
    const absolute = /<a[^>]+href="(https?:\/\/[^"\/]+)\/[^"]*"/i.exec(raw.slice(firstBlock));
    if (absolute) return absolute[1].replace(/\/+$/, '');
  }
  return BTDIG_CLEARNET_BASE;
}

function isOfficialBtDigHost(host) {
  const h = String(host || '').toLowerCase();
  return h === BTDIG_ONION_HOST || h.endsWith('.' + BTDIG_ONION_HOST)
    || h === 'btdig.com' || h.endsWith('.btdig.com');
}

function normalizeBtDigBase(base) {
  try {
    const parsed = new URL(String(base || BTDIG_CLEARNET_BASE));
    if ((parsed.protocol === 'http:' || parsed.protocol === 'https:') && isOfficialBtDigHost(parsed.hostname)) {
      return parsed.origin;
    }
  } catch { /* 非法 base 回退 clearnet 官方入口 */ }
  return BTDIG_CLEARNET_BASE;
}

// 阶段38：与 Android BtdigParser.resolveHref 对齐。只接受官方 btdig.com（含子域）/ 官方 onion
// （含语言子域）的绝对 URL 或站内相对路径，并一律改写成本次实际入口 origin；
// 外域绝对 URL、协议相对外域、javascript:/data: 一律返回 null。
function resolveBtDigHref(href, base) {
  const h = String(href == null ? '' : href).trim();
  if (!h) return null;
  const origin = normalizeBtDigBase(base);
  try {
    const resolved = new URL(h, origin + '/');
    if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') return null;
    if (!isOfficialBtDigHost(resolved.hostname)) return null;
    return origin + resolved.pathname + resolved.search + resolved.hash;
  } catch {
    return null;
  }
}

export function parseBtDigHtml(html, baseUrl) {
  const raw = String(html == null ? '' : html);
  const low = raw.toLowerCase();
  // 阶段38：空正文不是合法 0 结果。
  if (!raw.trim()) throw new Error(BTDIG_ANOMALY_MESSAGE);
  // 与 Android 一致的顺序：先判验证页（含结果标记时永不误伤），再在没有结果块时
  // 判显式 0 结果文案 → 纯限流页 → 其余一律按异常页面。结果页标题/回显里的
  // "Rate Limit 101" / "Too Many Requests" 不会进入这里（存在 one_result 块）。
  if (isBtDigChallengePage(raw)) throw new Error(BTDIG_CHALLENGE_MESSAGE);
  const out = [];
  let base = detectBtDigBase(raw);
  // 兼容 parseBtDigHtml(html, baseUrl) 与 parseBtDigHtml(html, { baseUrl/base }) 两种调用。
  if (baseUrl && typeof baseUrl === 'object') baseUrl = baseUrl.baseUrl || baseUrl.base || null;
  if (baseUrl) {
    try { base = new URL(String(baseUrl)).origin; } catch { /* 非法 base 时沿用页面推断 */ }
  }
  const blocks = raw.split('<div class="one_result"').slice(1);
  if (!blocks.length) {
    if (BTDIG_ZERO_RESULT_RE.test(raw)) return out;
    if (low.includes('too many requests') || low.includes('rate limit')) {
      throw new Error('BTDig 触发限流（429），请稍后重试');
    }
    throw new Error(BTDIG_ANOMALY_MESSAGE);
  }
  for (const block of blocks) {
    // 标题锚点：相对 URL、btdig.com 绝对 URL、官方 onion 绝对 URL 均识别。
    const hrefM = /<a[^>]+href="((?:https?:\/\/[^"\/]+)?\/[^"]*)"[^>]*>([\s\S]*?)<\/a>/i.exec(block);
    const magM = /href="(magnet:\?xt=urn:btih:[^"]+)"/i.exec(block);
    if (!magM) continue;
    const title = hrefM ? textOf(hrefM[2]) : '';
    if (!title) continue;
    const sizeM = /<span class="torrent_size"[^>]*>([\s\S]*?)<\/span>/i.exec(block);
    const filesM = /<span class="torrent_files"[^>]*>([\s\S]*?)<\/span>/i.exec(block);
    const magnet = decodeXmlEntities(magM[1]).trim();
    const hash = infoHashOf(magnet);
    let href = null;
    if (hrefM) {
      href = resolveBtDigHref(decodeXmlEntities(hrefM[1]), base);
    }
    out.push({
      id: 'btdig:' + (hash || href || title),
      title,
      source: 'btdig',
      provider: 'btdig',
      sources: ['btdig'],
      providers: ['btdig'],
      type: guessType(title),
      size: sizeM ? parseSize(textOf(sizeM[1])) : null,
      createdAt: null,
      magnet,
      torrent: null,
      href,
      publisher: '',
      seeders: null,
      leechers: null,
      infoHash: hash,
      fileCount: filesM ? intOrNull(textOf(filesM[1])) : null,
      format: null,
    });
  }
  // 有 one_result 外壳但没有任何可解析条目时，不能静默当作 0 结果（与 Android 一致）。
  if (!out.length) throw new Error(BTDIG_ANOMALY_MESSAGE);
  return out;
}

export async function searchBtDig(q, signal) {
  const route = await resolveBtDigRoute(signal);
  const url = route.base + '/search?q=' + encodeURIComponent(String(q || '').trim()) + '&p=0';
  const text = await fetchBtDigPage(url, route.socks ? { signal, socks: route.socks } : { signal });
  return parseBtDigHtml(text, route.base);
}

// ---------------------------------------------------------------------------
// Cross-source merge, dedupe & sorting
// ---------------------------------------------------------------------------

function maxNullableInt(a, b) {
  const hasA = typeof a === 'number' && Number.isFinite(a);
  const hasB = typeof b === 'number' && Number.isFinite(b);
  if (hasA && hasB) return Math.max(a, b);
  return hasA ? a : (hasB ? b : null);
}

function preferMagnet(a, b) {
  if (!a) return b || null;
  if (!b) return a;
  const aTr = a.includes('&tr=');
  const bTr = b.includes('&tr=');
  if (bTr && !aTr) return b;
  if (aTr && !bTr) return a;
  return b.length > a.length ? b : a;
}

function preferTitle(a, b, srcA, srcB) {
  if (!a) return b || '';
  if (!b) return a;
  const pa = SOURCE_PRIORITY[srcA] || 0;
  const pb = SOURCE_PRIORITY[srcB] || 0;
  if (pb > pa) return b;
  if (pa > pb) return a;
  return b.length > a.length ? b : a;
}

function newerIso(a, b) {
  const ta = a ? new Date(a).getTime() : 0;
  const tb = b ? new Date(b).getTime() : 0;
  if (Number.isFinite(tb) && tb > (Number.isFinite(ta) ? ta : 0)) return b;
  return a || b || null;
}

// 按 40 位小写 infoHash 跨源合并去重；保留多源标签、最大做种数、最优磁力与 .torrent 链接。
// 无合法 hash 的条目独立保留，绝不合并在一起。
export function mergeAndDedupe(list) {
  const byHash = new Map();
  const out = [];
  const seenHashless = new Set();
  // 「动画」的可信状态必须跟随合并后的行保留：后续更高优先级来源替换 title/source 后，
  // 不能因为标题不再带动画特征就丢掉此前已确认的可信动画（否则合并结果会依赖来源顺序）。
  const trustedAnimeRows = new WeakSet();

  for (const raw of list || []) {
    if (!raw || !raw.title) continue;
    // 阶段 35：聚合/合并公共出口统一标题空白，保证任何来源（RSS / JSON / HTML）遗漏时也在结果处收口。
    const normTitle = normalizeTitle(raw.title);
    const hash = normalizeInfoHash(raw.infoHash) || infoHashOf(raw.magnet);
    const src = raw.source || 'unknown';
    const prov = raw.provider || '';
    const row = {
      ...raw,
      title: normTitle,
      // 防御性清洗：即使上游适配器/自定义调用方给出异常数值，也按未知处理，
      // 避免溢出大数（~2^32）被当成最高做种数影响排序、筛选与合并。
      seeders: peerInt(raw.seeders),
      leechers: peerInt(raw.leechers),
      infoHash: hash,
      sources: Array.isArray(raw.sources) && raw.sources.length ? raw.sources.slice() : [src],
      providers: Array.isArray(raw.providers) && raw.providers.length ? raw.providers.slice() : (prov ? [prov] : []),
    };

    if (!hash) {
      const k = src + ':' + (row.id || row.href || row.title.toLowerCase());
      if (seenHashless.has(k)) continue;
      seenHashless.add(k);
      out.push(row);
      continue;
    }

    const existing = byHash.get(hash);
    if (!existing) {
      byHash.set(hash, row);
      if (isTrustedAnimeRow(row)) trustedAnimeRows.add(row);
      out.push(row);
      continue;
    }

    const srcSet = new Set(existing.sources);
    for (const s of row.sources) srcSet.add(s);
    existing.sources = [...srcSet];

    const provSet = new Set(existing.providers);
    for (const p of row.providers) if (p) provSet.add(p);
    existing.providers = [...provSet];
    if (!existing.provider && prov) existing.provider = prov;

    const currentTrustedAnime = trustedAnimeRows.has(existing);
    const incomingTrustedAnime = isTrustedAnimeRow(row);
    const incomingHigher = (SOURCE_PRIORITY[row.source] || 0) > (SOURCE_PRIORITY[existing.source] || 0);
    existing.title = preferTitle(existing.title, row.title, existing.source, row.source);
    if (incomingHigher) existing.source = row.source;
    const mergedType = resolveMergedType(
      existing.type,
      row.type,
      currentTrustedAnime,
      incomingTrustedAnime,
      incomingHigher,
    );
    existing.type = mergedType;
    if (mergedType === '动画' && (currentTrustedAnime || incomingTrustedAnime)) trustedAnimeRows.add(existing);
    else if (mergedType !== '动画') trustedAnimeRows.delete(existing);
    existing.seeders = maxNullableInt(existing.seeders, row.seeders);
    existing.leechers = maxNullableInt(existing.leechers, row.leechers);
    existing.size = maxNullableInt(existing.size, row.size);
    existing.createdAt = newerIso(existing.createdAt, row.createdAt);
    existing.magnet = preferMagnet(existing.magnet, row.magnet);
    if (!existing.torrent && row.torrent) existing.torrent = row.torrent;
    if (!existing.href && row.href) existing.href = row.href;
    if (!existing.publisher && row.publisher) existing.publisher = row.publisher;
    if (existing.fileCount == null && row.fileCount != null) existing.fileCount = row.fileCount;
    if (!existing.format && row.format) existing.format = row.format;
  }
  return out;
}

function timeMs(iso) {
  const t = iso ? new Date(iso).getTime() : 0;
  return Number.isFinite(t) ? t : 0;
}

// 做种数排序语义：确认有种 (>0) 降序 > 做种数未知 (null，可能活种，按时间降序) > 确认 0 做种 (死种，按时间降序)。
// 升序时：确认有种 (>0) 升序 > 确认 0 做种 (死种) > 做种数未知 (null，永远沉底)。
function seederTier(v, asc = false) {
  if (isPeerCount(v)) {
    if (v > 0) return 2;
    return asc ? 1 : 0;
  }
  return asc ? 0 : 1;
}

export function sortItems(list, sort = 'date', order) {
  const arr = (list || []).slice();
  const asc = order === 'asc';
  if (sort === 'size') {
    arr.sort((a, b) => {
      const va = typeof a.size === 'number' && Number.isFinite(a.size);
      const vb = typeof b.size === 'number' && Number.isFinite(b.size);
      if (va !== vb) return va ? -1 : 1;
      if (va && a.size !== b.size) return asc ? a.size - b.size : b.size - a.size;
      return timeMs(b.createdAt) - timeMs(a.createdAt);
    });
  } else if (sort === 'name') {
    // 与 bt_search 工具描述、客户端 sortList 的默认方向一致：未传 order 按降序（名称 Z→A）。
    const nameDesc = order !== 'asc';
    arr.sort((a, b) => {
      const cmp = String(a.title || '').localeCompare(String(b.title || ''));
      return nameDesc ? -cmp : cmp;
    });
  } else if (sort === 'seeders') {
    arr.sort((a, b) => {
      const ta = seederTier(a.seeders, asc);
      const tb = seederTier(b.seeders, asc);
      if (tb !== ta) return tb - ta;
      if (ta === 2 && b.seeders !== a.seeders) return asc ? a.seeders - b.seeders : b.seeders - a.seeders;
      return timeMs(b.createdAt) - timeMs(a.createdAt);
    });
  } else {
    arr.sort((a, b) => {
      const ta = timeMs(a.createdAt);
      const tb = timeMs(b.createdAt);
      const va = ta > 0;
      const vb = tb > 0;
      if (va !== vb) return va ? -1 : 1;
      if (va && ta !== tb) return asc ? ta - tb : tb - ta;
      return 0;
    });
  }
  return arr;
}

export const FILE_TYPES = ['video', 'image', 'audio', 'archive', 'doc', 'app'];

// 阶段 35 三端统一 fileType 规范（bt-local-build-phase35/FILETYPE-SPEC.md）：
// format 优先（固定顺序、普通子串）→ 高优先级视频 → image/audio/doc/archive/app → video 回退 → unknown。
// 扩展名证据只允许标题末尾真实后缀（\\.(ext)\\s*$）；英文关键词使用 ASCII 边界。
const FT_VIDEO_CATS = new Set(['动画', '电影', '剧集', '日剧', '特摄', 'raw', '合集']);
const FT_IMAGE_EXT = 'jpeg|jpg|png|gif|webp|bmp|tiff|psd|heic|avif|svg|ico|raw';
const FT_AUDIO_EXT = 'flac|mp3|wav|aac|ape|alac|ogg|opus|m4a|wma|dsf|dff';
const FT_DOC_EXT = 'pdf|epub|mobi|azw3|djvu|txt|doc|docx|ppt|pptx|xls|xlsx|rtf';
const FT_ARCHIVE_EXT = 'zip|rar|7z|tar|gz|bz2|xz|cbz|cbr|cab';
const FT_APP_EXT = 'exe|msi|apk|ipa|dmg|pkg|deb|rpm|appimage|nsp|xci|cia|vpk';
const FT_VIDEO_STRONG_EXT = 'mp4|mkv|avi|mov|m2ts';
const FT_VIDEO_FALLBACK_EXT = 'wmv|flv|webm|ts|mpg|mpeg|rmvb|m4v|vob';
const FT_NON_VIDEO_EXT = [FT_IMAGE_EXT, FT_AUDIO_EXT, FT_DOC_EXT, FT_ARCHIVE_EXT, FT_APP_EXT, 'iso'].join('|');
function ftExtRe(list) { return new RegExp('\\.(?:' + list + ')\\s*$', 'i'); }
const FT_IMAGE_EXT_RE = ftExtRe(FT_IMAGE_EXT);
const FT_AUDIO_EXT_RE = ftExtRe(FT_AUDIO_EXT);
const FT_DOC_EXT_RE = ftExtRe(FT_DOC_EXT);
const FT_ARCHIVE_EXT_RE = ftExtRe(FT_ARCHIVE_EXT);
const FT_APP_EXT_RE = ftExtRe(FT_APP_EXT);
const FT_VIDEO_STRONG_EXT_RE = ftExtRe(FT_VIDEO_STRONG_EXT);
const FT_VIDEO_FALLBACK_EXT_RE = ftExtRe(FT_VIDEO_FALLBACK_EXT);
const FT_NON_VIDEO_EXT_RE = ftExtRe(FT_NON_VIDEO_EXT);
const FT_VIDEO_STRONG_WORDS_RE = /(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|4k|hevc|x265|x264|av1|bdrip|web[\s._-]?dl|webrip|remux)(?![a-z0-9])/;
const FT_VIDEO_FALLBACK_WORDS_RE = /电影|剧场版|新番|全集|字幕|生肉|日剧|美剧|纪录片|合集|(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|fhd|hevc|x265|x264|h\.?265|h\.?264|av1|bdrip|web[\s._-]?dl|webrip|remux|hdtv|dvdrip|hdrip)(?![a-z0-9])/;
const FT_IMAGE_WORDS_RE = /画集|写真|图包|图集|壁纸|插画|套图|相册|美图|原图|cg集|(?<![a-z0-9])(?:artbook|photobook|pixiv|fanbox|wallpapers?|images?|pictures?|gallery|cosplay|gravure)(?![a-z0-9])/;
const FT_AUDIO_WORDS_RE = /无损|原声|专辑|广播剧|有声书|(?<![a-z0-9])(?:flac|mp3|wav|alac|ape|dsd|ost|soundtrack|discography|lossless|hi-?res|audiobook|podcast)(?![a-z0-9])/;
const FT_DOC_WORDS_RE = /电子书|书籍|杂志|小说|轻小说|漫画|文档|教程|教材|讲义|(?<![a-z0-9])(?:pdf|epub|mobi|azw3|ebooks?|books?|novel|manga|comics?|magazine|tutorial|course|manual)(?![a-z0-9])/;
const FT_ARCHIVE_WORDS_RE = /压缩包|合辑|(?<![a-z0-9])(?:zip|rar|7z|cbz|cbr|archive)(?![a-z0-9])/;
const FT_APP_WORDS_RE = /软件|安装包|系统|镜像|破解|绿色版|游戏|(?<![a-z0-9])(?:ubuntu|debian|windows|macos|android|apk|exe|msi|dmg|installer|portable|repack|fitgirl|dodi|codex|plaza|gog|steam|switch|nsp|xci|ps4|ps5|software|games?)(?![a-z0-9])/;

export function detectFileType(item) {
  if (!item || typeof item !== 'object') return '';
  const fmt = normalizeTitle(item.format).toLowerCase();
  const title = normalizeTitle(item.title).toLowerCase();
  const cat = normalizeTitle(item.type).toLowerCase();

  // 1) format 优先：普通子串，固定顺序；命中即返回，不再看 type / 标题。
  if (fmt) {
    if (/video|movie|film|tv|anime/.test(fmt)) return 'video';
    if (/image|picture|photo|pic/.test(fmt)) return 'image';
    if (/audio|music|sound/.test(fmt)) return 'audio';
    if (/archive|compress/.test(fmt)) return 'archive';
    if (/document|doc|book|ebook|pdf|text/.test(fmt)) return 'doc';
    if (/application|app|software|game|program/.test(fmt)) return 'app';
  }

  // 2) 高优先级视频：标题末尾不是任何明确非视频后缀（含 .iso），且满足强视频后缀 / 强视频词 / 视频 type。
  const videoCat = FT_VIDEO_CATS.has(cat);
  if (!FT_NON_VIDEO_EXT_RE.test(title)
    && (FT_VIDEO_STRONG_EXT_RE.test(title) || FT_VIDEO_STRONG_WORDS_RE.test(title) || videoCat)) {
    return 'video';
  }

  // 3) 其余类型：顺序不可变。
  if (FT_IMAGE_EXT_RE.test(title) || FT_IMAGE_WORDS_RE.test(title)) return 'image';
  if (cat === '音乐' || FT_AUDIO_EXT_RE.test(title) || FT_AUDIO_WORDS_RE.test(title)) return 'audio';
  if (cat === '漫画' || FT_DOC_EXT_RE.test(title) || FT_DOC_WORDS_RE.test(title)) return 'doc';
  if (FT_ARCHIVE_EXT_RE.test(title) || FT_ARCHIVE_WORDS_RE.test(title)) return 'archive';
  if (cat === '游戏' || FT_APP_EXT_RE.test(title) || FT_APP_WORDS_RE.test(title)) return 'app';
  if (videoCat || FT_VIDEO_FALLBACK_EXT_RE.test(title) || FT_VIDEO_FALLBACK_WORDS_RE.test(title)) return 'video';
  return '';
}

export function filterResults(list, opts = {}) {
  const arr = Array.isArray(list) ? list : [];
  const o = opts && typeof opts === 'object' ? opts : {};

  let minMB = Number(o.minSizeMB);
  if (!Number.isFinite(minMB) || minMB <= 0) minMB = 0;
  let maxMB = Number(o.maxSizeMB);
  if (!Number.isFinite(maxMB) || maxMB <= 0) maxMB = 0;
  if (minMB > 0 && maxMB > 0 && minMB > maxMB) {
    const tmp = minMB;
    minMB = maxMB;
    maxMB = tmp;
  }
  const minBytes = minMB > 0 ? minMB * 1024 * 1024 : 0;
  const maxBytes = maxMB > 0 ? maxMB * 1024 * 1024 : 0;
  const hasSizeFilter = minBytes > 0 || maxBytes > 0;

  let recentDays = Number(o.recentDays);
  if (!Number.isFinite(recentDays) || recentDays <= 0) recentDays = 0;
  const now = Date.now();
  const recentWindowMs = recentDays * 86400 * 1000;
  const maxFutureMs = 2 * 86400 * 1000;

  const rawExclude = Array.isArray(o.exclude)
    ? o.exclude
    : (typeof o.exclude === 'string' ? o.exclude.split(/[\s,，]+/) : []);
  const excludeTerms = rawExclude
    .map((s) => String(s || '').trim().toLowerCase())
    .filter(Boolean);

  let minSeeders = Number(o.minSeeders);
  if (!Number.isFinite(minSeeders) || minSeeders <= 0) minSeeders = 0;

  const fileTypeRaw = typeof o.fileType === 'string' ? o.fileType.trim().toLowerCase() : '';
  const fileType = FILE_TYPES.includes(fileTypeRaw) ? fileTypeRaw : '';

  return arr.filter((r) => {
    if (!r || typeof r !== 'object') return false;
    if (hasSizeFilter) {
      if (typeof r.size !== 'number' || !Number.isFinite(r.size)) return false;
      if (minBytes > 0 && r.size < minBytes) return false;
      if (maxBytes > 0 && r.size > maxBytes) return false;
    }
    if (recentDays > 0) {
      const ts = timeMs(r.createdAt);
      if (ts <= 0) return false;
      if (now - ts > recentWindowMs || ts > now + maxFutureMs) return false;
    }
    if (excludeTerms.length > 0) {
      const hay = (String(r.title || '') + ' ' + String(r.publisher || '')).toLowerCase();
      if (excludeTerms.some((term) => hay.includes(term))) return false;
    }
    if (minSeeders > 0) {
      if (!isPeerCount(r.seeders) || r.seeders < minSeeders) return false;
    }
    if (fileType) {
      if (detectFileType(r) !== fileType) return false;
    }
    return true;
  });
}

// ---------------------------------------------------------------------------
// Unified source dispatch & aggregation
// ---------------------------------------------------------------------------

function runSource(name, { keyword, type, mode, offset, limit, sort, mirrors, signal }) {
  if (name === 'animes') return searchAnimeGarden(keyword, type, signal);
  if (name === 'nyaa') return searchNyaa(keyword, signal);
  if (name === 'tpb') return searchTpb(keyword, signal);
  if (name === 'dmhy') return searchDmhy(keyword, signal);
  if (name === 'eztv') return searchEztv(keyword, mode, signal);
  if (name === 'clm') return searchClmWindow(keyword, mode, offset, limit, sort, mirrors, signal);
  if (name === 'knaben') return searchKnaben(keyword, signal);
  if (name === 'acgnx') return searchAcgnx(keyword, signal);
  if (name === 'torrents_csv') return searchTorrentsCsv(keyword, signal);
  if (name === 'yts') return searchYts(keyword, signal);
  if (name === 'bt4g') return searchBt4g(keyword, signal);
  if (name === 'solidtorrents') return searchSolidTorrents(keyword, signal);
  if (name === 'bangumi_moe') return searchBangumiMoe(keyword, signal);
  if (name === 'mikan') return searchMikan(keyword, signal);
  if (name === 'tokyotosho') return searchTokyoTosho(keyword, signal);
  if (name === 'limetorrents') return searchLimeTorrents(keyword, signal);
  if (name === 'torrentdownloads') return searchTorrentDownloads(keyword, signal);
  if (name === 'bitsearch') return searchBitSearch(keyword, signal);
  if (name === 'btgoogle') return searchBtGoogle(keyword, signal);
  if (name === 'animetosho') return searchAnimeTosho(keyword, signal);
  if (name === 'rutor') return searchRutor(keyword, signal);
  if (name === 'btdig') return searchBtDig(keyword, signal);
  throw new Error('未知来源 ' + name);
}

// 调度层单次重试：仅对 429/503/504 等可识别限流/暂不可用错误退避后重试一次；
// 退避与重试都遵守同一 signal（取消 / 整体 deadline 可中断，中断后不会再发第二次请求）。
async function runAggregateSource(name, args, signal, backoffMs) {
  try {
    return await runSource(name, { ...args, signal });
  } catch (error) {
    if (!isRetryableError(error) || (signal && signal.aborted)) throw error;
    await abortableDelay(backoffMs, signal);
    if (signal && signal.aborted) throw abortErrorOf(signal);
    return runSource(name, { ...args, signal });
  }
}

export function parseSourceList(sourcesInput) {
  const raw = Array.isArray(sourcesInput)
    ? sourcesInput
    : String(sourcesInput || '').split(/[\s,;]+/);
  const valid = [];
  const seen = new Set();
  for (const s of raw) {
    const id = String(s || '').trim().toLowerCase();
    if (SOURCE_IDS.includes(id) && !seen.has(id)) {
      seen.add(id);
      valid.push(id);
    }
  }
  return valid.length ? valid : DEFAULT_ALL_SOURCES.slice();
}

export async function searchAll({
  q,
  source = 'all',
  sources,
  type = '',
  mode = 'broad',
  offset,
  limit,
  sort = 'date',
  page,
  pages,
  mirrors,
  signal,
  noCache = false,
  deadlineMs = AGGREGATE_DEADLINE_MS,
  retryBackoffMs = AGGREGATE_RETRY_BACKOFF_MS,
}) {
  const keyword = String(q || '').trim().slice(0, 200);
  if (!keyword) {
    return { results: [], errors: [{ source: source || 'all', code: 'invalid', message: '请输入搜索关键词' }], sourceStats: {} };
  }
  if (signal && signal.aborted) throw makeAbortError();

  const sortId = Object.prototype.hasOwnProperty.call(CLM_SORT_MAP, sort) ? sort : 'date';
  const typeFilter = type && type !== 'all' ? String(type) : '';
  const mirrorList = parseMirrors(mirrors);
  const mirrorKey = mirrorList.join(',');

  let names;
  if (source === 'all') {
    names = parseSourceList(sources);
  } else if (SOURCE_IDS.includes(source)) {
    names = [source];
  } else {
    return { results: [], errors: [{ source, code: 'invalid', message: '未知来源' }], sourceStats: {} };
  }

  // 兼容旧调用方 page/pages 与新调用方 offset/limit。
  const legacy = offset == null && limit == null && (page != null || pages != null);
  let off;
  let lim;
  if (legacy) {
    const pageNo = Math.max(1, Math.min(CLM_MAX_PAGE, Number(page) || 1));
    const pageCount = Math.max(1, Math.min(CLM_MAX_PAGES_PER_REQUEST, Number(pages) || CLM_DEFAULT_PAGES));
    off = (pageNo - 1) * CLM_PAGE_SIZE;
    lim = pageCount * CLM_PAGE_SIZE;
    if (source === 'all' && pageNo > 1) names = ['clm'];
  } else {
    off = Math.max(0, Number(offset) || 0);
    lim = Math.max(1, Math.min(CLM_MAX_LIMIT, Number(limit) || CLM_DEFAULT_LIMIT));
  }

  const namesKey = names.join(',');
  const clmIncluded = names.includes('clm');
  const cacheKey = [
    namesKey, keyword, typeFilter, mode,
    clmIncluded ? sortId : '_',
    clmIncluded ? off : 0,
    clmIncluded ? lim : 0,
    clmIncluded ? mirrorKey : '_',
  ].join('|');

  if (!noCache) {
    const hit = cacheGet(cacheKey);
    if (hit) return hit;
  }
  // 已取消的调用不再查缓存/附加到 flight。
  if (signal && signal.aborted) throw makeAbortError();

  // Single-Flight 单飞合并：相同 cacheKey 的并发调用共享一次上游聚合。
  // 每个调用方都是一个独立 consumer：单个调用方取消只让自己立即返回；
  // 只有最后一个活跃 consumer 取消时才中止底层 flight 的 AbortController，且不写缓存。
  const existing = searchFlights.get(cacheKey);
  if (existing) return attachFlightConsumer(existing, signal);

  const deadline = Number.isFinite(Number(deadlineMs)) && Number(deadlineMs) > 0
    ? Number(deadlineMs)
    : AGGREGATE_DEADLINE_MS;
  const backoff = Number.isFinite(Number(retryBackoffMs)) && Number(retryBackoffMs) >= 0
    ? Number(retryBackoffMs)
    : AGGREGATE_RETRY_BACKOFF_MS;

  const controller = new AbortController();
  const flightSignal = controller.signal;
  const flight = {
    cacheKey,
    controller,
    consumers: 0,
    settled: false,
    deadlineHit: false,
    cancelled: false,
    cancelReason: null,
    promise: null,
    onCancel: null,
  };
  let resolveFlight;
  let rejectFlight;
  flight.promise = new Promise((resolve, reject) => {
    resolveFlight = resolve;
    rejectFlight = reject;
  });
  // 所有 consumer 都取消后 flight 以 AbortError 结束且无人等待；显式标记为已处理，避免 unhandledRejection。
  flight.promise.catch(() => {});

  const deadlineAbortError = () => {
    const err = makeAbortError('整体搜索超时');
    err.code = 'AGGREGATE_DEADLINE';
    return err;
  };

  const work = (async () => {
    const sourceStats = {};
    const outcomes = new Array(names.length);
    let deadlineTimer = null;
    let notifyDeadline = null;
    let notifyCancel = null;
    const deadlinePromise = new Promise((resolve) => { notifyDeadline = resolve; });
    const cancelPromise = new Promise((resolve) => { notifyCancel = resolve; });
    flight.onCancel = () => { notifyCancel(); };

    deadlineTimer = setTimeout(() => {
      deadlineTimer = null;
      if (flight.settled || flight.cancelled || flight.deadlineHit) return;
      // 整体截止：区别于「所有调用方取消」——不抛错，稍后返回已到达的部分结果。
      flight.deadlineHit = true;
      detachFlightEntry(flight);
      try { controller.abort(deadlineAbortError()); } catch { /* ignore */ }
      notifyDeadline();
    }, deadline);

    // 10 路并发限流，降低分批等待同时避免一次性突刺打满连接。
    // mapLimit 收到 flightSignal：controller 已 abort 时不再调度后续来源。
    const allDone = mapLimit(names, AGGREGATE_CONCURRENCY, async (name, index) => {
      if (flightSignal.aborted) {
        outcomes[index] = { status: 'rejected', reason: abortErrorOf(flightSignal) };
        return;
      }
      const t0 = Date.now();
      try {
        // 每次 runSource 都绑定 flight 的 controller.signal：fetch / withTimeoutSignal 可真正中断上游。
        const val = await runAggregateSource(name, {
          keyword, type: typeFilter, mode, offset: off, limit: lim, sort: sortId, mirrors: mirrorList,
        }, flightSignal, backoff);
        // deadline 之后才落定的结果不再计入「已完成来源」：到点仍未完成的来源统一按 timeout 处理。
        if (flight.deadlineHit) {
          outcomes[index] = { status: 'rejected', reason: abortErrorOf(flightSignal) };
          return;
        }
        outcomes[index] = { status: 'fulfilled', value: { val, ms: Date.now() - t0 } };
      } catch (error) {
        outcomes[index] = {
          status: 'rejected',
          reason: flight.deadlineHit ? abortErrorOf(flightSignal) : error,
        };
      }
    }, flightSignal).then(() => true, () => false);

    try {
      await Promise.race([allDone, deadlinePromise, cancelPromise]);
      if (deadlineTimer) { clearTimeout(deadlineTimer); deadlineTimer = null; }

      // 取消或 deadline 触发后，给已发起源一个很短的收尾宽限期；
      // 即使某个源不响应 signal，也不让整体搜索无限挂起。
      if (flight.deadlineHit || flight.cancelled) {
        await waitAtMost(allDone, AGGREGATE_DEADLINE_GRACE_MS);
      }
      if (flight.cancelled) throw flight.cancelReason || makeAbortError();

      const results = [];
      const errors = [];
      let hadAbortedSource = false;
      let total = null;
      let maxPage = null;
      let clmPage = null;
      let clmPages = null;

      names.forEach((name, i) => {
        const outcome = outcomes[i];
        if (!outcome) {
          // 到 deadline 时尚未调度 / 尚未落定的来源：明确标记为整体超时，绝不误记为成功或空结果。
          const message = flight.deadlineHit ? AGGREGATE_DEADLINE_MESSAGE : '未知错误';
          const code = flight.deadlineHit ? 'timeout' : 'network';
          errors.push({ source: name, code, message });
          sourceStats[name] = { ok: false, code, count: 0, error: message };
          return;
        }
        if (outcome.status === 'rejected') {
          let info = classifyError(outcome.reason, false);
          if (flight.deadlineHit && info.code === 'aborted') {
            // 被整体 deadline 中止的源统一给出稳定的整体超时提示（区别于用户取消）。
            info = { code: 'timeout', message: AGGREGATE_DEADLINE_MESSAGE };
          } else if (info.code === 'aborted') {
            hadAbortedSource = true;
            sourceStats[name] = { ok: false, code: 'aborted', count: 0, error: info.message };
            return;
          }
          errors.push({ source: name, code: info.code, message: info.message });
          sourceStats[name] = { ok: false, code: info.code, count: 0, error: info.message };
          return;
        }
        const { val: value, ms } = outcome.value;
        if (name === 'clm') {
          const items = (value && value.items) || [];
          results.push(...items);
          total = value && value.total != null ? value.total : null;
          maxPage = value && value.maxPage != null ? value.maxPage : null;
          clmPage = value && value.page != null ? value.page : null;
          clmPages = value && value.pages != null ? value.pages : null;
          for (const message of (value && value.pageErrors) || []) {
            errors.push({ source: 'clm', code: 'partial', message });
          }
          sourceStats[name] = { ok: true, count: items.length, ms, total, maxPage };
          return;
        }
        const items = value || [];
        results.push(...items);
        sourceStats[name] = { ok: true, count: items.length, ms };
      });

      let rows = results;
      // 阶段 35：统一标题空白后再做类型 / 精准匹配 / 去重，避免不同空白导致同一标题匹配或去重结果不一致。
      for (const row of rows) {
        if (row && typeof row === 'object' && typeof row.title === 'string') {
          row.title = normalizeTitle(row.title);
        }
      }
      if (typeFilter) rows = rows.filter((row) => row.type === typeFilter);
      if (mode === 'precise') {
        const tokens = keyword.toLowerCase().split(/\s+/).filter(Boolean);
        if (tokens.length) {
          rows = rows.filter((row) => {
            const title = String(row.title || '').toLowerCase();
            return tokens.every((token) => title.includes(token));
          });
        }
      }

      const merged = mergeAndDedupe(rows);
      const payload = {
        results: merged,
        errors,
        sourceStats,
        total,
        maxPage,
        offset: off,
        limit: lim,
        returned: merged.length,
        page: clmPage,
        pages: clmPages,
      };

      // 局部失败（errors.length > 0）不写 60s 长缓存，改用 10s 短 TTL，
      // 防止某次偶发源失败污染后续 1 分钟查询；全失败、被取消、整体 deadline 触发的部分结果一律不缓存。
      const allFailed = merged.length === 0 && errors.length > 0;
      if (!flight.cancelled && !flight.deadlineHit && !hadAbortedSource && !allFailed) {
        cachePut(cacheKey, payload, errors.length > 0 ? CACHE_SHORT_TTL_MS : CACHE_TTL_MS);
      }
      return payload;
    } finally {
      if (deadlineTimer) { clearTimeout(deadlineTimer); deadlineTimer = null; }
      flight.onCancel = null;
    }
  })();

  work.then(
    (payload) => {
      flight.settled = true;
      detachFlightEntry(flight);
      resolveFlight(payload);
    },
    (error) => {
      flight.settled = true;
      detachFlightEntry(flight);
      rejectFlight(error);
    },
  );
  searchFlights.set(cacheKey, flight);
  return attachFlightConsumer(flight, signal);
}

// ---------------------------------------------------------------------------
// Health check for settings modal ("测试全部源"), 20s short cache
// ---------------------------------------------------------------------------

async function probeOneHealth(meta, mirrors, signal) {
  const t0 = Date.now();
  const id = meta.id;
  try {
    if (id === 'animes') {
      const { response } = await fetchText(ANIMES_API + '?search=test&limit=1', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'nyaa') {
      const { response, text } = await fetchText(NYAA_RSS + 'test', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'tpb') {
      const { response, text } = await fetchText(TPB_API + 'ubuntu', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.trim().startsWith('[')) throw new Error('非 JSON 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'dmhy') {
      const { response, text } = await fetchText(DMHY_RSS + 'test', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'eztv') {
      const { response, text } = await fetchText('https://eztvx.to/api/get-torrents?limit=1&page=1', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('torrents')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'clm') {
      // 轻量探测镜像连通性（不跑 challenge 风暴），依次检测。
      const list = parseMirrors(mirrors);
      let lastErr = null;
      for (const host of list) {
        try {
          const { response } = await fetchText('https://' + host + '/', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
          if (response.ok) {
            return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '镜像 ' + host + ' 可用' };
          }
          lastErr = new Error(host + ' HTTP ' + response.status);
        } catch (err) {
          if (isAbortError(err) && signal && signal.aborted) throw err;
          lastErr = err;
        }
      }
      throw new Error('镜像不可用：' + msgOf(lastErr));
    }
    if (id === 'knaben') {
      const { response, text } = await fetchText(KNABEN_API, {
        method: 'POST',
        body: JSON.stringify({ query: 'ubuntu', size: 1 }),
        timeoutMs: HEALTH_TIMEOUT_MS,
        signal,
        headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('hits')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'acgnx') {
      const { response, text } = await fetchText(ACGNX_RSS + 'test', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'torrents_csv') {
      const { response, text } = await fetchText('https://torrents-csv.com/service/search?q=ubuntu&size=1', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('torrents')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'yts') {
      return await raceMirrors(
        YTS_APIS,
        async (base, mirrorSignal) => {
          const { response, text } = await fetchText(base + '?query_term=matrix&limit=1', { timeoutMs: HEALTH_TIMEOUT_MS, signal: mirrorSignal });
          if (!response.ok) throw new Error('HTTP ' + response.status);
          if (!text.includes('"data"')) throw new Error('响应格式异常');
          return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
        },
        signal,
        'YTS 不可用',
      );
    }
    if (id === 'bt4g') {
      const { response, text } = await fetchText(BT4G_RSS + 'ubuntu', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'solidtorrents') {
      let quotaHit = false;
      if (!sharedQuotaActive()) {
        try {
          return await raceMirrors(
            SOLIDTORRENTS_APIS,
            async (base, mirrorSignal) => {
              const { response, text } = await fetchText(base + '?q=ubuntu&category=all&sort=seeders', { timeoutMs: HEALTH_TIMEOUT_MS, signal: mirrorSignal });
              if (noteFreeTierResponse(response, text)) {
                quotaHit = true;
                throw new Error('SolidTorrents API 免费额度已用尽（429）');
              }
              if (!response.ok) throw new Error('HTTP ' + response.status);
              if (!text.includes('results')) throw new Error('响应格式异常');
              return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
            },
            signal,
            'SolidTorrents 不可用',
          );
        } catch (error) {
          if ((signal && signal.aborted) || isAbortError(error)) throw error;
          // 只有 free-tier 额度耗尽才改走 HTML；其它 API 错误保留真实原因。
          if (!quotaHit && !sharedQuotaActive()) throw error;
        }
      }
      return await raceMirrors(
        SOLIDTORRENTS_HTML,
        async (base, mirrorSignal) => {
          const url = base + '?q=ubuntu&sortBy=seeders&order=desc&page=1';
          const { response, text } = await fetchText(url, {
            timeoutMs: HEALTH_TIMEOUT_MS,
            signal: mirrorSignal,
            headers: { Accept: 'text/html,application/xhtml+xml' },
          });
          if (!response.ok) throw new Error('HTTP ' + response.status);
          parseSolidTorrentsHtml(text, response.url || url);
          return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用（HTML 回退）' };
        },
        signal,
        'SolidTorrents HTML 回退不可用',
      );
    }
    if (id === 'bangumi_moe') {
      const { response, text } = await fetchText(BANGUMI_MOE_API, {
        method: 'POST',
        body: JSON.stringify({ query: 'test', p: 1 }),
        timeoutMs: HEALTH_TIMEOUT_MS,
        signal,
        headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('torrents')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'mikan') {
      return await raceMirrors(
        MIKAN_RSS_URLS,
        async (base, mirrorSignal) => {
          const { response, text } = await fetchText(base + 'test', { timeoutMs: HEALTH_TIMEOUT_MS, signal: mirrorSignal });
          if (!response.ok) throw new Error('HTTP ' + response.status);
          if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
          return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
        },
        signal,
        '蜜柑计划不可用',
      );
    }
    if (id === 'tokyotosho') {
      // 两个镜像实测约 10–16s 才返回 RSS；健康探测与搜索共用慢源 15s 预算，
      // 否则 5s 会在真实可用的镜像上误报不可用。其余源仍用 5s。
      return await raceMirrors(
        TOKYOTOSHO_RSS_URLS,
        async (base, mirrorSignal) => {
          const { response, text } = await fetchText(base + 'test', { timeoutMs: SLOW_SOURCE_TIMEOUT_MS, signal: mirrorSignal });
          if (!response.ok) throw new Error('HTTP ' + response.status);
          if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
          return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
        },
        signal,
        'TokyoTosho 不可用',
      );
    }
    if (id === 'limetorrents') {
      const { response, text } = await fetchText(LIMETORRENTS_RSS + 'ubuntu/', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'torrentdownloads') {
      const { response, text } = await fetchText(TORRENTDOWNLOADS_RSS + 'ubuntu', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!/<rss[\s>]/i.test(text)) throw new Error('非 RSS 响应');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'bitsearch') {
      let quotaHit = false;
      if (!sharedQuotaActive()) {
        try {
          const { response, text } = await fetchText(BITSEARCH_API + '?q=ubuntu&page=1&limit=1&sort=seeders&order=desc', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
          if (noteFreeTierResponse(response, text)) {
            quotaHit = true;
            throw new Error('BitSearch API 免费额度已用尽（429）');
          }
          if (!response.ok) throw new Error('HTTP ' + response.status);
          if (!text.includes('"success"') || !text.includes('"results"')) throw new Error('响应格式异常');
          return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
        } catch (error) {
          if ((signal && signal.aborted) || isAbortError(error)) throw error;
          if (!quotaHit && !sharedQuotaActive()) throw error;
        }
      }
      const url = BITSEARCH_HTML + '?q=ubuntu&sortBy=seeders&order=desc&page=1';
      const { response, text } = await fetchText(url, {
        timeoutMs: HEALTH_TIMEOUT_MS,
        signal,
        headers: { Accept: 'text/html,application/xhtml+xml' },
      });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      parseBitSearchHtml(text, response.url || url);
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用（HTML 回退）' };
    }
    if (id === 'btgoogle') {
      const { response, text } = await fetchText(BTGOOGLE_API + '?q=ubuntu&sort=relevance&page=1', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('class="row"') && !text.includes('data-magnet=') && !text.includes('class="head"')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'animetosho') {
      const { response, text } = await fetchText(ANIMETOSHO_API + '?q=frieren&page=0', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('home_list_entry') && !text.toLowerCase().includes('animetosho')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'rutor') {
      const { response, text } = await fetchText(RUTOR_API + '/0/0/100/0/ubuntu', { timeoutMs: HEALTH_TIMEOUT_MS, signal });
      if (!response.ok) throw new Error('HTTP ' + response.status);
      if (!text.includes('class="gai"') && !text.includes('magnet:') && !text.includes('/torrent/')) throw new Error('响应格式异常');
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: '可用' };
    }
    if (id === 'btdig') {
      // 与搜索共用路由：Tor SOCKS 可用 → 官方 onion HTTP（curl --socks5-hostname）；
      // 否则保持 fetch→curl 回退（健康探测用更短预算），取回后仍按挑战页 / 原格式校验判定。
      const route = await resolveBtDigRoute(signal);
      const url = route.base + '/search?q=ubuntu&p=0';
      const text = route.socks
        ? await fetchBtDigPage(url, { signal, socks: route.socks, curlTimeoutMs: BTDIG_HEALTH_CURL_TIMEOUT_MS })
        : await fetchBtDigPage(url, {
          signal,
          fetchTimeoutMs: BTDIG_HEALTH_FETCH_TIMEOUT_MS,
          curlTimeoutMs: BTDIG_HEALTH_CURL_TIMEOUT_MS,
        });
      // 阶段38：与 Android probeBtdig 一致，直接复用搜索解析器判定：
      // 验证页 / 限流页 / 维护页 / 软 404 / 空正文都会抛错；真实结果块或显式 0 结果页才算可用。
      parseBtDigHtml(text, route.base);
      return { id, label: meta.label, ok: true, latencyMs: Date.now() - t0, detail: route.socks ? '官方 onion（Tor）' : '可用' };
    }
    return { id, label: meta.label, ok: false, latencyMs: Date.now() - t0, detail: '未知源' };
  } catch (error) {
    const info = classifyError(error, false);
    return { id, label: meta.label, ok: false, latencyMs: Date.now() - t0, detail: info.message };
  }
}

function healthDeadlineMessage(budgetMs) {
  // 默认 25000 → 「25 秒」；测试传入毫秒级短预算时保留小数（如 0.08 秒），文案始终含真实总预算秒数。
  const seconds = Math.round((budgetMs / 1000) * 1000) / 1000;
  return '健康检查超时（' + seconds + ' 秒总预算用尽）';
}

export async function checkSourcesHealth({ mirrors, signal, force = false, deadlineMs } = {}) {
  const list = parseMirrors(mirrors);
  const key = list.join(',');
  if (!force) {
    const hit = healthCache.get(key);
    if (hit && hit.expires > Date.now()) return hit.value;
  }

  const budget = Number.isFinite(Number(deadlineMs)) && Number(deadlineMs) > 0
    ? Number(deadlineMs)
    : HEALTH_DEADLINE_MS;

  // 内部 controller 同时承接「总预算到点」与「调用方取消」：fetch / curl / 镜像竞速都只认它的 signal。
  // 这样调用方取消会经 onCallerAbort 传播到内部 signal，deadline 也能中止所有已发起的探测。
  const controller = new AbortController();
  const startedAt = Date.now();
  const completed = new Array(SOURCE_META.length);
  let deadlineTimer = null;
  let deadlineHit = false;
  let deadlineSnapshot = null;
  let resolveCancel = null;
  const CANCEL = Symbol('health-cancel');
  const cancelPromise = new Promise((resolve) => { resolveCancel = resolve; });

  const abortInternal = () => {
    try {
      controller.abort(signal && signal.reason);
    } catch {
      try { controller.abort(); } catch { /* ignore */ }
    }
  };
  const onCallerAbort = () => {
    abortInternal();
    if (resolveCancel) resolveCancel(CANCEL);
  };

  if (signal) {
    if (signal.aborted) {
      abortInternal();
      resolveCancel(CANCEL);
    } else {
      signal.addEventListener('abort', onCallerAbort, { once: true });
    }
  }

  // 探测结果只写入内部 completed；到点返回的是快照，后台收尾的探测既不能改写已返回数组，也不会触碰 healthCache。
  const work = mapLimit(SOURCE_META, AGGREGATE_CONCURRENCY, async (meta, index) => {
    const result = await probeOneHealth(meta, list, controller.signal);
    completed[index] = result;
    return result;
  }, controller.signal);
  // deadline / 取消后不再有人等待 work；显式吞掉潜在拒绝，避免 unhandledRejection。
  work.catch(() => {});

  const deadlinePromise = new Promise((resolve) => {
    deadlineTimer = setTimeout(() => {
      deadlineTimer = null;
      if (deadlineHit) return;
      deadlineHit = true;
      // 先快照再中止：到点这一刻之前已完成的探测保留真实结果，之后才落定的结果一律不算完成。
      deadlineSnapshot = completed.slice();
      abortInternal();
      resolve(null);
    }, budget);
  });

  let winner = null;
  try {
    // 必选 race：即使某个探测完全不响应 abort，到点也立即返回，不等待 work 自然结束。
    winner = await Promise.race([work, deadlinePromise, cancelPromise]);
  } finally {
    if (deadlineTimer !== null) { clearTimeout(deadlineTimer); deadlineTimer = null; }
    if (signal) signal.removeEventListener('abort', onCallerAbort);
    resolveCancel = null;
  }

  // 调用方取消：给在途探测一个很短的收尾宽限期，之后仍缺失的条目按「已取消」占位（沿用原有取消语义）。
  let cancelSnapshot = null;
  if (!deadlineHit && winner === CANCEL) {
    await waitAtMost(work, HEALTH_CANCEL_GRACE_MS);
    cancelSnapshot = completed.slice();
  }

  const aborted = !!(signal && signal.aborted);
  const snapshot = deadlineHit
    ? (deadlineSnapshot || [])
    : (cancelSnapshot || winner || completed);
  // 保持 SOURCE_META 原顺序与 22 条完整长度；已完成探测保留真实结果，未完成项给出占位。
  let partial = deadlineHit;
  const sources = SOURCE_META.map((meta, index) => {
    const hit = snapshot[index];
    if (hit) return hit;
    partial = true;
    if (deadlineHit) {
      return {
        id: meta.id,
        label: meta.label,
        ok: false,
        latencyMs: Math.max(0, Date.now() - startedAt),
        detail: healthDeadlineMessage(budget),
        timeout: true,
      };
    }
    return {
      id: meta.id,
      label: meta.label,
      ok: false,
      latencyMs: Math.max(0, Date.now() - startedAt),
      detail: '已取消',
    };
  });

  const value = {
    checkedAt: new Date().toISOString(),
    mirrors: list,
    sources,
    partial,
    timedOut: deadlineHit,
    deadlineMs: budget,
  };
  if (aborted) value.aborted = true;
  // 只缓存「22 条全部按时完成且调用方未取消」的完整报告；partial / deadline / aborted 一律不写缓存。
  if (!deadlineHit && !aborted && !partial) {
    healthCache.set(key, { expires: Date.now() + HEALTH_CACHE_TTL_MS, value });
  }
  return value;
}
