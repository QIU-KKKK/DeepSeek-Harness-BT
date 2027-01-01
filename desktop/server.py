#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""BT搜索本地聚合服务。

只依赖 Python 标准库：
  * 在 127.0.0.1 上提供静态页面（index.html）
  * 提供 /api/search 聚合多个 BT 资源数据源

服务端抓取上游，因此不受浏览器跨域限制。只监听回环地址，不对外暴露。
"""

import base64
import contextlib
import csv
import gzip
import http.client
import http.cookiejar
import http.server
import io
import json
import os
import queue
import re
import select
import shutil
import socket
import zlib
import subprocess
import sys
import threading
import time
import unicodedata
import urllib.parse
import urllib.request
import urllib.error
import webbrowser
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor, wait as futures_wait
from datetime import datetime, timezone
from html import unescape as html_unescape

# 冻结（PyInstaller）时资源从 _MEIPASS 读取，日志写到 exe 同目录；开发态用脚本同目录
_IS_FROZEN = bool(getattr(sys, 'frozen', False))
if _IS_FROZEN:
    ROOT = getattr(sys, '_MEIPASS', '')
    _EXE_DIR = os.path.dirname(os.path.abspath(sys.executable))
    LOG_FILE = os.path.join(_EXE_DIR, 'error.log')
else:
    ROOT = os.path.dirname(os.path.abspath(__file__))
    LOG_FILE = os.path.join(ROOT, 'error.log')
INDEX_FILE = os.path.join(ROOT, 'index.html')
TIMEOUT = 10
# TokyoTosho 双镜像实测约 10–16s 才返回 RSS：搜索与探测单独使用 15s 慢源预算，
# 其它来源搜索仍用默认 TIMEOUT=10s、健康探测仍用 PROBE_TIMEOUT=5s。
SLOW_SOURCE_TIMEOUT = 15
# 聚合搜索总体等待预算：单次 urllib 和 curl 回退共享截止时间，
# 为磁力猫多页/多镜像与可重试错误的一次短退避重试留出余量。
# 超出预算仍未完成的源记「请求超时」，已到达的结果照常返回。
AGGREGATE_WAIT = TIMEOUT + 10  # 20s
# 限流/服务暂不可用错误只重试一次，重试前的短退避（秒）
RETRY_BACKOFF_SECONDS = 0.4
# 阶段 78：镜像竞速的总等待上限（仅作防无限挂起的兜底）。
# 取 60s 留出余量，不截断正常慢镜像（搜索 20s / 测速 18s 的预算会先到）。
MIRROR_WAIT_TIMEOUT = AGGREGATE_WAIT * 3  # 60s
USER_AGENT = ('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 '
              '(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36')

TYPE_ENUM = ['动画', '漫画', '音乐', '电影', '剧集', '日剧', 'RAW', '合集', '特摄', '游戏', '其他']
# Anime Garden 上游只接受这几个 types 枚举；电影/剧集是桌面端的合并/筛选类型，
# 不能透传（否则上游会报错或返回空），应省略 types 后由 search() 的后置过滤处理。
ANIMES_UPSTREAM_TYPES = frozenset([
    '动画', '漫画', '音乐', '日剧', 'RAW', '合集', '特摄', '游戏', '其他',
])

# 心跳：页面每 5s ping 一次；浏览器关闭后一段时间自动退出，避免留下隐藏常驻进程
_PING_STATE = {'seen': False, 'last': time.time()}
_PING_TIMEOUT = 300

# 进程内结果缓存：(source,q,typ,mode) -> (expire_ts, payload)
_CACHE = {}
_CACHE_TTL = 120
_CACHE_MAX = 256
_CACHE_LOCK = threading.Lock()

# 并发上限：一次 search() 会开最多 21 个抓取线程；不设上限时，多标签页 / 连点 / 失败重试
# 会成倍堆积线程（长时间运行会拖垮本机）。拿不到槽位时直接返回友好错误，不无限排队。
_SEARCH_SLOTS = threading.BoundedSemaphore(6)
_SEARCH_SLOT_WAIT = 2.0
# 相同参数的并发搜索合并（single-flight）：冷缓存下双击 / 多端同时发起只真正抓取一次。
_INFLIGHT = {}
_INFLIGHT_LOCK = threading.Lock()
_INFLIGHT_WAIT = AGGREGATE_WAIT + 5
# 一键测速会并发开 21 个线程；单独限 2 路，连点时不至于越堆越多。
_PROBE_SLOTS = threading.BoundedSemaphore(2)
_PROBE_SLOT_WAIT = 1.0


def _busy_payload(source):
    """并发槽位已满时返回的负载：仍走 HTTP 200，errors 里说明原因，前端按部分失败处理。"""
    return {'results': [],
            'errors': [{'source': source or 'all', 'message': '服务繁忙，请稍后重试'}],
            'total': None, 'maxPage': None, 'offset': 0,
            'limit': CLM_DEFAULT_LIMIT, 'returned': 0,
            'page': None, 'pages': None}


def _probe_busy_payload():
    """测速并发槽位已满时的负载：前端 runSourceProbe 见到 ok:false / error 会走失败提示。"""
    return {'ok': False, 'busy': True, 'error': '服务繁忙，请稍后重试',
            'checkedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
            'sources': []}


def cache_get(key):
    with _CACHE_LOCK:
        hit = _CACHE.get(key)
        if hit and hit[0] > time.time():
            return hit[1]
        if hit:
            _CACHE.pop(key, None)
        return None


def cache_put(key, payload):
    now = time.time()
    with _CACHE_LOCK:
        expired = [k for k, v in _CACHE.items() if v[0] <= now]
        for k in expired:
            _CACHE.pop(k, None)
        while len(_CACHE) >= _CACHE_MAX and key not in _CACHE:
            oldest = min(_CACHE, key=lambda k: _CACHE[k][0])
            _CACHE.pop(oldest, None)
        _CACHE[key] = (now + _CACHE_TTL, payload)


def fatal(msg):
    """致命错误：写日志并弹窗（windowed 模式下无控制台），然后退出。"""
    try:
        with open(LOG_FILE, 'a', encoding='utf-8') as fh:
            fh.write('%s  %s\n' % (time.strftime('%Y-%m-%d %H:%M:%S'), msg))
    except OSError:
        pass
    try:
        import ctypes
        ctypes.windll.user32.MessageBoxW(0, msg, 'BT搜索', 0x10)  # MB_ICONERROR
    except Exception:
        pass
    os._exit(1)


# --------------------------------------------------------------------------
# 基础工具
# --------------------------------------------------------------------------

def _decompress_body(data, content_encoding):
    """按 Content-Encoding 解压 gzip/deflate；失败或未知编码时安全返回原始字节。"""
    if not data or not content_encoding:
        return data
    enc = str(content_encoding).strip().lower()
    try:
        if 'gzip' in enc:
            return gzip.decompress(data)
        if 'deflate' in enc:
            try:
                return zlib.decompress(data)
            except zlib.error:
                return zlib.decompress(data, -zlib.MAX_WBITS)
    except Exception:  # noqa: BLE001
        return data
    return data


# 聚合与镜像各自创建专用工作线程。嵌套请求只能缩短外层截止时间。
_request_scope = threading.local()


def _request_deadline(timeout):
    end = time.monotonic() + timeout
    return min(end, getattr(_request_scope, 'deadline', end))


def _remaining(deadline):
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise TimeoutError('请求超时')
    return remaining


@contextlib.contextmanager
def _socket_deadline(sock, deadline):
    """中断持续滴流的响应头或正文，避免跨线程 close 等待缓冲区锁。"""
    timer = None
    if isinstance(sock, socket.socket):
        def interrupt():
            try:
                sock.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass  # 刚好已读完并关闭

        timer = threading.Timer(_remaining(deadline), interrupt)
        timer.daemon = True
        timer.start()
    try:
        _remaining(deadline)
        yield
    except (OSError, http.client.HTTPException):
        _remaining(deadline)
        raise
    finally:
        if timer is not None:
            timer.cancel()
    _remaining(deadline)


def _read_body(resp, deadline, limit=None):
    raw = getattr(getattr(resp, 'fp', None), 'raw', None)
    with _socket_deadline(getattr(raw, '_sock', None), deadline):
        data = resp.read() if limit is None else resp.read(limit + 1)
    return data


# 仅两个完整 RSS 来源使用相同的字节上限。按原始地址识别，重定向后仍保留限制。
_LIME_RSS = 'https://www.limetorrents.lol/searchrss/'
_DOWNLOADS_RSS = 'https://www.torrentdownloads.pro/rss.xml?type=search&search='
_LIMITED_FEEDS = (_LIME_RSS, _DOWNLOADS_RSS)
_FEED_LIMIT = 4 * 1024 * 1024
_FEED_WIRE_LIMIT = _FEED_LIMIT + 64 * 1024


def _decode_feed(data, encoding):
    """压缩包必须完整且只有一段。按解压后上限加一字节读取，不截断成可解析的前缀。"""
    encoding = (encoding or '').strip().lower()
    if encoding in ('', 'identity'):
        if len(data) > _FEED_LIMIT:
            raise RuntimeError('非 RSS 响应')
        return data
    if len(data) > _FEED_WIRE_LIMIT or encoding not in ('gzip', 'deflate'):
        raise RuntimeError('非 RSS 响应')
    # deflate 兼容 zlib 包装及旧服务器的 raw DEFLATE；不退回到未解压的正文。
    windows = (31,) if encoding == 'gzip' else (15, -15)
    for bits in windows:
        decoder = zlib.decompressobj(bits)
        try:
            plain = decoder.decompress(data, _FEED_LIMIT + 1)
        except zlib.error:
            continue
        if (len(plain) <= _FEED_LIMIT and decoder.eof
                and not decoder.unused_data and not decoder.unconsumed_tail):
            return plain
        break
    raise RuntimeError('非 RSS 响应')


def _read_feed(resp, deadline):
    encoding = resp.headers.get('Content-Encoding', '').strip().lower()
    limit = _FEED_WIRE_LIMIT if encoding in ('gzip', 'deflate') else _FEED_LIMIT
    try:
        try:
            data = _read_body(resp, deadline, limit)
        except http.client.IncompleteRead:
            raise RuntimeError('非 RSS 响应') from None
        # HTTPResponse.read(n) 遇到提前 EOF 可能只返回部分数据而不抛 IncompleteRead。
        declared = resp.headers.get('Content-Length')
        if (declared is not None and not resp.headers.get('Transfer-Encoding')
                and str(declared).strip() != str(len(data))):
            raise RuntimeError('非 RSS 响应')
        return _decode_feed(data, encoding)
    finally:
        _remaining(deadline)


# 系统 getaddrinfo 无法强制取消。到期即放弃等待，仅解析线程继续占槽，
# 不排队积压新任务、不持有 socket，也不会用迟到的地址再发起连接。
_DNS_SLOTS = threading.BoundedSemaphore(24)


def _resolve_addresses(host, port, deadline):
    slots = _DNS_SLOTS
    if not slots.acquire(timeout=_remaining(deadline)):
        raise TimeoutError('请求超时')
    addresses = queue.Queue(maxsize=1)

    def resolve():
        try:
            _remaining(deadline)
            addresses.put((True, socket.getaddrinfo(host, port, 0, socket.SOCK_STREAM)))
        except Exception as exc:
            addresses.put((False, exc))
        finally:
            slots.release()

    try:
        threading.Thread(target=resolve, name='bt-dns', daemon=True).start()
    except Exception:
        slots.release()
        raise
    try:
        ok, result = addresses.get(timeout=_remaining(deadline))
    except queue.Empty:
        raise TimeoutError('请求超时') from None
    _remaining(deadline)
    if not ok:
        raise result
    return result


def _connect_address(address, timeout, source_address=None):
    deadline = _request_scope.open_deadline
    last = None
    for family, kind, proto, _, addr in _resolve_addresses(*address, deadline):
        sock = None
        try:
            sock = socket.socket(family, kind, proto)
            sock.settimeout(_remaining(deadline))
            if source_address:
                sock.bind(source_address)
            sock.connect(addr)
            sock.settimeout(_remaining(deadline))
            return sock
        except OSError as exc:
            if sock is not None:
                sock.close()
            _remaining(deadline)
            last = exc
    raise last or OSError('getaddrinfo returns an empty list')


class _DeadlineConnection:
    def connect(self):
        # http.client 保留原始主机名、代理 CONNECT、SNI 和证书校验。
        self._create_connection = _connect_address
        super().connect()

    def _tunnel(self):
        deadline = _request_scope.open_deadline
        with _socket_deadline(self.sock, deadline):
            super()._tunnel()
        self.sock.settimeout(_remaining(deadline))

    def getresponse(self):
        with _socket_deadline(self.sock, _request_scope.open_deadline):
            return super().getresponse()


class _HTTPConnection(_DeadlineConnection, http.client.HTTPConnection):
    pass


class _HTTPSConnection(_DeadlineConnection, http.client.HTTPSConnection):
    pass


class _HTTPHandler(urllib.request.HTTPHandler):
    def http_open(self, req):
        return self.do_open(_HTTPConnection, req)


class _HTTPSHandler(urllib.request.HTTPSHandler):
    def https_open(self, req):
        return self.do_open(_HTTPSConnection, req, context=self._context)


class _RedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        follow = super().redirect_request(req, fp, code, msg, headers, newurl)
        if follow is not None:
            # urllib 已设置 Connection: close，跳转时无需等待将被丢弃的正文。
            fp.close()
        return follow


def _build_opener(*handlers):
    return urllib.request.build_opener(_HTTPHandler(), _HTTPSHandler(), _RedirectHandler(), *handlers)


_SEARCH_OPENER = _build_opener()


def _urlopen(req, timeout, opener=None):
    # 重定向由同一线程、同一 opener 执行，沿用初次请求的截止时间。
    deadline = _request_deadline(timeout)
    _request_scope.open_deadline = deadline
    try:
        return (opener or _SEARCH_OPENER).open(req, timeout=_remaining(deadline))
    except (OSError, http.client.HTTPException):
        _remaining(deadline)
        raise
    finally:
        del _request_scope.open_deadline


def fetch(url, headers=None, timeout=TIMEOUT):
    """抓取 URL，返回 bytes。超时/HTTP 错误会抛异常。

    默认先用 urllib；TLS 握手失败（部分站点对 Python 的 OpenSSL 指纹不友好）时，
    若系统有 curl.exe 则回退到 curl（-L 跟随重定向）。
    """
    deadline = _request_deadline(timeout)
    hdrs = {'User-Agent': USER_AGENT, 'Accept': '*/*'}
    if headers:
        hdrs.update(headers)
    if not any(k.lower() == 'accept-encoding' for k in hdrs):
        hdrs['Accept-Encoding'] = 'gzip, deflate'
    req = urllib.request.Request(url, headers=hdrs)
    try:
        with _urlopen(req, timeout=_remaining(deadline)) as resp:
            if url.startswith(_LIMITED_FEEDS):
                return _read_feed(resp, deadline)
            return _decompress_body(_read_body(resp, deadline), resp.headers.get('Content-Encoding'))
    except urllib.error.HTTPError as exc:
        # 429 的响应体由额度识别逻辑读取，也要共用本次请求的预算。
        exc.body_deadline = deadline
        raise
    except urllib.error.URLError as exc:
        if 'handshake' not in str(exc).lower() and 'ssl' not in str(exc).lower():
            raise
        return _curl_fetch(url, hdrs, deadline)


def _curl_feed(cmd, kwargs, url, deadline):
    """沿用 TLS 回退的截止时间。curl 不解压；两种传输共用同一个有界解压器。"""
    # --fail 不下载错误页。元数据另留 256 字节；旧 curl 即使忽略未知长度的
    # --max-filesize，管道最多也只读取一个有限窗口。
    cmd.extend(['--fail', '--max-filesize', str(_FEED_WIRE_LIMIT),
                '--write-out', r'\n%{http_code}\n%header{content-encoding}'])
    budget = _FEED_WIRE_LIMIT + 256
    with subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, **kwargs) as proc:
        timer = threading.Timer(max(0, deadline - time.monotonic()), proc.kill)
        timer.daemon = True
        try:
            timer.start()
            packet = proc.stdout.read(budget + 1)
            if len(packet) > budget:
                raise RuntimeError('非 RSS 响应')
            code = proc.wait(timeout=_remaining(deadline))
        finally:
            timer.cancel()
            if proc.poll() is None:
                proc.kill()
            _remaining(deadline)
    if code == 28:
        raise TimeoutError('请求超时')
    if code not in (0, 18, 22, 63):
        raise RuntimeError('curl 抓取失败（exit %d）' % code)
    try:
        data, status, encoding = packet.rsplit(b'\n', 2)
        status = int(status)
    except ValueError:
        raise RuntimeError('非 RSS 响应') from None
    if status >= 400:
        raise urllib.error.HTTPError(url, status, 'HTTP %d' % status, {}, None)
    if code or not 200 <= status < 300:
        raise RuntimeError('非 RSS 响应')
    try:
        return _decode_feed(data, encoding.decode('ascii', 'replace'))
    finally:
        _remaining(deadline)


def _curl_fetch(url, hdrs, deadline, body_text=None):
    _remaining(deadline)
    curl = shutil.which('curl.exe') or shutil.which('curl')
    if not curl:
        raise RuntimeError('TLS 握手失败，且系统未提供 curl 回退')
    limited = url.startswith(_LIMITED_FEEDS)
    cmd = [curl, '-s', '-A', hdrs['User-Agent'], '-L']
    if not limited:
        cmd.append('--compressed')
    for k, v in hdrs.items():
        if k.lower() == 'user-agent':
            continue
        cmd += ['-H', '%s: %s' % (k, v)]
    if body_text is not None:
        cmd += ['-X', 'POST', '--data-binary', body_text]
    kwargs = {}
    if os.name == 'nt':
        # 窗口化应用（无控制台）spawn console 程序时，必须显式隐藏，
        # 否则每次搜索都会弹出一个命令提示符窗口。
        kwargs['creationflags'] = getattr(subprocess, 'CREATE_NO_WINDOW', 0x08000000)
        si = subprocess.STARTUPINFO()
        si.dwFlags |= subprocess.STARTF_USESHOWWINDOW
        si.wShowWindow = subprocess.SW_HIDE
        kwargs['startupinfo'] = si
    # curl 把 0 解释为无限时，毫秒以下由更短的子进程等待预算兜底。
    remaining = _remaining(deadline)
    cmd += ['--max-time', '%.3f' % (max(1, int(remaining * 1000)) / 1000), url]
    try:
        if limited:
            return _curl_feed(cmd, kwargs, url, deadline)
        proc = subprocess.run(cmd, capture_output=True, timeout=_remaining(deadline),
                              check=False, **kwargs)
    except subprocess.TimeoutExpired:
        raise TimeoutError('请求超时') from None
    if proc.returncode != 0:
        raise RuntimeError('curl 抓取失败（exit %d）' % proc.returncode)
    return proc.stdout


def fetch_first(urls, fn=None, validator=None, timeout=None):
    """并发请求多个镜像 URL，返回第一个成功且通过 validator 的结果。

    使用 daemon 线程 + queue.Queue，任一成功立即返回，不等待失败或慢速线程。
    全部失败则抛出最后一个异常。
    阶段 78：所有镜像都未在 timeout（默认 MIRROR_WAIT_TIMEOUT）内给出结果时
    抛出「镜像请求超时…」，避免 DNS 挂起等无法被 socket 超时打断的镜像永久
    占住调用方线程（搜索/测速的线程池 worker 会随各自预算结束而退出）。
    """
    url_list = list(urls)
    if not url_list:
        raise RuntimeError('无可用镜像 URL')
    if fn is None:
        fn = fetch
    wait_budget = MIRROR_WAIT_TIMEOUT if timeout is None else max(0.0, float(timeout))
    deadline = _request_deadline(wait_budget)
    q = queue.Queue()

    def worker(u):
        _request_scope.deadline = deadline
        try:
            _remaining(deadline)
            res = fn(u)
            if validator is not None and not validator(res):
                raise RuntimeError('响应校验未通过')
            q.put((True, res))
        except Exception as exc:  # noqa: BLE001
            q.put((False, exc))

    for u in url_list:
        if time.monotonic() >= deadline:
            raise RuntimeError('镜像请求超时（%g 秒内无镜像成功响应）' % wait_budget)
        threading.Thread(target=worker, args=(u,), daemon=True).start()

    last_exc = None
    for _ in range(len(url_list)):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise RuntimeError('镜像请求超时（%g 秒内无镜像成功响应）' % wait_budget)
        try:
            ok, val = q.get(timeout=remaining)
        except queue.Empty:
            raise RuntimeError('镜像请求超时（%g 秒内无镜像成功响应）' % wait_budget)
        if ok:
            return val
        last_exc = val
    raise last_exc if last_exc is not None else RuntimeError('所有镜像均不可用')


def fetch_json(url, timeout=TIMEOUT):
    return json.loads(fetch(url, timeout=timeout).decode('utf-8', 'ignore'))


def fetch_json_post(url, payload, timeout=TIMEOUT):
    """发送 JSON POST 并解析响应（Knaben 等只接受 POST 的接口）。"""
    deadline = _request_deadline(timeout)
    body_text = json.dumps(payload)  # ensure_ascii=True：请求体为纯 ASCII
    headers = {
        'User-Agent': USER_AGENT,
        'Accept': 'application/json',
        'Accept-Encoding': 'gzip, deflate',
        'Content-Type': 'application/json',
    }
    req = urllib.request.Request(url, data=body_text.encode('utf-8'),
                                 headers=headers, method='POST')
    try:
        with _urlopen(req, timeout=_remaining(deadline)) as resp:
            raw = _decompress_body(_read_body(resp, deadline), resp.headers.get('Content-Encoding'))
            return json.loads(raw.decode('utf-8', 'ignore'))
    except urllib.error.URLError as exc:
        if 'handshake' not in str(exc).lower() and 'ssl' not in str(exc).lower():
            raise
        raw = _curl_fetch(url, headers, deadline, body_text=body_text)
        return json.loads(raw.decode('utf-8', 'ignore'))


# 阶段 35 标题统一空白（与插件 normalizeTitle、桌面 index.html normalizeTitleText、Android 一致）：
# 去除首尾 Unicode White_Space，并把连续空白折叠为单个 ASCII 空格。只作用于标题字段和本地构造磁力的 dn。
_TITLE_WS_RE = re.compile(r'[\t\n\v\f\r \u0085\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000]+')


def normalize_title(value):
    text = _TITLE_WS_RE.sub(' ', '' if value is None else str(value))
    return text.strip(' ')


def magnet_of(info_hash, name=''):
    info_hash = _normalize_info_hash(info_hash)
    if not info_hash:
        return None
    m = 'magnet:?xt=urn:btih:' + str(info_hash)
    # 阶段 35：本地构造的 dn 使用规范标题；上游自带的完整 magnet 不经过这里、保持原样。
    clean_name = normalize_title(name)
    if clean_name:
        m += '&dn=' + urllib.parse.quote(clean_name)
    return m


def item(source, title, **kw):
    """构造统一结果条目。"""
    row = {
        'id': kw.get('id') or (source + ':' + str(abs(hash(title)) & 0xFFFFFFFF)),
        'title': normalize_title(title),
        'source': source,
        'type': kw.get('type') or '其他',
        'size': kw.get('size') if isinstance(kw.get('size'), int) else _int_or_none(kw.get('size')),
        'createdAt': kw.get('createdAt'),
        'magnet': kw.get('magnet'),
        'torrent': kw.get('torrent'),
        'href': kw.get('href'),
        'seeders': _peer_count(kw.get('seeders')),
        'leechers': _peer_count(kw.get('leechers')),
        'publisher': kw.get('publisher') or '',
        'provider': kw.get('provider') or '',
        'infoHash': kw.get('infoHash'),
        'fileCount': kw.get('fileCount'),
        'format': kw.get('format'),
    }
    _apply_resource_identity(row)
    return row


def _int_or_none(v):
    try:
        return int(v)
    except (TypeError, ValueError):
        return None


PEER_COUNT_MAX = 10000000


def _peer_count(v):
    """归一化做种/下载数：只接受 0..PEER_COUNT_MAX 的整数；负数、~2^32 溢出、
    非数值、NaN/Inf 一律按未知（None），0 保留。"""
    if isinstance(v, bool) or v is None:
        return None
    if isinstance(v, int):
        n = v
    elif isinstance(v, float):
        if v != v or not v.is_integer():  # NaN / Inf / 小数
            return None
        n = int(v)
    elif isinstance(v, str):
        s = v.strip()
        if not s:
            return None
        try:
            n = int(s)
        except ValueError:
            try:
                f = float(s)
            except ValueError:
                return None
            if f != f or not f.is_integer():
                return None
            n = int(f)
    else:
        return None
    if n < 0 or n > PEER_COUNT_MAX:
        return None
    return n


def _sanitize_peer_row(row):
    """就地清洗单条结果的 seeders/leechers；不存在这两个键时不新增，其它字段不动。"""
    if isinstance(row, dict):
        if 'seeders' in row:
            row['seeders'] = _peer_count(row.get('seeders'))
        if 'leechers' in row:
            row['leechers'] = _peer_count(row.get('leechers'))
    return row


def _sanitize_peer_payload(payload):
    """输出前再次清洗 results 中所有 peer 计数，防止旧缓存或旁路构造的异常值泄漏。"""
    if isinstance(payload, dict) and isinstance(payload.get('results'), list):
        for row in payload['results']:
            _sanitize_peer_row(row)
    return payload


def _iso_from_unix(v):
    n = _int_or_none(v)
    if not n:
        return None
    try:
        return time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime(n))
    except (OverflowError, OSError, ValueError):
        return None


# --------------------------------------------------------------------------
# 各数据源适配器
# --------------------------------------------------------------------------

def src_animes(q, typ, page, mode='broad'):
    # 精确/广泛统一用 search 取回候选，再由 search() 的通用后置过滤做 AND（精准）
    url = ('https://api.animes.garden/resources?search=%s&limit=50&page=%d'
           % (urllib.parse.quote(q), page))
    # 仅透传上游白名单枚举；电影/剧集/非法值不带 types=，避免上游报错，交给后置过滤。
    if typ in ANIMES_UPSTREAM_TYPES:
        url += '&types=' + urllib.parse.quote(typ)
    data = fetch_json(url)
    out = []
    for r in data.get('resources') or []:
        pub = r.get('publisher') or {}
        # 阶段 35：发布者优先 fansub.name（去空白后非空），否则 publisher.name，否则空串；
        # 与插件 searchAnimeGarden / Android 目标一致。真实样本 fansub.name=喵萌奶茶屋。
        fansub = r.get('fansub') or {}
        fansub_name = str(fansub.get('name') or '').strip() if isinstance(fansub, dict) else ''
        publisher_name = str(pub.get('name') or '').strip() if isinstance(pub, dict) else ''
        provider = str(r.get('provider') or '').strip().lower()
        out.append(item(
            'animes', r.get('title'),
            id='animes:' + str(r.get('id')),
            type=r.get('type') or '其他',
            size=r.get('size'),
            createdAt=r.get('createdAt'),
            magnet=r.get('magnet'),
            href=r.get('href'),
            publisher=fansub_name or publisher_name or '',
            provider=provider,
            infoHash=r.get('infoHash') or r.get('hash'),
        ))
    return out


def src_tpb(q, typ, page, mode='broad'):
    if not re.search(r'[A-Za-z0-9]', q or ''):
        return []
    url = 'https://apibay.org/q.php?q=%s&cat=0' % urllib.parse.quote(q)
    data = fetch_json(url)
    if not isinstance(data, list):
        return []
    stop = {'1080p', '720p', '2160p', '4k', 'x264', 'x265', 'hevc', 'h264',
            'h265', 'webrip', 'webdl', 'bdrip', 'mp4', 'mkv', 'aac', 'hdr', '10bit'}
    tokens = [t for t in re.split(r'\s+', unicodedata.normalize('NFKC', q or '').lower()) if t]
    core_tokens = [t for t in tokens if t not in stop] or tokens
    out = []
    for r in data:
        if str(r.get('id')) == '0':
            continue  # 无结果占位
        # apibay 标题可能带 HTML/XML 实体（真实样例 `...-R&amp;H`）：先解码一次，再用于展示、类型与磁力 dn。
        name = html_unescape(r.get('name') or '')
        norm_name = unicodedata.normalize('NFKC', name).lower()
        if core_tokens and not any(t in norm_name for t in core_tokens):
            continue
        info_hash = r.get('info_hash') or ''
        out.append(item(
            'tpb', name,
            id='tpb:' + str(r.get('id')),
            type=_tpb_type(r.get('category'), name),
            size=r.get('size'),
            createdAt=_iso_from_unix(r.get('added')),
            magnet=r.get('magnet') or magnet_of(info_hash, name),
            href='https://thepiratebay.org/description.php?id=' + str(r.get('id')),
            seeders=_int_or_none(r.get('seeders')),
            leechers=_int_or_none(r.get('leechers')),
            publisher=r.get('username') or '',
            infoHash=info_hash,
            fileCount=_int_or_none(r.get('num_files')),
        ))
    return out


# 两个站点有时在完整文档后额外附一段内联脚本。只在末尾有限窗口内匹配，
# 不解读脚本内容，不将脚本中的 item 传给 XML 解析器，也不放宽其它来源。
_RSS_SCRIPT_LIMIT = 8192
_RSS_END = re.compile(r'</rss[ \t\r\n]*>\Z')
_RSS_INLINE_SCRIPT = re.compile(
    r"""<script(?:\s+type\s*=\s*(?:"text/javascript"|'text/javascript'))?\s*>"""
    r'(?:(?!</?script\b).)*</script\s*>\Z',
    re.ASCII | re.IGNORECASE | re.DOTALL,
)


def _rss_without_inline_script(text):
    if _RSS_END.search(text):
        return text
    trailer = _RSS_INLINE_SCRIPT.search(text, max(0, len(text) - _RSS_SCRIPT_LIMIT))
    if trailer is None or len(trailer.group().encode('utf-16-le')) > 2 * _RSS_SCRIPT_LIMIT:
        raise RuntimeError('非 RSS 响应')
    document = text[:trailer.start()].rstrip()
    if not _RSS_END.search(document):
        raise RuntimeError('非 RSS 响应')
    return document


class _RssTreeBuilder(ET.TreeBuilder):
    """解析器在遇到真正的文档类型声明时停止，不误判 CDATA 内的同名字面文本。"""
    def __init__(self):
        super().__init__()
        self._depth = 0

    def start(self, tag, attrs):
        self._depth += 1
        if self._depth > 128:
            raise ET.ParseError('RSS 超出嵌套层级')
        return super().start(tag, attrs)

    def end(self, tag):
        self._depth -= 1
        return super().end(tag)

    def doctype(self, name, pubid, system):
        raise ET.ParseError('不接受 RSS DTD')


def _is_single_channel_feed(root):
    if len(root) != 1 or root[0].tag != 'channel':
        return False
    channel = root[0]
    for parent in root.iter():
        # RSS / channel 是元素容器；标题、描述等字段自身仍可含文本。
        if parent is root or parent is channel:
            if (parent.text or '').strip() or any((child.tail or '').strip() for child in parent):
                return False
        for child in parent:
            if child is channel:
                continue
            tag = child.tag.rpartition('}')[2].lower()
            if tag in ('rss', 'channel', 'html', 'head', 'body', 'script', 'error'):
                return False
            if tag == 'item' and (parent is not channel or child.tag != 'item'):
                return False
    return True


def _search_rss_root(url, timeout=None, *, allow_inline_script=False):
    raw = fetch(url) if timeout is None else fetch(url, timeout=timeout)
    if allow_inline_script and len(raw) > _FEED_LIMIT:
        raise RuntimeError('非 RSS 响应')
    text = raw.decode('utf-8-sig', 'replace').strip()
    if allow_inline_script:
        text = _rss_without_inline_script(text)
    try:
        parser = ET.XMLParser(target=_RssTreeBuilder()) if allow_inline_script else None
        root = ET.fromstring(text, parser=parser)
    except ET.ParseError:
        raise RuntimeError('非 RSS 响应') from None
    if root.tag != 'rss' or root.find('channel') is None:
        raise RuntimeError('非 RSS 响应')
    if allow_inline_script and not _is_single_channel_feed(root):
        raise RuntimeError('非 RSS 响应')
    return root


def src_nyaa(q, typ, page, mode='broad'):
    url = 'https://nyaa.si/?page=rss&q=%s&c=0_0&f=0' % urllib.parse.quote(q)
    root = _search_rss_root(url)
    ns = '{https://nyaa.si/xmlns/nyaa}'
    out = []
    for el in root.iter('item'):
        title = el.findtext('title') or ''
        guid = el.findtext('guid') or ''
        hash_v = el.findtext(ns + 'infoHash') or ''
        cat = el.findtext(ns + 'categoryId') or ''
        out.append(item(
            'nyaa', title,
            id='nyaa:' + (guid.rsplit('/', 1)[-1] or title),
            type=_nyaa_type(cat, title),
            size=_parse_size(el.findtext(ns + 'size')),
            createdAt=_rfc822_to_iso(el.findtext('pubDate')),
            magnet=magnet_of(hash_v, title) if hash_v else None,
            torrent=(el.findtext('link') or None),
            href=guid or None,
            seeders=_int_or_none(el.findtext(ns + 'seeders')),
            leechers=_int_or_none(el.findtext(ns + 'leechers')),
            infoHash=hash_v or None,
        ))
    return out


def _dmhy_category_text(el):
    """读取 RSS item 的 <category> 文本。实测 DMHY RSS 为 UTF-8、category 无命名空间前缀、
    正文在 CDATA 中并带 domain 属性；这里忽略命名空间/属性并合并多个 category。"""
    parts = []
    for child in el:
        if not isinstance(child.tag, str):
            continue
        if child.tag.rsplit('}', 1)[-1] != 'category':
            continue
        text = (child.text or '').strip()
        if text:
            parts.append(text)
    return ' '.join(parts)


def src_dmhy(q, typ, page, mode='broad'):
    url = ('https://www.dmhy.org/topics/rss/rss.xml?keyword=%s'
           % urllib.parse.quote(q))
    root = _search_rss_root(url)
    out = []
    for el in root.iter('item'):
        title = el.findtext('title') or ''
        # <author> 文本即发布者（与插件 parseDmhyRss / Android 一致）。
        author = (el.findtext('author') or '').strip()
        category = _dmhy_category_text(el)
        link = el.findtext('link') or ''
        guid = el.findtext('guid') or ''
        enclosure = el.find('enclosure')
        enc_url = ((enclosure.get('url') or '').strip()
                   if enclosure is not None else '')
        # 阶段 34：与插件 parseDmhyRss / Android DmhyParser 一致，读取 enclosure length；
        # 真实 RSS 常把 length 填成 "1" 占位，仅 >1024 才视为有效体积，否则 None。
        enc_bytes = _int_or_none(enclosure.get('length')) if enclosure is not None else None
        size = enc_bytes if enc_bytes is not None and enc_bytes > 1024 else None
        # 阶段 33：与插件 parseDmhyRss / Android 同语义。
        # enclosure 是磁力：magnet 保留原始值（含 dn / tracker），torrent 为 None；
        # 否则 torrent 保留 enclosure URL，magnet 按 hash 生成（hash 不可取则 None）。
        magnet_raw = enc_url if enc_url.lower().startswith('magnet:?') else None
        torrent = None if magnet_raw else (enc_url or None)
        info_hash = _info_hash_of(magnet_raw or enc_url)
        magnet = magnet_raw or (magnet_of(info_hash, title) if info_hash else None)
        out.append(item(
            'dmhy', title,
            id='dmhy:' + (guid.rsplit('/', 1)[-1] or title),
            type=_dmhy_type(category, title),
            size=size,
            createdAt=_rfc822_to_iso(el.findtext('pubDate')),
            magnet=magnet,
            torrent=torrent,
            href=link or None,
            publisher=author,
            infoHash=info_hash,
        ))
    return out


# EZTV 本地匹配规则（与插件 sources.js `eztvQueryMatches` 逐条一致，Android 同步）：
# 1. NFKC + lowercase 后按 Unicode 字母/数字连续段切分 token（标点/点/连字符/括号都是分隔）。
# 2. 停用词仅在查询还有其它内容词时忽略；全部是停用词时按普通词处理。
# 3. 年份、季、集、技术规格是 HARD 强约束，其余为 SOFT 片名内容词。
# 4. 普通 Latin/数字 token 与标题 token 精确相等（不做子串匹配，避免 us→house、the→other）；
#    含 CJK 的 token 用标题归一化字符串 includes；季/集 token 允许季集前缀匹配。
# 5. broad 忽略英文虚词但要求全部内容词命中（与 precise 在本地 matcher 内一致，避免 soft OR 噪声）；
#    precise 仍经全局逐词字面过滤；空查询/无 token 返回 true。
_EZTV_STOP_WORDS = frozenset((
    'the', 'a', 'an', 'of', 'and', 'or', 'to', 'in', 'on', 'at', 'for', 'from', 'with', 'by',
    'vs', 'v', 'feat', 'ft',
))
_EZTV_HARD_TAGS = frozenset((
    '480p', '576p', '720p', '1080p', '1080i', '2160p', '4k', 'uhd', 'hdr', 'hdr10', 'dv', 'dovi',
    'x264', 'x265', 'h264', 'h265', 'hevc', 'ac3', 'avc', 'av1', '10bit', '8bit', 'web', 'webrip',
    'webdl', 'bluray', 'bdrip', 'bdremux', 'remux', 'hdtv', 'dvdrip', 'aac', 'eac3', 'dts',
    'truehd', 'atmos', 'mp4', 'mkv', 'avi', 'flac', 'mp3', 'proper', 'repack', 'extended',
    'unrated', 'internal', 'dl',
))
_EZTV_TOKEN_RE = re.compile(r'[^\W_]+', re.UNICODE)
_EZTV_YEAR_RE = re.compile(r'^(19|20)\d{2}$')
_EZTV_SEASON_RE = re.compile(r'^s\d{1,2}$')
_EZTV_EPISODE_RE = re.compile(r'^s\d{1,2}e\d{1,3}$')
_EZTV_X_EPISODE_RE = re.compile(r'^\d{1,2}x\d{1,2}$')
_EZTV_CJK_RE = re.compile('[\u3400-\u9fff\u3040-\u30ff\uac00-\ud7af]')


def _eztv_tokens(text):
    normalized = unicodedata.normalize('NFKC', '' if text is None else str(text)).lower()
    return normalized, _EZTV_TOKEN_RE.findall(normalized)


def _eztv_is_hard_token(tok):
    return bool(_EZTV_YEAR_RE.match(tok)
                or _EZTV_SEASON_RE.match(tok)
                or _EZTV_EPISODE_RE.match(tok)
                or _EZTV_X_EPISODE_RE.match(tok)
                or tok in _EZTV_HARD_TAGS)


def _eztv_token_matches(qtok, title_tokens, title_set, normalized_title):
    if _EZTV_CJK_RE.search(qtok):
        return qtok in normalized_title
    if _EZTV_SEASON_RE.match(qtok):
        return qtok in title_set or any(t.startswith(qtok + 'e') for t in title_tokens)
    if _EZTV_EPISODE_RE.match(qtok) or _EZTV_X_EPISODE_RE.match(qtok):
        return qtok in title_set or any(t.startswith(qtok) for t in title_tokens)
    return qtok in title_set


def _eztv_match(title, q, mode='broad'):
    _, raw_tokens = _eztv_tokens(q)
    if not raw_tokens:
        return True
    seen = set()
    deduped = []
    for tok in raw_tokens:
        if tok in seen:
            continue
        seen.add(tok)
        deduped.append(tok)
    if any(tok not in _EZTV_STOP_WORDS for tok in deduped):
        tokens = [tok for tok in deduped if tok not in _EZTV_STOP_WORDS]
    else:
        tokens = deduped
    if not tokens:
        return True
    normalized_title, title_tokens = _eztv_tokens(title)
    title_set = set(title_tokens)

    def matches(tok):
        return _eztv_token_matches(tok, title_tokens, title_set, normalized_title)

    # broad 忽略英文虚词但要求全部内容词命中，避免 soft OR 噪声（如 The Last Ship 仅因 last 混入）；
    # precise 仍经全局逐词字面过滤；未知 mode 按 broad 处理，同样要求全部内容词命中。
    return all(matches(tok) for tok in tokens)


def src_eztv(q, typ, page, mode='broad'):
    # EZTV API 不支持关键词检索：取最新列表后用统一 token 规则本地过滤
    url = 'https://eztvx.to/api/get-torrents?limit=100&page=1'
    data = fetch_json(url)
    out = []
    for t in data.get('torrents') or []:
        title = t.get('title') or t.get('filename') or ''
        if not _eztv_match(title, q, mode):
            continue
        out.append(item(
            'eztv', title,
            id='eztv:' + str(t.get('id')),
            type='剧集',
            size=t.get('size_bytes'),
            createdAt=_iso_from_unix(t.get('date_released_unix')),
            magnet=t.get('magnet_url'),
            href='https://eztvx.to/ep/%s/' % t.get('id'),
            seeders=_int_or_none(t.get('seeds')),
            leechers=_int_or_none(t.get('peers')),
            publisher='EZTV',
            infoHash=t.get('hash'),
        ))
    return out


# ---- Knaben：聚合多站点的元搜索，POST JSON，按做种数倒序 ----
def _normalize_knaben_provider(origin):
    """与插件 normalizeKnabenProvider 对齐：cachedOrigin（或 origin）→ 子站标签；
    pirate/tpb → tpb、1337x、nyaa、rutracker、yts、eztv；其余清理非字母数字并小写；
    空/空白/清洗后为空 → knaben（provider 恒非空）。"""
    raw = str(origin or '').strip().lower()
    if not raw:
        return 'knaben'
    if 'pirate' in raw or raw == 'tpb':
        return 'tpb'
    if '1337x' in raw:
        return '1337x'
    if 'nyaa' in raw:
        return 'nyaa'
    if 'rutracker' in raw:
        return 'rutracker'
    if 'yts' in raw:
        return 'yts'
    if 'eztv' in raw:
        return 'eztv'
    clean = re.sub(r'[^a-z0-9]+', '', raw)
    return clean or 'knaben'


def src_knaben(q, typ, page, mode='broad'):
    payload = {'query': q, 'size': 50, 'order_by': 'seeders',
               'order_direction': 'desc'}
    data = fetch_json_post('https://api.knaben.org/v1', payload)
    hits = data.get('hits') if isinstance(data, dict) else None
    out = []
    for r in hits or []:
        if not isinstance(r, dict):
            continue
        # 上游 XML 转义标题（如 R&amp;H）先解码一次，再用于类型判断 / 磁力 fallback 的 dn。
        title = html_unescape((r.get('title') or r.get('name') or '').strip()).strip()
        if not title:
            continue
        raw_hash = r.get('hash') or ''
        info_hash = _normalize_info_hash(raw_hash) or _info_hash_of(r.get('magnetUrl'))
        seeders = r.get('liveSeeders')
        if seeders is None:
            seeders = r.get('seeders')
        leechers = r.get('livePeers')
        if leechers is None:
            leechers = r.get('peers')
        date = r.get('date')
        if isinstance(date, (int, float)):
            date = _iso_from_unix(date)
        link = (r.get('link') or '').strip() or None
        magnet = r.get('magnetUrl') or None
        torrent = None
        if link:
            if link.lower().startswith('magnet:'):
                magnet = magnet or link
            else:
                torrent = link
        if not magnet and info_hash:
            magnet = magnet_of(info_hash, title)
        # provider：非空 cachedOrigin 优先，缺失/空白时回退非空 origin；归一化后仍为空 → knaben。
        # publisher 保持插件既有语义：仅使用原始 cachedOrigin（不回退 origin）。
        cached_origin = str(r.get('cachedOrigin') or '').strip()
        origin_raw = cached_origin or str(r.get('origin') or '').strip()
        provider = _normalize_knaben_provider(origin_raw)
        out.append(item(
            'knaben', title,
            id='knaben:' + str(info_hash or r.get('id') or r.get('details')
                               or link or title),
            type=_knaben_type(r.get('category'), title),
            size=r.get('bytes'),
            createdAt=date or None,
            magnet=magnet,
            torrent=torrent,
            href=r.get('details') or link,
            seeders=_int_or_none(seeders),
            leechers=_int_or_none(leechers),
            provider=provider,
            publisher=cached_origin,
            infoHash=info_hash or raw_hash or None,
        ))
    return out


# ---- AcgnX（share.acgnx.se RSS） ----
ACGNX_SIZE_RE = re.compile(r'\|\s*([\d.,]+\s*[KMGTP]i?B)\s*\|')
ACGNX_SIZE_FALLBACK_RE = re.compile(r'([\d.,]+\s*[KMGTP]i?B)')
ACGNX_MAGNET_RE = re.compile(r'magnet:\?[^"\'<>\s]+', re.I)


def src_acgnx(q, typ, page, mode='broad'):
    url = 'https://share.acgnx.se/rss.xml?keyword=%s' % urllib.parse.quote(q)
    raw = fetch(url).decode('utf-8', 'ignore')
    if not raw.strip():
        return []
    root = ET.fromstring(raw)
    out = []
    for el in root.iter('item'):
        title = (el.findtext('title') or '').strip()
        link = (el.findtext('link') or '').strip()
        guid = (el.findtext('guid') or '').strip()
        if not title and not link:
            continue
        category = (el.findtext('category') or '').strip()
        author = (el.findtext('author') or '').strip()
        desc = el.findtext('description') or ''
        enclosure = el.find('enclosure')
        enc_url = (enclosure.get('url') or '').strip() if enclosure is not None else ''
        magnet = None
        torrent = None
        if enc_url.lower().startswith('magnet:'):
            magnet = html_unescape(enc_url)
        elif enc_url:
            torrent = enc_url
        if not magnet:
            m_mag = ACGNX_MAGNET_RE.search(desc)
            if m_mag:
                magnet = html_unescape(m_mag.group(0))
        size_m = ACGNX_SIZE_RE.search(desc) or ACGNX_SIZE_FALLBACK_RE.search(desc)
        out.append(item(
            'acgnx', title or link,
            id='acgnx:' + (guid.rsplit('/', 1)[-1] or link or title),
            type=_acgnx_type(category, title),
            size=_parse_size(size_m.group(1)) if size_m else None,
            createdAt=_rfc822_to_iso(el.findtext('pubDate') or ''),
            magnet=magnet,
            torrent=torrent,
            href=link or None,
            publisher=author,
            infoHash=_info_hash_of(magnet or enc_url),
        ))
    return out


# ---- Torrents-CSV ----
def _checked_result_list(data, key, label):
    if (not isinstance(data, dict) or data.get('success', True) is not True
            or not isinstance(data.get(key), list)):
        raise RuntimeError('%s 响应格式异常' % label)
    error = data.get('error')
    if error is not None and error is not False and error != '':
        raise RuntimeError('%s 返回错误' % label)
    # 在关键词、类型筛选前判断原始列表，区分真空、局部坏行和整批格式失效。
    field = 'name' if key == 'torrents' else 'title'
    rows = [row for row in data[key] if isinstance(row, dict)
            and isinstance(row.get(field), str) and row[field].strip()]
    if data[key] and not rows:
        raise RuntimeError('%s 列表格式异常' % label)
    return rows


def src_torrents_csv(q, typ, page, mode='broad'):
    url = ('https://torrents-csv.com/service/search?q=%s&size=50'
           % urllib.parse.quote(q))
    data = fetch_json(url)
    out = []
    for r in _checked_result_list(data, 'torrents', 'Torrents CSV'):
        name = r['name'].strip()
        info_hash = _normalize_info_hash(r.get('infohash'))
        out.append(item(
            'torrents_csv', name,
            id='torrents_csv:' + (info_hash or str(r.get('id') or name)),
            type=_guess_type_from_title(name),
            size=r.get('size_bytes'),
            createdAt=_iso_from_unix(r.get('created_unix')),
            magnet=r.get('magnet') or magnet_of(info_hash, name),
            href='https://torrents-csv.com/search?q=' + urllib.parse.quote(name),
            seeders=_int_or_none(r.get('seeders')),
            leechers=_int_or_none(r.get('leechers')),
            infoHash=info_hash,
        ))
    return out


# ---- YTS（每部电影的 torrents 数组展开为独立条目） ----
YTS_API_URLS = [
    'https://movies-api.accel.li/api/v2/list_movies.json',
    'https://yts.lt/api/v2/list_movies.json',
]


def src_yts(q, typ, page, mode='broad'):
    params = 'query_term=%s&limit=20' % urllib.parse.quote(q)
    urls = [base + '?' + params for base in YTS_API_URLS]
    try:
        data = fetch_first(
            urls,
            fn=fetch_json,
            validator=lambda resp: isinstance(resp, dict) and resp.get('status') == 'ok',
        )
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('YTS 接口均不可用：%s' % exc)
    movies = (data.get('data') or {}).get('movies') or []
    out = []
    for movie in movies:
        if not isinstance(movie, dict):
            continue
        base_title = (movie.get('title_long') or movie.get('title') or '').strip()
        if not base_title:
            continue
        mtype = _yts_type(movie)
        for t in movie.get('torrents') or []:
            if not isinstance(t, dict):
                continue
            info_hash = _normalize_info_hash(t.get('hash'))
            quality = str(t.get('quality') or '').strip()
            src_kind = str(t.get('type') or '').strip()
            tag = ' '.join(x for x in (quality, src_kind) if x)
            title = '%s [%s]' % (base_title, tag) if tag else base_title
            created = (_iso_from_unix(t.get('date_uploaded_unix'))
                       or t.get('date_uploaded') or None)
            out.append(item(
                'yts', title,
                id='yts:%s:%s' % (movie.get('id'),
                                  info_hash or (quality + ':' + src_kind)),
                type=mtype,
                size=t.get('size_bytes'),
                createdAt=created,
                magnet=t.get('magnet') or magnet_of(info_hash, title),
                torrent=t.get('url') or None,
                href=movie.get('url') or None,
                seeders=_int_or_none(t.get('seeds')),
                leechers=_int_or_none(t.get('peers')),
                publisher='YTS',
                infoHash=info_hash,
            ))
    return out


# 磁力猫（cilimao.app v3.0 的镜像站，clm19.vip / clm17.vip / clm9.in 共用同一索引）
#   * 搜索：GET /search?word=<base64(关键词)>&sort=time&p=<页码>
#   * 站点有"点击访问"验证门：POST 同一 URL，body=act=challenge，返回 {"code":1} 后放行
#   * 列表页 /information/<id> 里的 32 位 id 就是 infohash 的 base32，
#     因此一次列表请求即可解析出全部磁力链接，无需逐条打开详情页
CLM_HOSTS = ['clm19.vip', 'clm17.vip', 'clm9.in']
CLM_STATE = {'host': None, 'openers': {}, 'lock': threading.Lock()}
CLM_ITEM_RE = re.compile(
    r'href="/information/([a-z0-9]{32})"[^>]*class="SearchListTitle_result_title">(.*?)</a>'
    r'.*?<div class="Search_list_info">(.*?)</div>', re.S)
CLM_SIZE_RE = re.compile(r'文件大小：\s*([\d.]+\s*[KMGTP]?B)')
CLM_DATE_RE = re.compile(r'创建时间：\s*(\d{4}-\d{2}-\d{2})')
CLM_FMT_RE = re.compile(r'文件格式：\s*(\.\w+)')
CLM_FILES_RE = re.compile(
    r'Search_result_type[^>]*>\s*(?:<i[^>]*>\s*</i>)?\s*(\d+)')
# 编码规格词（2160p / x265 / web-dl…）：广泛模式不能因为它是"最长分词"就去搜它
CLM_GENERIC_RE = re.compile(
    r'^(?:\d{3,4}[pi]|\d{3,4}x\d{3,4}|x26[45]|h26[45]|hevc|avc|10bit|8bit|4k|uhd|web|webrip|'
    r'web-dl|bluray|blu-ray|bdrip|dvdrip|hdrip|remux|hdr|hdr10|dv|dolby|ddp?|aac|ac3|dts|flac|'
    r'truehd|atmos|iso|mkv|mp4|avi|m2ts|chd|yts|internal|proper|repack|v\d)$', re.I)

# 磁力猫是 12 条/页的服务端分页站点（实测：总数在「找到…相关结果N个」里，
# 尾页链接指向 p=80，即一次搜索最多可翻 80 页 / 960 条）。
CLM_PAGE_SIZE = 12
CLM_DEFAULT_PAGES = 5            # 旧参数 pages 的默认值
CLM_MAX_PAGES_PER_REQUEST = 10   # 单次请求最多抓 10 页
CLM_MAX_PAGE = 80                # 站点页码上限（实测 p=80 为最后一页）
CLM_PARALLEL = 4                 # 第 1 页之后的并发数（第 1 页要串行过验证门）
CLM_DEFAULT_LIMIT = 20           # 新参数 limit 的默认值（每页条数）
CLM_MAX_LIMIT = CLM_MAX_PAGES_PER_REQUEST * CLM_PAGE_SIZE   # 单次最多返回 120 条
CLM_MAX_OFFSET = CLM_MAX_PAGE * CLM_PAGE_SIZE               # 960：越界偏移统一夹紧，防缓存键污染
# 站点排序参数：time=时间、length=文件大小；名称/做种数没有服务端排序，由前端在页内排
CLM_SORT_MAP = {'time': 'time', 'size': 'length', 'name': 'time', 'seeders': 'time'}
CLM_TOTAL_RE = re.compile(r'相关结果\s*(\d+)\s*个')
CLM_SEARCH_HREF_RE = re.compile(r'href="([^"]*?/search\?[^"]*?)"')
CLM_P_RE = re.compile(r'[?&](?:amp;)?p=(\d+)')
# 阶段 88：磁力猫页面有效性标记（真实页必含其一；死镜像 JS 跳转页/验证页全部落空）。
# 实测 2026-12-29：clm.cc / cilimao.biz 返回 HTTP 200 + 客户端 JS 跳转页（base64 脚本跳到
# clm20.vip 的「验证页面」），既没有 challenge-c，也没有任何磁力猫页面标记；
# 旧实现只看状态码与门标记，会把它当成成功镜像并缓存为首选 host，搜索静默返回 0 条。
# 真实首页、结果页、空结果页（No_result_container）都含 cilimao.app 版权脚注。
CLM_PAGE_MARKERS = ('cilimao.app', '/information/', 'No_result_container')


def _clm_page_ok(html):
    """阶段 88：响应是否确实是磁力猫 v3.0 页面（接受 bytes / str）。"""
    if isinstance(html, bytes):
        html = html.decode('utf-8', 'ignore')
    text = str(html or '')
    return any(marker in text for marker in CLM_PAGE_MARKERS)


def _clm_broad_keyword(q):
    """广泛模式：剔除规格词后取最长的有效分词（站点是 AND 语义，无法真 OR）。"""
    text = q.strip()
    tokens = [t for t in re.split(r'\s+', text) if t]
    if len(tokens) < 2:
        return text
    useful = [t for t in tokens if not CLM_GENERIC_RE.match(t) and not t.isdigit()]
    return max(useful, key=len) if useful else text


def _clm_session():
    """带 cookie 的会话（验证门的放行状态保存在 cookie 里）。"""
    return _build_opener(
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def _clm_open(opener, url, data=None):
    headers = {
        'User-Agent': USER_AGENT,
        'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
        'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
    }
    if data is not None:
        headers['Content-Type'] = 'application/x-www-form-urlencoded'
        headers['X-Requested-With'] = 'XMLHttpRequest'
    req = urllib.request.Request(url, data=data, headers=headers,
                                 method='POST' if data is not None else 'GET')
    deadline = _request_deadline(TIMEOUT)
    with _urlopen(req, timeout=_remaining(deadline), opener=opener) as resp:
        return _read_body(resp, deadline).decode('utf-8', 'ignore')


def _clm_pass_gate(opener, url):
    body = _clm_open(opener, url, data=b'act=challenge')
    try:
        code = int((json.loads(body) or {}).get('code'))
    except (TypeError, ValueError, AttributeError):
        raise RuntimeError('验证返回非 JSON：%s' % body[:80])
    if code != 1:
        raise RuntimeError('验证未通过：%s' % body[:80])


def _clm_fetch(path):
    """带过门与镜像回退的 GET，返回 (host, html)。"""
    with CLM_STATE['lock']:
        cached = CLM_STATE['host']
    hosts = ([cached] if cached else []) + [h for h in CLM_HOSTS if h != cached]
    last = None
    for host in hosts:
        try:
            with CLM_STATE['lock']:
                opener = CLM_STATE['openers'].get(host)
            if opener is None:
                opener = _clm_session()
            url = 'https://%s%s' % (host, path)
            html = _clm_open(opener, url)
            if 'challenge-c' in html:
                _clm_pass_gate(opener, url)
                html = _clm_open(opener, url)
            if 'challenge-c' in html:
                raise RuntimeError('验证未通过')
            # 阶段 88：内容不是磁力猫页面（死镜像 JS 跳转页 / 验证页 / 停放页）一律视为该镜像失败，
            # 换下一个镜像并清掉该 host 的会话，避免静默返回 0 条并把死镜像缓存成首选。
            if not _clm_page_ok(html):
                raise RuntimeError('镜像返回非磁力猫页面')
            with CLM_STATE['lock']:
                CLM_STATE['host'] = host
                CLM_STATE['openers'][host] = opener
            return host, html
        except Exception as exc:  # noqa: BLE001 - 换下一个镜像
            last = exc
            with CLM_STATE['lock']:
                if CLM_STATE['openers'].get(host) is opener:
                    CLM_STATE['openers'].pop(host, None)  # 仅清理当前失败 host 的会话
    raise RuntimeError('磁力猫镜像均不可用：%s' % last)


def _clm_hash_of(token):
    """列表项 32 位 ID → infohash（base32，20 字节）。"""
    if not token:
        return None
    try:
        pad = '=' * ((8 - len(token) % 8) % 8)
        return base64.b32decode(token.upper() + pad).hex().lower()
    except Exception:  # noqa: BLE001
        return None


def _clm_total_of(html):
    """「找到关键词相关结果4318个」里的总数。"""
    m = CLM_TOTAL_RE.search(html)
    return int(m.group(1)) if m else None


def _clm_max_page_of(html):
    """页码上限：所有 /search?...p=N 链接里的最大值（实测尾页指向 p=80）。"""
    pages = []
    for href in CLM_SEARCH_HREF_RE.findall(html):
        for raw in CLM_P_RE.findall(href):
            try:
                pages.append(int(raw))
            except ValueError:
                continue
    if not pages:
        return None
    return min(CLM_MAX_PAGE, max(pages))


def _clm_parse_page(html, host):
    """解析一页列表，返回 (items, total, maxPage)。"""
    out = []
    for rid, raw_title, raw_info in CLM_ITEM_RE.findall(html):
        title = html_unescape(_strip_tags(raw_title)).strip()
        if not title:
            continue
        info = ' '.join(_strip_tags(raw_info).split())
        info_hash = _clm_hash_of(rid)
        size_m = CLM_SIZE_RE.search(info)
        date_m = CLM_DATE_RE.search(info)
        fmt_m = CLM_FMT_RE.search(info)
        files_m = CLM_FILES_RE.search(raw_info)
        out.append(item(
            'clm', title,
            id='clm:' + rid,
            type=_guess_type_from_title(title),
            size=_parse_size(size_m.group(1)) if size_m else None,
            createdAt=(date_m.group(1) + 'T00:00:00Z') if date_m else None,
            magnet=magnet_of(info_hash, title) if info_hash else None,
            href='https://%s/information/%s' % (host, rid),
            infoHash=info_hash,
            fileCount=_int_or_none(files_m.group(1)) if files_m else None,
            format=fmt_m.group(1) if fmt_m else None,
        ))
    return out, _clm_total_of(html), _clm_max_page_of(html)


def src_clm_window(q, mode='broad', offset=0, limit=CLM_DEFAULT_LIMIT, sort='time', *,
                   deadline=None):
    """按 offset/limit 取窗口：把「第几条」换算成站点页码，只抓需要的站点页再切片。

    第 1 页必须串行（顺带过验证门、拿总数/页码上限），其余页最多 4 路并发；
    单页失败记进 pageErrors，不影响窗口里其它页。
    """
    if deadline is None:
        deadline = time.monotonic() + AGGREGATE_WAIT
    # 服务端搜索是 AND 语义：精准模式发整句，广泛模式发剔除规格词后的最长分词
    keyword = _clm_broad_keyword(q) if mode == 'broad' else q.strip()
    if not keyword:
        return {'items': [], 'total': None, 'maxPage': None, 'offset': 0,
                'limit': limit, 'page': 1, 'pages': 0,
                'pageErrors': ['没有可用的搜索词']}
    word = urllib.parse.quote(
        base64.b64encode(keyword.encode('utf-8')).decode('ascii'))
    sort_key = CLM_SORT_MAP.get(sort, 'time')

    def page_url(p):
        return '/search?word=%s&sort=%s&p=%d' % (word, sort_key, p)

    off = max(0, min(CLM_MAX_OFFSET, _int_or_none(offset) or 0))
    lim = max(1, min(CLM_MAX_LIMIT, _int_or_none(limit) or CLM_DEFAULT_LIMIT))
    start = off // CLM_PAGE_SIZE + 1
    end = (off + lim - 1) // CLM_PAGE_SIZE + 1
    start = max(1, min(CLM_MAX_PAGE, start))
    end = max(start, min(CLM_MAX_PAGE, end))
    if end - start + 1 > CLM_MAX_PAGES_PER_REQUEST:
        end = start + CLM_MAX_PAGES_PER_REQUEST - 1

    host, html = _clm_fetch(page_url(start))
    first_items, total, max_page = _clm_parse_page(html, host)

    chunks = [first_items]
    page_errors = []
    last = end
    if max_page:
        last = min(last, max_page)
    rest = list(range(start + 1, last + 1))
    if rest and time.monotonic() >= deadline:
        page_errors.extend('第 %d 页请求超时' % p for p in rest)
    elif rest:
        def grab(p):
            # 已排队的任务在预算到期后不再发起网络请求。
            if time.monotonic() >= deadline:
                return None
            _request_scope.deadline = deadline
            page_host, page_html = _clm_fetch(page_url(p))
            return _clm_parse_page(page_html, page_host)[0]

        pool = ThreadPoolExecutor(max_workers=min(CLM_PARALLEL, len(rest)))
        try:
            pending = {p: pool.submit(grab, p) for p in rest}
            done, _ = futures_wait(pending.values(), timeout=max(0.0, deadline - time.monotonic()))
            # 只合并截止时已就绪的页，按站点页码而非完成顺序输出。
            for p, future in pending.items():
                try:
                    rows = future.result() if future in done else None
                except Exception as exc:
                    page_errors.append('第 %d 页获取失败：%s' % (p, exc))
                    continue
                if rows is None:
                    page_errors.append('第 %d 页请求超时' % p)
                else:
                    chunks.append(rows)
        finally:
            # 不用 with，避免退出时等待已经超时的单页请求。
            try:
                pool.shutdown(wait=False, cancel_futures=True)
            except TypeError:  # Python 3.8，同聚合层兼容策略
                pool.shutdown(wait=False)

    items = []
    for chunk in chunks:
        items.extend(chunk)

    skip = off - (start - 1) * CLM_PAGE_SIZE
    if skip < 0:
        skip = 0
    window = items[skip:skip + lim]
    return {'items': window, 'total': total, 'maxPage': max_page,
            'offset': off, 'limit': lim, 'page': start,
            'pages': end - start + 1, 'pageErrors': page_errors}


# --------------------------------------------------------------------------
# 辅助映射
# --------------------------------------------------------------------------

def _magnet_identity(magnet):
    """只认一次解码后的 xt。坏 xt 废弃原链接，但不能掩盖后续有效标识之间的冲突。"""
    if not isinstance(magnet, str) or not magnet.lower().startswith('magnet:?'):
        return {}, False, False
    found = {}
    invalid = bool(re.search(r'[\x00-\x1f\x7f#]', magnet))
    conflict = False
    for pair in magnet[8:].split('&'):
        raw_key, _, raw_value = pair.partition('=')
        try:
            key = urllib.parse.unquote_plus(raw_key, errors='strict').strip().lower()
            if key != 'xt':
                if key.startswith('xt%'):
                    invalid = True
                continue
            value = urllib.parse.unquote_plus(raw_value, errors='strict').strip()
        except UnicodeError:
            if raw_key.lower().startswith('xt'):
                invalid = True
            continue
        kind, _, token = value.lower().rpartition(':')
        if kind == 'urn:btih' and re.fullmatch(r'[0-9a-f]{40}|[a-z2-7]{32}', token):
            token = _normalize_info_hash(token)
        elif kind == 'urn:btmh' and re.fullmatch(r'1220[0-9a-f]{64}', token):
            token = token if token[4:] != '0' * 64 else None
        elif kind == 'urn:sha1' and re.fullmatch(r'[0-9a-f]{40}', token):
            token = token if token != '0' * 40 else None
        else:
            token = None
        if not token:
            invalid = True
        elif found.setdefault(kind, token) != token:
            conflict = True
    return found, bool(found) and not invalid and not conflict, conflict


def _info_hash_of(magnet):
    """兼容裸标识及 DMHY 种子 URL 的 xt，不从 dn、tr 或路径中的相似文本取值。"""
    if not isinstance(magnet, str):
        return None
    s = magnet.strip()
    if s.lower().startswith(('https://', 'http://')):
        s = 'magnet:?' + s.partition('?')[2]
    if not s.lower().startswith('magnet:?'):
        return _normalize_info_hash(s)
    ids, valid, _ = _magnet_identity(s)
    return ids.get('urn:btih') if valid else None


def _isolate_resource(row):
    # 仅处理新的搜索结果。旧收藏及其原文备份由前端只读校验。
    row.update(identityConflict=True, infoHash=None, magnet=None, torrent=None, href=None)


def _apply_resource_identity(row):
    """声明和磁力必须描述同一资源。返回主键及可选 v2，用于跨行复核。"""
    declared = _normalize_info_hash(row.get('infoHash'))
    raw = row.get('magnet')
    magnet = raw.strip() if isinstance(raw, str) else ''
    ids, valid, conflict = _magnet_identity(magnet)
    h = ids.get('urn:btih')
    # 有效声明不能覆盖另一个有效 btih，也不能和仅含 v2 的原链强行配对。
    if (row.get('identityConflict') or conflict
            or (declared and ids and declared != h)):
        _isolate_resource(row)
        return None, None
    h = declared or (h if valid else None)
    row['infoHash'] = h
    if raw:
        row['magnet'] = magnet if valid else magnet_of(h, row.get('title'))
    v2 = ids.get('urn:btmh') if valid else None
    return h or v2 or (('sha1:' + ids['urn:sha1']) if valid else None), v2


def _identified_rows(rows):
    """合并之前双向核对混合标识，避免从 A+X、A+Y 或 A+X、B+X 任取一个。"""
    pairs = []
    by_v1, by_v2 = {}, {}
    for row in rows:
        key, v2 = _apply_resource_identity(row)
        v1 = row.get('infoHash')
        if v1 and v2:
            by_v1.setdefault(v1, set()).add(v2)
            by_v2.setdefault(v2, set()).add(v1)
        pairs.append((row, key, v1, v2))
    for row, key, v1, v2 in pairs:
        if v1 and v2 and (len(by_v1[v1]) > 1 or len(by_v2[v2]) > 1):
            _isolate_resource(row)
            key = None
        yield row, key


def _normalize_info_hash(value):
    """32 位 Base32（A-Z2-7）或 40 位 Hex → 40 位小写 Hex；非法或全 0 返回 None。"""
    if not isinstance(value, str):
        return None
    s = value.strip()
    if s[:9].lower() == 'urn:btih:':
        s = s[9:].strip()
    if not s:
        return None
    if len(s) == 40 and re.fullmatch(r'[0-9a-fA-F]{40}', s):
        h = s.lower()
    elif len(s) == 32 and re.fullmatch(r'[A-Za-z2-7]{32}', s):
        try:
            pad = '=' * ((8 - len(s) % 8) % 8)
            h = base64.b32decode(s.upper() + pad).hex().lower()
        except Exception:  # noqa: BLE001
            return None
        if len(h) != 40:
            return None
    else:
        return None
    if h == '0' * 40:
        return None
    return h


def _rfc822_to_iso(v):
    if not v:
        return None
    try:
        from email.utils import parsedate_to_datetime
        dt = parsedate_to_datetime(v)
        if dt.tzinfo is not None:
            dt = dt.astimezone(timezone.utc)
        return dt.strftime('%Y-%m-%dT%H:%M:%SZ')
    except Exception:
        return None


def _tpb_type(cat, title=''):
    """TPB 分类（apibay 的 category 为数字字符串，如 '201'/'205'）。
    与插件 mapTpbCategory 对齐：100..199 音乐；205/208 标题命中特摄词表→特摄、否则剧集；201/202/207 电影；
    其余 2xx（如 204 Music videos、206 Handheld）回退标题；400..499 游戏；
    602 漫画；其余（含 5xx、6xx 其它、未知）回退标题。"""
    m = re.match(r'\s*(\d+)', str(cat or ''))
    n = int(m.group(1)) if m else 0
    if 100 <= n < 200:
        return '音乐'
    if n in (205, 208):
        return '特摄' if _has_tokusatsu_title(title) else '剧集'
    if n in (201, 202, 207):
        return '电影'
    if 200 <= n < 300:
        return _guess_type_from_title(title)
    if 400 <= n < 500:
        return '游戏'
    if n == 602:
        return '漫画'
    return _guess_type_from_title(title)


def _nyaa_type(cat, title=''):
    """Nyaa 分类映射，与插件 mapNyaaCategory 对齐：1_4 → RAW；1_* 动画；2_* 音乐；
    3_* 漫画；4_* 标题命中特摄词表→特摄、否则日剧；6_2 游戏；
    其余（含 5_*、6_1、未知/空）回退标题识别。"""
    c = str(cat or '')
    if c == '1_4':
        return 'RAW'
    if c.startswith('1_'):
        return '动画'
    if c.startswith('2_'):
        return '音乐'
    if c.startswith('3_'):
        return '漫画'
    if c.startswith('4_'):
        return '特摄' if _has_tokusatsu_title(title) else '日剧'
    if c == '6_2':
        return '游戏'
    return _guess_type_from_title(title)


def _dmhy_type(cat, title=''):
    """DMHY RSS <category> 文本映射，与插件 mapDmhyCategory 对齐；
    未命中（含空分类）时回退标题识别。"""
    s = str(cat or '')
    if re.search(r'漫畫|漫画', s):
        return '漫画'
    if re.search(r'音樂|音乐', s):
        return '音乐'
    if re.search(r'日劇|日剧|特攝', s):
        return '特摄' if '特攝' in s else '日剧'
    if re.search(r'RAW', s, re.I):
        return 'RAW'
    if re.search(r'遊戲|游戏', s):
        return '游戏'
    if re.search(r'合集|季度全集', s):
        return '合集'
    if re.search(r'動畫|动画', s):
        return '动画'
    return _guess_type_from_title(title)


# 类型判定用的正则。英文关键词统一用 ASCII 字母/数字边界而不是 \b：
# Python 的 \b 把中文也当词字符，'动画OST'、'FLAC无损' 会匹配失败。
# 动漫发布组：ASCII 边界而非 \b（中文紧邻组名也能命中）；不要求方括号，
# 因为 Rutor 的俄语组名常直接写在标题尾部（如 `| AniBaza, AniLibria`）。
# StudioBand（Студийная банда）为俄语动漫配音组，允许 Studio Band / studio-band /
# studio.band / studio_band；StudioBandit 因后随 [a-z0-9] 不命中。DreamCast 兼作
# Sega 游戏品牌，故意不加入。
_ANIME_GROUP_RE = re.compile(
    r'(?<![a-z0-9])(?:subsplease|erai[-_ ]?raws|toonshub|horriblesubs'
    r'|anilibria|anibaza|anidub|studio[\s._-]*band)(?![a-z0-9])', re.I)
_ANIME_WORD_RE = re.compile(
    r'(?<![a-z0-9])(?:anime|animation|cartoon)(?![a-z0-9])', re.I)
# 日剧英文标记与 Android 对齐取并集：jdrama / j-drama / dorama（ASCII 边界）。
_JDRAMA_RE = re.compile(r'(?<![a-z0-9])(?:j-?drama|dorama)(?![a-z0-9])', re.I)
# 阶段 32：RAW 与 Android RE_TYPE_RAW / 插件 guessType 统一——独立的 ASCII `raw` 或中文「生肉」。
# ASCII 边界让 `_RAW_` 命中，但 `Erai-raws` / `Erai_raws` / `Some.RAWs`（raws 非独立 raw）与 `draw` 不命中。
_RAW_RE = re.compile(r'(?<![a-z0-9])raw(?![a-z0-9])|生肉', re.I)
# 阶段 33：特摄精确词表（DSH 插件 / Windows 桌面 / Android 三端一致）。
# 中文：特摄 / 特攝 / 假面骑士 / 假面騎士 / 奥特曼 / 奧特曼 / 超级战队 / 超級戰隊；
# 英文：ASCII 边界的 ultraman / kamen rider / super sentai / tokusatsu（允许空格/多空格）。
# 不再使用裸 rider / sentai：避免 Easy Rider / Rider 1080p / Sentai 1080p 等误判特摄。
_TOKUSATSU_RE = re.compile(
    r'特摄|特攝|假面骑士|假面騎士|奥特曼|奧特曼|超级战队|超級戰隊'
    r'|(?<![a-z0-9])(?:ultraman|kamen\s*rider|super\s*sentai|tokusatsu)(?![a-z0-9])',
    re.I)
# 游戏：中文「游戏/遊戲」、PC 游戏/FitGirl 等明确标记优先；普通英文 game/games 不再作为依据，
# 泛化的 switch/repack 只有在不含剧集特征且非视频资源时才算游戏（Game of Thrones 不再落游戏）。
# 显式游戏信号与插件/Android 对齐：中文 游戏/遊戲、PC Game(s)/FitGirl、Switch ROM 标记 NSP/XCI。
_GAME_EXPLICIT_RE = re.compile(
    r'(?<![a-z0-9])(?:pc\s*games?|fitgirl|nsp|xci)(?![a-z0-9])', re.I)
_GAME_WORD_RE = re.compile(
    r'(?<![a-z0-9])(?:switch|repack)(?![a-z0-9])', re.I)
# 剧集特征（与插件/Android 对齐）：S01E06 / S2E1、S01.E20、S01E20v2 版本后缀、独立季标记 S05/S2、Season N、
# 2nd Season / 3rd Season 等序数季、Episode N、EPxx、
# 第N集/话/話/期/季（数字字符集与插件/Android 统一为超集：ASCII + 全角数字 + 中文数字，含繁体 萬 / 兩）、
# TV、Series、中文剧集词；ASCII 边界让「TV版」「某电视剧」也能命中。
_SERIES_RE = re.compile(
    r'(?<![a-z0-9])s[0-9]{1,2}\s*\.?\s*e[0-9]{1,3}(?:v[0-9]+)?(?![a-z0-9])'
    r'|(?<![a-z0-9])s[0-9]{1,2}(?![a-z0-9])'
    r'|(?<![a-z0-9])season\s*\.?\s*[0-9]{1,2}(?![a-z0-9])'
    r'|(?<![a-z0-9])[0-9]{1,2}(?:st|nd|rd|th)\s+season(?![a-z0-9])'
    r'|(?<![a-z0-9])episode\s*\.?\s*[0-9]{1,4}(?![a-z0-9])'
    r'|(?<![a-z0-9])ep\.?\s*[0-9]{1,4}(?![a-z0-9])'
    r'|第\s*[0-9０-９一二三四五六七八九十百千万萬千零〇两兩]+\s*[集话話期季]'
    r'|(?<![a-z0-9])(?:tv|series)(?![a-z0-9])'
    r'|电视剧|電視劇|剧集|劇集|美剧|美劇|英剧|英劇|韩剧|韓劇|连续剧|連續劇',
    re.I)
# 电影词与插件/Android 对齐：中文 电影/電影 + 英文 movie(s)/film(s)（ASCII 边界，允许复数）。
_MOVIE_WORD_RE = re.compile(
    r'电影|電影|(?<![a-z0-9])(?:movies?|films?)(?![a-z0-9])', re.I)
# 四位年份用 ASCII 数字类：Python 的 \d 默认还匹配全角等 Unicode 数字，插件 JS/Android 的 \d 只匹配 ASCII。
_YEAR_RE = re.compile(r'(?<![0-9])(?:19[0-9]{2}|20[0-9]{2})(?![0-9])')
_MOVIE_SPEC_RE = re.compile(
    r'(?<![a-z0-9])(?:1080p|720p|2160p|4k|bluray|blu-ray|bdrip|brrip|'
    r'webrip|web-dl|webdl|remux|dvdrip|hdtv)(?![a-z0-9])', re.I)
_VIDEOISH_RE = re.compile(
    r'(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|blu-?ray|bdrip|brrip|'
    r'web-?rip|web-?dl|webdl|remux|dvdrip|hdtv|hdrip|x264|x265|h\.?264|h\.?265|'
    r'hevc|av1|avc|10bit|mp4|mkv|avi|mov|m4v|wmv|flv|webm|m2ts|'
    r'1920x1080|1280x720|3840x2160|hdr)(?![a-z0-9])', re.I)


def _has_strong_anime_title(title):
    """标题是否含明确的动画强特征（中文 动画/動畫、独立英文词、动漫发布组标记）。"""
    t = (title or '').lower()
    return bool(
        '动画' in t or '動畫' in t or '卡通' in t
        or _ANIME_WORD_RE.search(t)
        or _ANIME_GROUP_RE.search(title or ''))


def _has_tokusatsu_title(title):
    """标题是否命中特摄精确词表（与插件 hasTokusatsuTitle / Android 同步）。"""
    return bool(_TOKUSATSU_RE.search((title or '').lower()))


def _guess_type_from_title(title):
    t = (title or '').lower()
    videoish = bool(_VIDEOISH_RE.search(t))
    series_like = bool(_SERIES_RE.search(t))
    # 1) 漫画、音乐、合集：最强题材信号，优先保留。
    #    音乐英文必须是独立词（阶段 9）：'Ghost' 里的 'ost' 不能当 OST，'Lost'/'Extended' 里的 ed 同理。
    if any(k in t for k in ('漫画', '漫畫', 'comic', 'manga')):
        return '漫画'
    if (('音乐' in t or '音樂' in t)
            or re.search(r'(?<![a-z0-9])(?:ost|album|soundtrack|music)(?![a-z0-9])', t)):
        return '音乐'
    # 仅音频编码格式（FLAC/MP3/无损）不是音乐主题证据：带视频规格（1080p/BDRip/REMUX/x265 等）
    # 的动画或影片仍按视频类型判断（阶段 26 修复 Frieren FLAC 误判音乐）。
    if (not videoish
            and re.search(r'(?<![a-z0-9])(?:flac|mp3|lossless)(?![a-z0-9])', t)):
        return '音乐'
    # 合集：全季、全N集/话/話/期（允许「全 12 话」空格写法）；与插件/Android 的 RE_TYPE_BATCH 对齐。
    if re.search(r'合集|batch|complete|全集|全季|全\s*[0-9]+\s*[集话話期]', t):
        return '合集'
    if _RAW_RE.search(t):
        return 'RAW'
    if _has_tokusatsu_title(title):
        return '特摄'
    # 2) 日剧：只认中文明确标记或 jdrama/dorama；英文单独 drama 不再强制日剧。
    if any(k in t for k in ('日剧', '日劇', '真人')) or _JDRAMA_RE.search(t):
        return '日剧'
    # 3) 动画：只认强特征。1080p/720p/2160p/bdrip/webrip/mp4/mkv 等资源规格本身不再证明动画。
    if _has_strong_anime_title(title):
        return '动画'
    # 4) 剧集：SxxExx / Season N / Episode N / EPxx / 第N集(话/期/季) / TV / Series / 中文剧集词，且不是动画。
    if series_like:
        return '剧集'
    # 阶段 34：游戏移到动画 / 剧集之后、电影之前，与 Android guessTypeFromTitle / 插件 guessType 完整顺序一致：
    # 漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
    # 明确的游戏/遊戲、PC Game、FitGirl 等算游戏；泛化的 switch/repack
    # 只在没有剧集特征、且不是视频资源规格时才算游戏（裸 game/games 不再作为游戏依据）。
    if ('游戏' in t or '遊戲' in t or _GAME_EXPLICIT_RE.search(t)
            or (_GAME_WORD_RE.search(t) and not series_like and not videoish)):
        return '游戏'
    # 5) 电影：明确 movie/film；年份 + 资源规格；或纯视频资源兜底。
    if _MOVIE_WORD_RE.search(t):
        return '电影'
    if _YEAR_RE.search(t) and _MOVIE_SPEC_RE.search(t):
        return '电影'
    if videoish:
        return '电影'
    return '其他'


def _anime_source_type(title):
    """纯动画来源（萌番组/蜜柑计划/AnimeTosho）：标题只推断出通用视频兜底类型
    （电影/剧集/其他）时按来源属性归为动画；音乐/漫画/合集/RAW/特摄/游戏/日剧等明确特征保留。
    与插件 animeSourceType 逻辑一致。"""
    guessed = _guess_type_from_title(title)
    if guessed in ('电影', '剧集', '其他'):
        return '动画'
    return guessed


# Books 类别的标题漫画特征（与插件 MANGA_TITLE_CUE_RE 同一语义）：
# 显式 manga/comic/漫画，或卷号（v01-14 / vol. 1 / volume 3）。
_MANGA_TITLE_CUE_RE = re.compile(
    r'漫画|漫畫|(?<![a-z0-9])(?:manga|comics?)(?![a-z0-9])'
    r'|(?<![a-z0-9])(?:v\d{2,}(?:\s*[-~–]\s*v?\d+)?|vol\.?\s*\d{1,4}'
    r'|volume\s*\d{1,4})(?![a-z0-9])',
    re.I)


def _knaben_type(cat, title=''):
    c = str(cat or '').strip().lower()
    if not c:
        return _guess_type_from_title(title)
    # TokyoTosho 的 Raws / Batch 以及可能的组合类别（如 Anime / Raw）必须先于 anime 判断；
    # 单纯的 Anime 不含 raw / batch，不受影响。
    if re.search(r'(?<![a-z0-9])raws?(?![a-z0-9])', c) or '生肉' in c:
        return 'RAW'
    if re.search(r'(?<![a-z0-9])batch(?![a-z0-9])', c) or '合集' in c or '全集' in c:
        return '合集'
    if 'anime' in c or 'animation' in c or '动画' in c or '動畫' in c:
        return '动画'
    if 'manga' in c or 'comic' in c or '漫画' in c or '漫畫' in c:
        return '漫画'
    if 'music' in c or 'audio' in c or '音乐' in c or '音樂' in c:
        return '音乐'
    if 'game' in c or '游戏' in c or '遊戲' in c:
        return '游戏'
    # Books 不能直接归漫画：Knaben Books 里混有小说/技术书。标题带漫画特征（manga/comic/漫画/卷号）
    # 才归漫画，否则固定「其他」，不再回退标题猜电影/动画。放在 manga/comic 与 music/audio/game 之后，
    # 保持 Books/Comics→漫画、Audio Books→音乐等既有组合类别行为。
    if 'book' in c or 'books' in c:
        return '漫画' if _has_manga_title_cue(title) else '其他'
    # TV/series/drama：标题有动画强特征（如 [SubsPlease]、Anime）才归动画，否则剧集；不再一律当「日剧」。
    # 阶段 34 三端统一策略：特摄覆盖只用于 TV / Series / Live-Action 类别，标题命中特摄词表时优先归特摄（先于强动画 / 剧集）。
    if 'tv' in c or 'series' in c or 'drama' in c or '日剧' in c or '日劇' in c:
        if _has_tokusatsu_title(title):
            return '特摄'
        return '动画' if _has_strong_anime_title(title) else '剧集'
    # 阶段 34：明确电影类别（Knaben Movies / Film）保持强动画→动画、否则→电影，不再被标题特摄覆盖，
    # 与 TPB 201/202/207、YTS 等明确电影类别一致（同一部特摄电影跨源同为电影）。
    if 'movie' in c or 'film' in c:
        return '动画' if _has_strong_anime_title(title) else '电影'
    # 其余分类（Software/Other…）回退标题识别（Books 已在上方单独处理）
    return _guess_type_from_title(title)


def _has_manga_title_cue(title):
    """Books 类别内的标题漫画特征：显式 manga/comic/漫画，或卷号（v01-14 / vol. 1 / volume 3）。
    只用于 Books 类别内部消歧，不参与 _guess_type_from_title，避免普通标题被误判漫画。"""
    return bool(_MANGA_TITLE_CUE_RE.search((title or '').lower()))


def _acgnx_type(cat, title=''):
    c = str(cat or '').strip()
    low = c.lower()
    # RAW/Raws 先于 Batch/Complete：组合类别 `Raw / Batch` → RAW（与插件/Android 一致）。
    if 'raw' in low:
        return 'RAW'
    if ('季度全集' in c or '合集' in c or '全集' in c or 'complete' in low
            or re.search(r'(?<![a-z0-9])batch(?![a-z0-9])', low)):
        return '合集'
    if '動畫' in c or '动画' in c or 'anime' in low:
        return '动画'
    if '漫畫' in c or '漫画' in c or 'manga' in low or 'comic' in low:
        return '漫画'
    if '音樂' in c or '音乐' in c or 'music' in low:
        return '音乐'
    if '日劇' in c or '日剧' in c or 'drama' in low:
        return '日剧'
    if '特攝' in c or '特摄' in c:
        return '特摄'
    if '遊戲' in c or '游戏' in c or 'game' in low:
        return '游戏'
    return _guess_type_from_title(title)


def _yts_type(movie):
    genres = movie.get('genres')
    if isinstance(genres, (list, tuple)):
        joined = ' '.join(str(g) for g in genres).lower()
    else:
        joined = str(genres or '').lower()
    if 'animation' in joined or 'anime' in joined:
        return '动画'
    return '电影'


def _parse_size(txt):
    if not txt:
        return None
    m = re.search(r'([\d.,]+)\s*([KMGTP]?i?B)\b', txt, re.I)
    if not m:
        return None
    try:
        # 逗号约定：`1,234.5` 带小数点按千分位；只有 `15,74`（逗号后 1–2 位且无小数点）按小数逗号。
        raw_num = m.group(1)
        if re.fullmatch(r'\d+,\d{1,2}', raw_num):
            num = float(raw_num.replace(',', '.'))
        else:
            num = float(raw_num.replace(',', ''))
    except ValueError:
        return None
    unit = re.sub(r'IB$', 'B', m.group(2).upper())
    mult = {'B': 1, 'KB': 1024, 'MB': 1024 ** 2, 'GB': 1024 ** 3,
            'TB': 1024 ** 4, 'PB': 1024 ** 5}.get(unit, 1)
    # 非负数四舍五入：与插件 Math.round / Android roundToLong 对齐（同输入同字节）。
    return int(num * mult + 0.5)


def _strip_tags(s):
    return re.sub(r'<[^>]+>', '', s or '').replace('&amp;', '&').strip()


# --------------------------------------------------------------------------
# 聚合
# --------------------------------------------------------------------------

def src_clm(q, typ, page, mode='broad', pages=CLM_DEFAULT_PAGES):
    """旧接口兼容：page/pages（1 基站点页）换算成 offset/limit 再取窗口。"""
    start = max(1, min(CLM_MAX_PAGE, _int_or_none(page) or 1))
    count = max(1, min(CLM_MAX_PAGES_PER_REQUEST,
                       _int_or_none(pages) or CLM_DEFAULT_PAGES))
    return src_clm_window(q, mode, (start - 1) * CLM_PAGE_SIZE,
                          count * CLM_PAGE_SIZE)


# ---- 通用噪声过滤：提取核心词 ----
_NOISE_STOP = {'1080p', '720p', '2160p', '4k', 'x264', 'x265', 'hevc', 'h264',
               'h265', 'webrip', 'webdl', 'bdrip', 'mp4', 'mkv', 'aac', 'hdr', '10bit'}


def _core_tokens(q):
    tokens = [t for t in re.split(r'\s+', unicodedata.normalize('NFKC', q or '').lower()) if t]
    return [t for t in tokens if t not in _NOISE_STOP] or tokens


def _matches_core_tokens(title, core_tokens):
    if not core_tokens:
        return True
    norm = unicodedata.normalize('NFKC', title or '').lower()
    return any(t in norm for t in core_tokens)


# ---- 1. BT4G（bt4gprx.com RSS） ----
def src_bt4g(q, typ, page, mode='broad'):
    url = 'https://bt4gprx.com/search?q=%s&page=rss' % urllib.parse.quote(q)
    raw = fetch(url).decode('utf-8', 'ignore')
    if not raw.strip():
        return []
    root = ET.fromstring(raw)
    out = []
    for el in root.iter('item'):
        # 阶段 32：title 与插件 parseBt4gRss 一致，XML 解析后折叠连续空白并 trim；
        # description 的各段也做同一折叠，标题段才能与 title 相等、不会被误当成 format。
        title = re.sub(r'\s+', ' ', el.findtext('title') or '').strip()
        link = (el.findtext('link') or '').strip()
        guid = (el.findtext('guid') or '').strip()
        desc = html_unescape(el.findtext('description') or '')
        if not title and not link:
            continue
        # description 格式：title<br>5.82GB<br>Archive file<br>hash
        parts = [re.sub(r'\s+', ' ', re.sub(r'<[^>]+>', '', p)).strip() for p in re.split(r'<br\s*/?>', desc, flags=re.I)]
        parts = [p for p in parts if p]
        size_val = None
        fmt = None
        raw_hash = None
        for p in parts:
            if raw_hash is None:
                h = _normalize_info_hash(p)
                if h:
                    raw_hash = h
                    continue
            if size_val is None and re.search(r'[\d.,]+\s*[KMGTP]?i?B\b', p, re.I):
                size_val = _parse_size(p)
                continue
            if fmt is None and p != title:
                fmt = p
        magnet = link if link.lower().startswith('magnet:') else (magnet_of(raw_hash, title) if raw_hash else None)
        info_hash = raw_hash or _info_hash_of(magnet)
        out.append(item(
            'bt4g', title or link,
            id='bt4g:' + (info_hash or guid or title),
            type=_guess_type_from_title(title),
            size=size_val,
            createdAt=_rfc822_to_iso(el.findtext('pubDate') or ''),
            magnet=magnet,
            href=guid or None,
            infoHash=info_hash,
            format=fmt,
        ))
    return out


# ---- 2. SolidTorrents（eu 主域名 + to 备用） ----
# 真实数字类别（2026-12 用 /api/v1/search?category=all 实测）：
# 1=General/Other（混合内容）、2=Movies、3=TV、4=Anime、5=Software/Apps、
# 6=Games、7=Music、9=Books/Documents、10=Adult/XXX；8 未确认，按未知处理。
# 旧映射（1 Video / 2 Audio / 3 Document / 4 Image / 5 Application / 6 Archive）
# 与真实类别错位，会让电影变音乐、电视变文档，已废弃。
_SOLID_CAT_MAP = {
    2: 'Video',        # Movies
    3: 'Video',        # TV
    4: 'Video',        # Anime
    5: 'Application',  # Software / Apps
    6: 'Application',  # Games
    7: 'Audio',        # Music
    9: 'Document',     # Books / Documents
}
_SOLID_HOSTS = ['https://solidtorrents.eu', 'https://solidtorrents.to']
_SOLID_HTML_HOSTS = ['https://solidtorrents.eu', 'https://solidtorrents.to']
_BITSEARCH_HTML_HOST = 'https://bitsearch.eu'

# 阶段37：SolidTorrents / BitSearch 共用同一个后端免费额度（同 IP 计数）。
# 任一源收到 HTTP 429 + free-tier JSON 后记录 resetAt；重置前两个源的搜索与健康探测都直接走 HTML。
_SOLID_BITSEARCH_QUOTA_UNTIL = 0.0
_QUOTA_NO_RESET_COOLDOWN = 60.0
_SOLID_BITSEARCH_QUOTA_LOCK = threading.Lock()


class _SharedQuotaExceeded(RuntimeError):
    """SolidTorrents / BitSearch 共享的 free-tier 额度已耗尽。"""


def _iso_to_unix(value):
    if not isinstance(value, str) or not value.strip():
        return None
    try:
        dt = datetime.fromisoformat(value.strip().replace('Z', '+00:00'))
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    try:
        return dt.timestamp()
    except (OverflowError, OSError, ValueError):
        return None


def _free_tier_info(data):
    """只把 429 的 free-tier 额度 JSON 认作额度耗尽；返回 (is_free_tier, reset_ts)。"""
    if not isinstance(data, dict):
        return False, None
    limit = data.get('limit') if isinstance(data.get('limit'), dict) else {}
    msg = ' '.join(str(data.get(k) or '') for k in ('error', 'message'))
    lower_msg = msg.lower()
    is_free = ('free tier' in lower_msg or 'free_tier' in lower_msg
               or 'free_tier' in str(limit.get('type') or '').lower())
    if not is_free:
        return False, None
    return True, _iso_to_unix(limit.get('resetAt'))


def _free_tier_from_text(text):
    try:
        data = json.loads(text) if isinstance(text, str) else text
    except (TypeError, ValueError):
        return False, None
    return _free_tier_info(data)


def _record_shared_quota(reset_ts):
    now = time.time()
    until = reset_ts if reset_ts and reset_ts > now else now + _QUOTA_NO_RESET_COOLDOWN
    global _SOLID_BITSEARCH_QUOTA_UNTIL
    with _SOLID_BITSEARCH_QUOTA_LOCK:
        if until > _SOLID_BITSEARCH_QUOTA_UNTIL:
            _SOLID_BITSEARCH_QUOTA_UNTIL = until
    return until


def _shared_quota_active():
    return time.time() < _SOLID_BITSEARCH_QUOTA_UNTIL


def _reset_shared_quota():
    """测试/诊断用：清空进程内共享额度记录。"""
    global _SOLID_BITSEARCH_QUOTA_UNTIL
    with _SOLID_BITSEARCH_QUOTA_LOCK:
        _SOLID_BITSEARCH_QUOTA_UNTIL = 0.0


def _http_error_body(exc):
    """读取 urllib HTTPError 的响应体（fetch 带 gzip/deflate，需要先解压）。"""
    try:
        with exc:
            raw = _read_body(exc.fp, getattr(exc, 'body_deadline', None) or _request_deadline(TIMEOUT))
    except Exception:  # noqa: BLE001
        return ''
    headers = getattr(exc, 'headers', None)
    encoding = headers.get('Content-Encoding') if headers is not None else None
    try:
        raw = _decompress_body(raw, encoding)
    except Exception:  # noqa: BLE001
        pass
    return raw.decode('utf-8', 'ignore') if isinstance(raw, (bytes, bytearray)) else ''


def _solid_api_data(q, timeout=TIMEOUT):
    """SolidTorrents JSON API（双镜像竞速）。

    正常返回 payload；HTTP 429 + free-tier JSON 时记录共享 resetAt 并抛
    _SharedQuotaExceeded。HTTP 5xx、普通 429、JSON 解析失败等其它错误原样抛出，不触发 HTML 回退。
    """
    qs = 'q=%s&category=all&sort=seeders' % urllib.parse.quote(q)
    urls = ['%s/api/v1/search?%s' % (host, qs) for host in _SOLID_HOSTS]
    triggered = []

    def fetch_one(url):
        try:
            data = fetch_json(url, timeout=timeout)
        except urllib.error.HTTPError as exc:
            if exc.code == 429:
                is_free, reset_ts = _free_tier_from_text(_http_error_body(exc))
                if is_free:
                    _record_shared_quota(reset_ts)
                    triggered.append(True)
                    raise _SharedQuotaExceeded('SolidTorrents API 免费额度已用尽（429）')
            raise
        # TLS 握手失败走 curl 时 fetch() 会丢失 HTTP 状态码，但 free-tier JSON 仍可识别。
        is_free, reset_ts = _free_tier_info(data)
        if is_free:
            _record_shared_quota(reset_ts)
            triggered.append(True)
            raise _SharedQuotaExceeded('SolidTorrents API 免费额度已用尽（429）')
        # 在镜像竞速内部校验，避免先返回的错误页抢占有效结果。
        return dict(data, results=_checked_result_list(data, 'results', 'SolidTorrents'))

    try:
        return fetch_first(urls, fn=fetch_one)
    except Exception as exc:  # noqa: BLE001
        if triggered:
            raise _SharedQuotaExceeded('SolidTorrents API 免费额度已用尽（429）') from exc
        raise


def _bitsearch_api_data(q, timeout=TIMEOUT):
    """BitSearch JSON API；与 SolidTorrents 共用 free-tier 额度状态与检测规则。"""
    url = ('https://bitsearch.eu/api/v1/search?q=%s&page=1&limit=100'
           '&sort=seeders&order=desc' % urllib.parse.quote(q))
    try:
        data = fetch_json(url, timeout=timeout)
    except urllib.error.HTTPError as exc:
        if exc.code == 429:
            is_free, reset_ts = _free_tier_from_text(_http_error_body(exc))
            if is_free:
                _record_shared_quota(reset_ts)
                raise _SharedQuotaExceeded('BitSearch API 免费额度已用尽（429）') from exc
        raise
    is_free, reset_ts = _free_tier_info(data)
    if is_free:
        _record_shared_quota(reset_ts)
        raise _SharedQuotaExceeded('BitSearch API 免费额度已用尽（429）')
    if not isinstance(data, dict) or data.get('success') is not True:
        raise RuntimeError('BitSearch 返回错误')
    return dict(data, results=_checked_result_list(data, 'results', 'BitSearch'))


def _dedupe_by_hash(rows):
    seen = set()
    out = []
    for row, h in _identified_rows(rows):
        if h and h in seen:
            continue
        if h:
            seen.add(h)
        out.append(row)
    return out


def _solid_category_number(cat):
    """数字（或数字字符串）类别返回数值；缺失 / 非数字 / 布尔等返回 None。"""
    if isinstance(cat, bool) or cat is None:
        return None
    if isinstance(cat, int):
        return cat
    if isinstance(cat, float):
        return int(cat) if cat.is_integer() else None
    if isinstance(cat, str):
        s = cat.strip()
        if not s:
            return None
        try:
            n = float(s)
        except ValueError:
            return None
        if n != n or n in (float('inf'), float('-inf')):
            return None
        return int(n) if n.is_integer() else n
    return None


# 阶段37：HTML 搜索页的类别文本 → 现有 Solid 数字类别语义（与插件 solidCategoryNumberFromText 一致）。
# 规则：取第一个 / 之前的顶层类别为准；Other→1、Movies→2、TV→3、Anime→4、Softwares→5、
# Games→6、Music/AudioBook→7、Ebook/Course→9、XXX→10。AudioBook 统一按 7（现有 7=Music/Audio
# 的 Solid JSON 语义，不启用未确认的 8），插件 / 桌面同一份决策。
_SOLID_CATEGORY_TEXT_MAP = {
    'other': 1, 'general': 1,
    'movies': 2, 'movie': 2, 'films': 2, 'film': 2,
    'tv': 3, 'television': 3, 'series': 3,
    'anime': 4, 'animation': 4,
    'softwares': 5, 'software': 5, 'apps': 5, 'app': 5,
    'application': 5, 'applications': 5,
    'games': 6, 'game': 6, 'gaming': 6,
    'music': 7, 'audiobook': 7, 'audiobooks': 7, 'audio book': 7, 'audio books': 7,
    'ebook': 9, 'ebooks': 9, 'e-book': 9, 'e-books': 9, 'book': 9, 'books': 9,
    'course': 9, 'courses': 9, 'document': 9, 'documents': 9,
    'xxx': 10, 'adult': 10, 'porn': 10,
}


def _solid_category_from_text(cat):
    raw = str(cat if cat is not None else '').strip()
    if not raw:
        return None
    numeric = _solid_category_number(raw)
    if numeric is not None:
        return numeric
    lower = raw.lower()
    top = re.split(r'[/|>]', lower, maxsplit=1)[0].strip()
    if top in _SOLID_CATEGORY_TEXT_MAP:
        return _SOLID_CATEGORY_TEXT_MAP[top]
    # 顶层标签未知（如 "HD Movies"）时按完整文本里的明确类别词兜底；
    # 不把裸 "Audio" 当 Music，因此 "Other/Audio" 仍由顶层 Other 判为 1。
    if re.search(r'(?:^|[^a-z])(?:movies?|films?)(?![a-z])', lower):
        return 2
    if re.search(r'(?:^|[^a-z])(?:tv|television|series)(?![a-z])', lower):
        return 3
    if re.search(r'(?:^|[^a-z])(?:anime|animation)(?![a-z])', lower):
        return 4
    if re.search(r'(?:^|[^a-z])(?:softwares?|applications?|apps?)(?![a-z])', lower):
        return 5
    if re.search(r'(?:^|[^a-z])(?:games?|gaming)(?![a-z])', lower):
        return 6
    if re.search(r'(?:^|[^a-z])(?:music|audiobooks?)(?![a-z])', lower):
        return 7
    if re.search(r'(?:^|[^a-z])(?:ebooks?|e-books?|books?|courses?|documents?)(?![a-z])', lower):
        return 9
    if re.search(r'(?:^|[^a-z])(?:xxx|adult|porn)(?![a-z])', lower):
        return 10
    return None


def _solid_format(cat):
    """format（文件类型提示）：数字类别按真实映射；只有非数字字符串类别
    （例如 "Video"）才原样回退。未知数字（8 等）、缺失与其它类型一律 None，
    不再乱标 Image / Archive / Audio。"""
    num = _solid_category_number(cat)
    if num is not None:
        return _SOLID_CAT_MAP.get(num)
    if isinstance(cat, str) and cat.strip():
        return cat.strip()
    return None


def _solid_type(cat, title):
    """content type：4 动画、7 音乐、6 游戏；2 标题含动画强特征则动画否则电影；
    3 标题含动画强特征则动画否则剧集；5（Software/Apps）固定「其他」，不调用标题启发式，
    避免 Windows ISO / PC 游戏安装包等软件标题被误分到电影 / 游戏（format 仍为 Application）；
    1/8/9/10/缺失/其它类别沿用标题启发式（1 General 里的 Ubuntu ISO 也因 .iso 不在
    _VIDEOISH_RE 中而归「其他」）。"""
    num = _solid_category_number(cat)
    if num == 4:
        return '动画'
    if num == 7:
        return '音乐'
    if num == 6:
        return '游戏'
    if num == 5:
        return '其他'
    if num == 2:
        return '动画' if _has_strong_anime_title(title) else '电影'
    if num == 3:
        return '动画' if _has_strong_anime_title(title) else '剧集'
    return _guess_type_from_title(title)


def src_solidtorrents(q, typ, page, mode='broad'):
    core_tokens = _core_tokens(q)
    if _shared_quota_active():
        return _search_solid_html(q, core_tokens)
    try:
        data = _solid_api_data(q)
    except _SharedQuotaExceeded:
        # 只有 free-tier 额度耗尽才回退 HTML；其它 API 错误保留真实原因。
        return _search_solid_html(q, core_tokens)
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('SolidTorrents 接口均不可用：%s' % exc)
    out = []
    for r in data.get('results') or []:
        if not isinstance(r, dict):
            continue
        title = (r.get('title') or '').strip()
        if not title or not _matches_core_tokens(title, core_tokens):
            continue
        info_hash = _normalize_info_hash(r.get('infohash'))
        cat = r.get('category')
        fmt = _solid_format(cat)
        created = r.get('createdAt') or r.get('updatedAt') or None
        out.append(item(
            'solidtorrents', title,
            id='solidtorrents:' + (info_hash or str(r.get('_id') or title)),
            type=_solid_type(cat, title),
            size=r.get('size'),
            createdAt=created,
            magnet=r.get('magnet') or magnet_of(info_hash, title),
            href=('https://solidtorrents.to/torrents/%s' % info_hash) if info_hash else None,
            seeders=_int_or_none(r.get('seeders')),
            leechers=_int_or_none(r.get('leechers')),
            infoHash=info_hash,
            format=fmt,
            provider='solidtorrents',
        ))
    return _dedupe_by_hash(out)


# ---- 3. 萌番组（bangumi.moe POST JSON） ----
def _bangumi_moe_size(value):
    """萌番组 size 归一，与插件 parseSize / Android 同值：
    数值保留（浮点按 Math.round 取整），字符串用 _parse_size（如 '52.02 GB'）或纯整数解析，
    空 / 不可解析 / 负数 → None。"""
    if isinstance(value, bool) or value is None:
        return None
    if isinstance(value, int):
        return value if value >= 0 else None
    if isinstance(value, float):
        if value != value or value in (float('inf'), float('-inf')) or value < 0:
            return None
        return int(value + 0.5)
    if isinstance(value, str):
        s = value.strip()
        if not s:
            return None
        if re.fullmatch(r'\d+', s):
            return int(s)
        return _parse_size(s)
    return None


def _encode_uri_component(text):
    """等价于 JS encodeURIComponent：UTF-8 百分号编码，空格 %20（不用 +），
    保留 A-Za-z0-9 与 - _ . ! ~ * ' ( )；孤立代理项按 U+FFFD 处理（对齐插件 wellFormedText）。"""
    s = str(text if text is not None else '')
    s = re.sub(r'[\ud800-\udfff]', '\ufffd', s)
    return urllib.parse.quote(s, safe="!'()*-._~")


def _bangumi_moe_torrent_url(tid, title):
    """萌番组 .torrent 下载链接，与插件构造规则一致；_id 为空时返回 None。"""
    if not tid:
        return None
    return ('https://bangumi.moe/download/torrent/%s/%s.torrent'
            % (urllib.parse.quote(str(tid), safe=''), _encode_uri_component(title)))


def src_bangumi_moe(q, typ, page, mode='broad'):
    data = fetch_json_post('https://bangumi.moe/api/v2/torrent/search', {'query': q, 'p': 1})
    torrents = data.get('torrents') if isinstance(data, dict) else None
    out = []
    for r in torrents or []:
        if not isinstance(r, dict):
            continue
        title = (r.get('title') or '').strip()
        if not title:
            continue
        magnet = (r.get('magnet') or '').strip() or None
        info_hash = _normalize_info_hash(r.get('infoHash')) or _info_hash_of(magnet)
        if not magnet and info_hash:
            magnet = magnet_of(info_hash, title)
        team = r.get('team') if isinstance(r.get('team'), dict) else {}
        tid = str(r.get('_id') or '').strip()
        out.append(item(
            'bangumi_moe', title,
            id='bangumi_moe:' + (tid or info_hash or title),
            type=_anime_source_type(title),
            size=_bangumi_moe_size(r.get('size')),
            createdAt=r.get('publish_time') or None,
            magnet=magnet,
            href=('https://bangumi.moe/torrent/' + tid) if tid else None,
            torrent=_bangumi_moe_torrent_url(tid, title),
            seeders=_int_or_none(r.get('seeders')),
            leechers=_int_or_none(r.get('leechers')),
            publisher=(team.get('name') or '').strip(),
            infoHash=info_hash,
        ))
    return out


# ---- 4. 蜜柑计划（mikanani.me RSS + mikanime.tv 备用） ----
_MIKAN_HOSTS = ['https://mikanani.me', 'https://mikanime.tv']
_HEX40_RE = re.compile(r'([0-9a-fA-F]{40})')


def src_mikan(q, typ, page, mode='broad'):
    qs = urllib.parse.quote(q)
    urls = ['%s/RSS/Search?searchstr=%s' % (host, qs) for host in _MIKAN_HOSTS]
    try:
        root = fetch_first(urls, fn=_search_rss_root)
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('蜜柑计划接口均不可用：%s' % exc)
    out = []
    for el in root.iter('item'):
        title = (el.findtext('title') or '').strip()
        link = (el.findtext('link') or '').strip()
        if not title and not link:
            continue
        enclosure = el.find('enclosure')
        enc_url = (enclosure.get('url') or '').strip() if enclosure is not None else ''
        enc_len = _int_or_none(enclosure.get('length')) if enclosure is not None else None
        content_len = _int_or_none(el.findtext('{https://mikanani.me/0.1/}contentLength'))
        if content_len is None:
            for child in el:
                if child.tag.endswith('contentLength') and child.text:
                    content_len = _int_or_none(child.text)
                    break
        hm = _HEX40_RE.search(enc_url) or _HEX40_RE.search(link)
        info_hash = _normalize_info_hash(hm.group(1)) if hm else None
        out.append(item(
            'mikan', title or link,
            id='mikan:' + (info_hash or link or title),
            type=_anime_source_type(title or link),
            size=content_len if content_len is not None else enc_len,
            createdAt=_rfc822_to_iso(el.findtext('pubDate') or ''),
            magnet=magnet_of(info_hash, title) if info_hash else None,
            torrent=enc_url or None,
            href=link or None,
            infoHash=info_hash,
        ))
    return out


# ---- 5. TokyoTosho（RSS；.se + tokyo-tosho.net 双镜像） ----
# .se 走 Cloudflare；旧 .info 域名长期超时（2026-12 实测 Node fetch 12s+ 无响应）已弃用，
# 备用镜像改为实测可返回完整 RSS 的 tokyo-tosho.net。搜索与 _probe_source 共用该 host 列表。
_TOKYOTOSHO_HOSTS = ('www.tokyotosho.se', 'tokyo-tosho.net')
_TT_MAGNET_RE = re.compile(r'magnet:\?[^"\'<>\s]+', re.I)
_TT_SIZE_RE = re.compile(r'Size:\s*([\d.,]+\s*[KMGTP]?i?B)', re.I)
_TT_SUBMITTER_RE = re.compile(r'Submitter:\s*([^<\r\n]+)', re.I)


def _tt_is_rss(text):
    """阶段 89：TokyoTosho 响应是否为 RSS（含零结果时只返回 RSS 尾部的响应）。

    2026-12-29 实测：查询无结果时站点返回 HTTP 200，正文只有 `</channel> </rss>`（17 字节），
    缺少开头的 `<rss>`/`<item>`。旧校验把它当成「非 RSS」错误，用户搜不到结果时会看到源不可用；
    实际这是合法空结果，应返回空列表。HTML 错误页仍判为无效。
    """
    if not text or not text.strip():
        return False
    low = text.lower()
    if '<rss' in low or '<item' in low:
        return True
    if '<html' in low:
        return False
    return '</rss>' in low or '</channel>' in low


def _tt_is_empty_rss(text):
    """阶段 89：只有 RSS 尾部、没有任何条目的合法空结果（不能交给 ET.fromstring）。"""
    low = (text or '').lower()
    if '<rss' in low or '<item' in low or '<html' in low:
        return False
    return '</rss>' in low or '</channel>' in low


def src_tokyotosho(q, typ, page, mode='broad'):
    urls = [
        'https://%s/rss.php?terms=%s' % (host, urllib.parse.quote(q))
        for host in _TOKYOTOSHO_HOSTS
    ]
    try:
        raw = fetch_first(
            urls,
            fn=lambda u: fetch(u, timeout=SLOW_SOURCE_TIMEOUT).decode('utf-8', 'ignore'),
            validator=_tt_is_rss,
        )
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('TokyoTosho 接口均不可用：%s' % exc)
    if _tt_is_empty_rss(raw):
        return []
    root = ET.fromstring(raw)
    out = []
    for el in root.iter('item'):
        title = (el.findtext('title') or '').strip()
        link = (el.findtext('link') or '').strip()
        guid = (el.findtext('guid') or '').strip()
        cat = (el.findtext('category') or '').strip()
        desc = html_unescape(el.findtext('description') or '')
        if not title and not link:
            continue
        mag_m = _TT_MAGNET_RE.search(desc)
        magnet = html_unescape(mag_m.group(0)) if mag_m else None
        info_hash = _info_hash_of(magnet)
        size_m = _TT_SIZE_RE.search(desc)
        sub_m = _TT_SUBMITTER_RE.search(desc)
        out.append(item(
            'tokyotosho', title or link,
            id='tokyotosho:' + (info_hash or guid or title),
            type=_acgnx_type(cat, title),
            size=_parse_size(size_m.group(1)) if size_m else None,
            createdAt=_rfc822_to_iso(el.findtext('pubDate') or ''),
            magnet=magnet or (magnet_of(info_hash, title) if info_hash else None),
            torrent=link if link and not link.lower().startswith('magnet:') else None,
            href=guid or None,
            publisher=sub_m.group(1).strip() if sub_m else '',
            infoHash=info_hash,
            format=cat or None,
        ))
    return out


# ---- 6. LimeTorrents（limetorrents.lol searchrss） ----
_LIME_SEEDS_RE = re.compile(r'Seeds:\s*(\d+)', re.I)
_LIME_LEECH_RE = re.compile(r'Leechers?:\s*(\d+)', re.I)


def _rss_tag(block, tag):
    return (block.findtext(tag) or '').strip()


def src_limetorrents(q, typ, page, mode='broad'):
    url = _LIME_RSS + urllib.parse.quote(q, safe='') + '/'
    root = _search_rss_root(url, allow_inline_script=True)
    core_tokens = _core_tokens(q)
    out = []
    for block in root.iterfind('channel/item'):
        title = _rss_tag(block, 'title')
        if not title or not _matches_core_tokens(title, core_tokens):
            continue
        link = _rss_tag(block, 'link')
        cat = _rss_tag(block, 'category')
        size_txt = _rss_tag(block, 'size')
        desc = _rss_tag(block, 'description')
        enclosure = block.find('enclosure')
        enc_url = enclosure.get('url', '').strip() if enclosure is not None else ''
        hm = _HEX40_RE.search(enc_url) or _HEX40_RE.search(link)
        info_hash = _normalize_info_hash(hm.group(1)) if hm else None
        seeds_m = _LIME_SEEDS_RE.search(desc)
        leech_m = _LIME_LEECH_RE.search(desc)
        out.append(item(
            'limetorrents', title,
            id='limetorrents:' + (info_hash or link or title),
            type=_knaben_type(cat, title),
            size=_parse_size(size_txt) if size_txt else None,
            createdAt=_rfc822_to_iso(_rss_tag(block, 'pubDate')),
            magnet=magnet_of(info_hash, title) if info_hash else None,
            torrent=enc_url or None,
            href=link or None,
            seeders=_int_or_none(seeds_m.group(1)) if seeds_m else None,
            leechers=_int_or_none(leech_m.group(1)) if leech_m else None,
            infoHash=info_hash,
            format=cat or None,
        ))
    return out


# ---- 7. TorrentDownloads（torrentdownloads.pro RSS） ----
def src_torrentdownloads(q, typ, page, mode='broad'):
    url = _DOWNLOADS_RSS + urllib.parse.quote(q)
    root = _search_rss_root(url, allow_inline_script=True)
    core_tokens = _core_tokens(q)
    out = []
    for block in root.iterfind('channel/item'):
        title = _rss_tag(block, 'title')
        if not title or not _matches_core_tokens(title, core_tokens):
            continue
        info_hash = _normalize_info_hash(_rss_tag(block, 'info_hash'))
        cat = _rss_tag(block, 'category')
        link = _rss_tag(block, 'link')
        if link and not link.startswith('http'):
            link = 'https://www.torrentdownloads.pro' + (link if link.startswith('/') else '/' + link)
        size_raw = _rss_tag(block, 'size')
        size_val = _int_or_none(size_raw) if size_raw.isdigit() else _parse_size(size_raw)
        out.append(item(
            'torrentdownloads', title,
            id='torrentdownloads:' + (info_hash or link or title),
            type=_knaben_type(cat, title),
            size=size_val,
            createdAt=_rfc822_to_iso(_rss_tag(block, 'pubDate')),
            magnet=magnet_of(info_hash, title) if info_hash else None,
            href=link or None,
            seeders=_int_or_none(_rss_tag(block, 'seeders')),
            leechers=_int_or_none(_rss_tag(block, 'leechers')),
            infoHash=info_hash,
            format=cat or None,
        ))
    return out


# ---- 新增磁力源：BitSearch / BTGoogle / AnimeTosho / Rutor ----
# 2026-12-25 实测可用；四个源都在结果中直接给出磁力 / infoHash，带做种数等元数据。

def _html_text(fragment):
    """把 HTML 片段转成纯文本：去标签、反转义实体、折叠空白。"""
    return re.sub(r'\s+', ' ', html_unescape(re.sub(r'<[^>]+>', ' ', fragment or ''))).strip()


def _iso_utc(year, month, day, hour=0, minute=0):
    return '%04d-%02d-%02dT%02d:%02d:00Z' % (year, month, day, hour, minute)


# ---- 阶段37：SolidTorrents / BitSearch HTML 搜索页解析（同一套卡片结构） ----
# 真实卡片字段：h3 a[href="/torrent/<listingId>"][data-listed-torrent] 标题；
# 首个 .torrent-result-meta 内的 <span> 依次为类别 / 大小 / MM/DD/YYYY 日期；
# data-swarm-field="seeders|leechers"；/download/torrent/<hash> 下载链接；
# HTML 实体编码的原始 magnet（含 tr tracker 参数）。

_HTML_CARD_START_RE = re.compile(
    r'<div\b[^>]*class="[^"]*\btorrent-result-card\b[^"]*"[^>]*>', re.I)


def _html_attr(attrs, name):
    m = re.search(r'\b' + re.escape(name) + r'\s*=\s*"([^"]*)"', attrs or '', re.I)
    return html_unescape(m.group(1)) if m else None


def _absolute_http_url(href, base):
    raw = str(href or '').strip()
    if not raw:
        return None
    # 与插件 new URL(href, base).href 对齐：只转义空格/非 ASCII/不安全字符，
    # 保留已有的 %XX 与查询串分隔符（& = ? : / 等）。
    try:
        raw = urllib.parse.quote(raw, safe="/:?&=#%@+;,$[]!~*'()-._")
    except Exception:  # noqa: BLE001
        pass
    try:
        u = urllib.parse.urljoin(base, raw)
        base_u = urllib.parse.urlparse(base)
        parsed = urllib.parse.urlparse(u)
    except ValueError:
        return None
    if parsed.scheme not in ('http', 'https'):
        return None
    # 阶段38：只允许与实际成功页面同 host（含端口）的绝对/相对 URL；
    # 外域绝对 URL、协议相对外域 //evil.example/... 一律丢弃。
    if (parsed.hostname or '').lower() != (base_u.hostname or '').lower():
        return None
    try:
        p_port = parsed.port or (443 if parsed.scheme == 'https' else 80)
        b_port = base_u.port or (443 if base_u.scheme == 'https' else 80)
    except ValueError:
        return None
    if p_port != b_port:
        return None
    return u


def _solid_html_iso_date(text):
    """MM/DD/YYYY → UTC ISO（12/3/2018 → 2018-12-03T00:00:00.000Z）；非法日期返回 None。"""
    m = re.match(r'^\s*(\d{1,2})/(\d{1,2})/(\d{4})\s*$', str(text or ''))
    if not m:
        return None
    month, day, year = int(m.group(1)), int(m.group(2)), int(m.group(3))
    if not (1 <= month <= 12 and 1 <= day <= 31):
        return None
    try:
        dt = datetime(year, month, day, tzinfo=timezone.utc)
    except ValueError:
        return None
    return dt.strftime('%Y-%m-%dT%H:%M:%S.000Z')


def _swarm_field(block, field):
    m = re.search(r'<span\b[^>]*\bdata-swarm-field="' + re.escape(field)
                  + r'"[^>]*>([\s\S]*?)</span>', block, re.I)
    return _peer_count(_html_text(m.group(1))) if m else None


def _parse_solid_style_card(block, source, base_url, default_base):
    h3 = re.search(r'<h3\b[^>]*>([\s\S]*?)</h3>', block, re.I)
    anchor = re.search(r'<a\b([^>]*)>([\s\S]*?)</a>', h3.group(1), re.I) if h3 else None
    if not anchor:
        return None
    attrs = anchor.group(1)
    href = _html_attr(attrs, 'href')
    if not href:
        return None
    title = _html_text(anchor.group(2))
    if not title:
        return None
    listing_id = (_html_attr(attrs, 'data-listed-torrent') or '').strip()
    base = base_url or default_base
    detail_href = _absolute_http_url(href, base)

    # 原始 magnet 是 HTML 实体编码的 href；反转义后保留全部 tracker 参数（不重建）。
    mag_m = re.search(r'\bhref="(magnet:[^"]*)"', block, re.I)
    magnet_candidate = html_unescape(mag_m.group(1)).strip() if mag_m else ''
    if magnet_candidate and not magnet_candidate.lower().startswith('magnet:?'):
        magnet_candidate = ''
    ids, valid_magnet, conflict = _magnet_identity(magnet_candidate)
    download_m = re.search(r'\bhref="(/download/torrent/[^"]*)"', block, re.I)
    download_href = html_unescape(download_m.group(1)).strip() if download_m else ''
    download_hash = None
    if download_href:
        hm = re.search(r'/download/torrent/([0-9a-fA-F]{40}|[a-zA-Z2-7]{32})(?![a-zA-Z0-9])', download_href)
        if hm:
            download_hash = _normalize_info_hash(hm.group(1))
    info_hash = download_hash or (ids.get('urn:btih') if valid_magnet else None)
    if not info_hash and not valid_magnet and not conflict:
        return None
    torrent = _absolute_http_url(download_href, base) if download_href else None

    # 首个 meta 块的文本：类别 / 大小 / 日期（按形状定位大小与日期，避免缺字段串位）。
    meta_m = re.search(
        r'<div\b[^>]*class="[^"]*torrent-result-meta[^"]*"[^>]*>([\s\S]*?)</div>',
        block, re.I)
    meta_texts = [_html_text(x) for x in re.findall(
        r'<span(?:\s[^>]*)?>([\s\S]*?)</span>', meta_m.group(1), re.I)] if meta_m else []
    category_text = meta_texts[0] if meta_texts else ''
    size_text = next((t for t in meta_texts
                      if _parse_size(t) is not None
                      and re.search(r'\d[\d.,]*\s*(?:[KMGTP]i?)?B(?![a-z])', t, re.I)), '')
    date_text = next((t for t in meta_texts if _solid_html_iso_date(t)), '')
    category = _solid_category_from_text(category_text)
    return item(
        source, title,
        id=source + ':' + (listing_id or info_hash or href),
        type=_solid_type(category, title),
        size=_parse_size(size_text) if size_text else None,
        createdAt=_solid_html_iso_date(date_text),
        # 同时交给统一判定，既不能用磁力掩盖下载地址的不同标识，也不能反过来。
        magnet=magnet_candidate or magnet_of(info_hash, title),
        torrent=torrent,
        href=detail_href,
        seeders=_swarm_field(block, 'seeders'),
        leechers=_swarm_field(block, 'leechers'),
        infoHash=info_hash,
        format=_solid_format(category),
        provider=source,
    )


def _parse_solid_style_listing_html(html, source, base_url, default_base, label):
    if isinstance(html, (bytes, bytearray)):
        raw = html.decode('utf-8', 'ignore')
    else:
        raw = html or ''
    if not raw.strip():
        raise RuntimeError(label + ' 返回空响应')
    starts = [m.start() for m in _HTML_CARD_START_RE.finditer(raw)]
    if not starts:
        # 真实 0 结果页：空 .torrent-results 容器 + "Found 0 results" / 可见 "No results found"。
        has_container = re.search(r'class="[^"]*\btorrent-results\b[^"]*"', raw, re.I)
        count_m = re.search(
            r'Found\s*(?:<[^>]+>\s*)*([0-9,]+)\s*(?:</[^>]+>\s*)*results', raw, re.I)
        count = int(count_m.group(1).replace(',', '')) if count_m else None
        no_results = re.search(r'<h3\b[^>]*>\s*No results found\s*</h3>', raw, re.I)
        if has_container and ((count is not None and count == 0) or no_results):
            return []
        raise RuntimeError(label + ' 页面结构异常（可能被验证页或拦截页替换）')
    out = []
    for i, start in enumerate(starts):
        end = starts[i + 1] if i + 1 < len(starts) else len(raw)
        row = _parse_solid_style_card(raw[start:end], source, base_url, default_base)
        if not row:
            continue
        out.append(row)
    if not out:
        raise RuntimeError(label + ' 页面结构异常（结果卡片无法解析）')
    return _dedupe_by_hash(out)


def parse_solidtorrents_html(html, base_url='https://solidtorrents.eu'):
    return _parse_solid_style_listing_html(
        html, 'solidtorrents', base_url, 'https://solidtorrents.eu', 'SolidTorrents')


def parse_bitsearch_html(html, base_url='https://bitsearch.eu'):
    return _parse_solid_style_listing_html(
        html, 'bitsearch', base_url, 'https://bitsearch.eu', 'BitSearch')


def _search_solid_html(q, core_tokens=None, timeout=TIMEOUT):
    qs = 'q=%s&sortBy=seeders&order=desc&page=1' % urllib.parse.quote(q)
    urls = ['%s/search?%s' % (host, qs) for host in _SOLID_HTML_HOSTS]

    def fetch_one(url):
        raw = fetch(url, timeout=timeout).decode('utf-8', 'ignore')
        rows = parse_solidtorrents_html(raw, url)
        if core_tokens:
            rows = [r for r in rows if _matches_core_tokens(r.get('title') or '', core_tokens)]
        return rows

    try:
        rows = fetch_first(urls, fn=fetch_one)
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('SolidTorrents HTML 回退不可用：%s' % exc)
    return _dedupe_by_hash(rows)


def _search_bitsearch_html(q, timeout=TIMEOUT):
    url = '%s/search?q=%s&sortBy=seeders&order=desc&page=1' % (
        _BITSEARCH_HTML_HOST, urllib.parse.quote(q))
    try:
        raw = fetch(url, timeout=timeout).decode('utf-8', 'ignore')
        rows = parse_bitsearch_html(raw, url)
    except Exception as exc:  # noqa: BLE001
        raise RuntimeError('BitSearch HTML 回退不可用：%s' % exc)
    return _dedupe_by_hash(rows)


def _bitsearch_count(value):
    """BitSearch 个别条目会返回 ~2^32 的溢出计数；统一复用 _peer_count 清洗。"""
    return _peer_count(value)


def src_bitsearch(q, typ, page, mode='broad'):
    if _shared_quota_active():
        return _search_bitsearch_html(q)
    try:
        data = _bitsearch_api_data(q)
    except _SharedQuotaExceeded:
        return _search_bitsearch_html(q)
    out = []
    for r in data.get('results') or []:
        if not isinstance(r, dict):
            continue
        title = str(r.get('title') or '').strip()
        info_hash = _normalize_info_hash(str(r.get('infohash') or ''))
        if not title or not info_hash:
            continue
        created = r.get('createdAt') or r.get('updatedAt')
        # 阶段37：BitSearch API 的 category 与 SolidTorrents 同一数字类别语义（真实样本
        # 5=Software、9=Books、1=General）；HTML 回退的类别文本也归一成同一数字后复用这套决策。
        category = _solid_category_from_text(r.get('category'))
        out.append(item(
            'bitsearch', title,
            id='bitsearch:' + str(r.get('id') or info_hash),
            type=_solid_type(category, title),
            size=r.get('size'),
            createdAt=created if isinstance(created, str) else None,
            magnet=r.get('magnet') or magnet_of(info_hash, title),
            seeders=_bitsearch_count(r.get('seeders')),
            leechers=_bitsearch_count(r.get('leechers')),
            infoHash=info_hash,
            format=_solid_format(category),
            provider='bitsearch',
        ))
    return _dedupe_by_hash(out)


def src_btgoogle(q, typ, page, mode='broad'):
    url = ('https://btgoogle.com/partials/search/results?q=%s'
           '&sort=relevance&page=1' % urllib.parse.quote(q))
    raw = fetch(url).decode('utf-8', 'ignore')
    if not raw.strip():
        raise RuntimeError('BTGoogle 返回空响应')
    rows = raw.split('<div class="row">')[1:]
    if not rows:
        low = raw.lower()
        if 'no results' in low or 'found <strong>0' in low:
            return []
        raise RuntimeError('BTGoogle 返回异常页面')
    out = []
    for block in rows:
        tm = re.search(r'<a class="rname" href="([^"]+)">(.*?)</a>', block, re.S)
        mm = re.search(r'data-magnet="([^"]+)"', block)
        if not tm or not mm:
            continue
        title = _html_text(tm.group(2))
        magnet = html_unescape(mm.group(1)).strip()
        # BTGoogle 原先重建磁力并去掉了 Tracker。仅统一首个十六进制 xt 大小写，保留原参数供完整校验。
        magnet = re.sub(r'^magnet:\?xt=urn:btih:[\da-fA-F]{40}(?=&|$)',
                        lambda m: m.group(0).lower(), magnet)
        hm = re.search(r'/info/([0-9a-fA-F]{40})(?![a-zA-Z0-9])', tm.group(1))
        info_hash = _normalize_info_hash(hm.group(1)) if hm else None
        _, valid, conflict = _magnet_identity(magnet)
        if not title or not (info_hash or valid or conflict):
            continue
        sm = re.search(r'<span class="size">(.*?)</span>', block, re.S)
        sd = re.search(r'<span class="seed[^"]*">\s*(\d+)\s*</span>', block, re.S)
        dt = re.search(r'<span class="src">(\d{4}-\d{2}-\d{2})</span>', block)
        href = tm.group(1).strip()
        if href.startswith('/'):
            href = 'https://btgoogle.com' + href
        out.append(item(
            'btgoogle', title,
            id='btgoogle:' + (info_hash or href),
            type=_guess_type_from_title(title),
            size=_parse_size(_html_text(sm.group(1))) if sm else None,
            createdAt=(dt.group(1) + 'T00:00:00Z') if dt else None,
            magnet=magnet,
            href=href if href.startswith('http') else None,
            seeders=_int_or_none(sd.group(1)) if sd else None,
            infoHash=info_hash,
        ))
    return out


def src_animetosho(q, typ, page, mode='broad'):
    url = 'https://animetosho.org/search?q=%s&page=0' % urllib.parse.quote(q)
    return _parse_animetosho(fetch(url).decode('utf-8', 'ignore'))


def _parse_animetosho(raw):
    raw = re.sub(r'<!--.*?-->|<(script|style)\b[^>]*>.*?</\1\s*>', '', raw, flags=re.I | re.S)
    title = re.search(r'<title\b[^>]*>([^<]*)</title\s*>', raw, re.I)
    # 站名来自页面标题。head 和搜索词回显可能含“No results”，不能作为空列表证据。
    raw = re.sub(r'<(head|title)\b[^>]*>.*?</\1\s*>|<h2\b[^>]*\bid=["\']title["\'][^>]*>.*?</h2\s*>',
                 ' ', raw, flags=re.I | re.S)
    starts = [m.start() for m in re.finditer(r'<div class="home_list_entry(?:\s[^"]*)?"', raw)]
    if not starts:
        if (title and re.search(r'\banime\s*tosho\b', title.group(1), re.I) and
                re.search(r'\b(?:no (?:matching )?(?:results?|entries|matches|torrents?|releases?)'
                          r'|nothing found|0 results?)\b', _html_text(raw), re.I)):
            return []
        raise RuntimeError('AnimeTosho 返回异常页面')
    out = []
    for i, start in enumerate(starts):
        end = starts[i + 1] if i + 1 < len(starts) else len(raw)
        block = raw[start:end]
        lm = re.search(r'<div class="link">\s*<a\s+href="([^"]+)"[^>]*>(.*?)</a>', block, re.S)
        mm = re.search(r'<a\s+href="(magnet:\?[^"]+)"', block, re.I)
        if not lm or not mm:
            continue
        title = _html_text(lm.group(2))
        magnet = html_unescape(mm.group(1)).strip()
        ids, valid, conflict = _magnet_identity(magnet)
        info_hash = ids.get('urn:btih') if valid else None
        if not title or not (valid or conflict):
            continue
        size_val = None
        sm = re.search(r'<div class="size" title="([^"]*)"', block)
        if sm:
            bm = re.search(r'([\d,]+)\s*bytes', sm.group(1), re.I)
            if bm:
                size_val = _int_or_none(bm.group(1).replace(',', ''))
            else:
                size_val = _parse_size(sm.group(1))
        if size_val is None:
            sz = re.search(r'<div class="size"[^>]*>(.*?)</div>', block, re.S)
            if sz:
                size_val = _parse_size(_html_text(sz.group(1)))
        pm = re.search(r'<span title="Seeders:\s*(\d+)\s*/\s*Leechers:\s*(\d+)"', block)
        dm = re.search(r'<div class="date" title="([^"]+)"', block)
        createdAt = None
        if dm:
            dtm = re.search(r'(\d{2})/(\d{2})/(\d{4})\s+(\d{2}):(\d{2})', dm.group(1))
            if dtm:
                createdAt = _iso_utc(int(dtm.group(3)), int(dtm.group(2)), int(dtm.group(1)),
                                     int(dtm.group(4)), int(dtm.group(5)))
        fm = re.search(r'<em>\((\d+)\s+files?\)</em>', block)
        torm = re.search(r'<a\s+href="([^"]+\.torrent)"[^>]*class="dllink"', block) \
            or re.search(r'<a\s+href="([^"]+\.torrent)"', block)
        out.append(item(
            'animetosho', title,
            id='animetosho:' + (info_hash or lm.group(1)),
            type=_anime_source_type(title),
            size=size_val,
            createdAt=createdAt,
            magnet=magnet,
            torrent=html_unescape(torm.group(1)) if torm else None,
            href=html_unescape(lm.group(1)),
            seeders=_int_or_none(pm.group(1)) if pm else None,
            leechers=_int_or_none(pm.group(2)) if pm else None,
            infoHash=info_hash,
            fileCount=_int_or_none(fm.group(1)) if fm else None,
        ))
    if not out:
        raise RuntimeError('AnimeTosho 列表格式异常')
    return out


_RUTOR_MONTHS = {
    'янв': 1, 'фев': 2, 'мар': 3, 'апр': 4, 'май': 5, 'июн': 6,
    'июл': 7, 'авг': 8, 'сен': 9, 'окт': 10, 'ноя': 11, 'дек': 12,
}


def _rutor_date(text):
    s = _html_text(text)
    m = re.match(r'(\d{1,2})\s+([^\s]+)\s+(\d{2,4})', s)
    if not m:
        return None
    month = _RUTOR_MONTHS.get(m.group(2)[:3].lower())
    if not month:
        return None
    year = int(m.group(3))
    if year < 100:
        year += 2000
    return _iso_utc(year, month, int(m.group(1)))


def _first_int(fragment):
    m = re.search(r'\d+', _html_text(fragment))
    return int(m.group(0)) if m else None


_RUTOR_SIZE_RE = re.compile(r'\d[\d.,]*\s*(?:[KMGTP]i?)?B(?![a-z])', re.I)


def _rutor_size(block):
    """Rutor 的 `<td align="right">` 同时承载体积与评论数（如只有数字 `5`）；
    遍历所有 right 单元格，只取带有效尺寸单位的那个，找不到返回 None。"""
    for m in re.finditer(r'<td align="right">(.*?)</td>', block or '', re.S):
        text = _html_text(m.group(1))
        if not _RUTOR_SIZE_RE.search(text):
            continue
        size = _parse_size(text)
        if size is not None:
            return size
    return None


def src_rutor(q, typ, page, mode='broad'):
    term = str(q or '').replace('&', 'AND')
    url = 'https://rutor.info/search/0/0/100/0/%s' % urllib.parse.quote(term, safe='')
    raw = fetch(url).decode('utf-8', 'ignore')
    out = []
    for m in re.finditer(r'<tr class="(?:gai|tum)">(.*?)</tr>', raw, re.S):
        block = m.group(1)
        mm = re.search(r'href="(magnet:\?[^"]+)"', block, re.I)
        tm = re.search(r'<a href="(/torrent/[^"]+)"[^>]*>(.*?)</a>', block, re.S)
        if not mm or not tm:
            continue
        title = _html_text(tm.group(2))
        magnet = html_unescape(mm.group(1)).strip()
        ids, valid, conflict = _magnet_identity(magnet)
        info_hash = ids.get('urn:btih') if valid else None
        if not title or not (valid or conflict):
            continue
        gm = re.search(r'<span class="green">(.*?)</span>', block, re.S)
        rm = re.search(r'<span class="red">(.*?)</span>', block, re.S)
        dm = re.search(r'<td[^>]*>(.*?)</td>', block, re.S)
        dl = re.search(r'<a class="downgif" href="([^"]+)"', block)
        torrent = None
        if dl:
            torrent = html_unescape(dl.group(1))
            if torrent.startswith('//'):
                torrent = 'https:' + torrent
            elif torrent.startswith('/'):
                torrent = 'https://rutor.info' + torrent
        out.append(item(
            'rutor', title,
            id='rutor:' + (info_hash or tm.group(1)),
            type=_guess_type_from_title(title),
            size=_rutor_size(block),
            createdAt=_rutor_date(dm.group(1)) if dm else None,
            magnet=magnet,
            torrent=torrent,
            href='https://rutor.info' + html_unescape(tm.group(1)),
            seeders=_first_int(gm.group(1)) if gm else None,
            leechers=_first_int(rm.group(1)) if rm else None,
            infoHash=info_hash,
        ))
    return out


SOURCES = {
    'animes': src_animes,
    'clm': src_clm,
    'tpb': src_tpb,
    'nyaa': src_nyaa,
    'dmhy': src_dmhy,
    'eztv': src_eztv,
    'knaben': src_knaben,
    'acgnx': src_acgnx,
    'torrents_csv': src_torrents_csv,
    'yts': src_yts,
    'bt4g': src_bt4g,
    'solidtorrents': src_solidtorrents,
    'bangumi_moe': src_bangumi_moe,
    'mikan': src_mikan,
    'tokyotosho': src_tokyotosho,
    'limetorrents': src_limetorrents,
    'torrentdownloads': src_torrentdownloads,
    'bitsearch': src_bitsearch,
    'btgoogle': src_btgoogle,
    'animetosho': src_animetosho,
    'rutor': src_rutor,
}


# 同一 infoHash 的类型裁决（与线程完成顺序无关；对照插件 sources.js 的 SOURCE_PRIORITY /
# ANIME_AUTHORITATIVE_SOURCES / resolveMergedType 整理为集合裁决）：
# 1) 「其他」视为未知：不参与竞争，也绝不清掉具体类型；
# 2) 动画与电影/剧集冲突：只有可信动画（来自动画权威源，或标题有动画强特征）保留动画，
#    否则采用电影/剧集；
# 3) 其余具体类型冲突：先比固定来源优先级，再比 TYPE_ENUM 的固定类型顺序。
_TYPE_SOURCE_PRIORITY = {
    'animes': 6,
    'dmhy': 5, 'acgnx': 5, 'bangumi_moe': 5, 'mikan': 5,
    'nyaa': 4, 'tokyotosho': 4, 'animetosho': 4,
    'clm': 3, 'knaben': 3, 'bt4g': 3, 'solidtorrents': 3, 'bitsearch': 3,
    'tpb': 2, 'torrents_csv': 2, 'yts': 2, 'limetorrents': 2,
    'torrentdownloads': 2, 'btgoogle': 2, 'rutor': 2,
    'eztv': 1,
}
# 来源本身的类别足以证明是动画的站点（与插件 ANIME_AUTHORITATIVE_SOURCES 一致）；
# 其它来源必须标题带强特征，「动画」才可信。
_ANIME_AUTHORITATIVE_SOURCES = frozenset([
    'animes', 'nyaa', 'dmhy', 'acgnx', 'bangumi_moe', 'mikan',
    'tokyotosho', 'animetosho', 'knaben', 'yts',
])
_TYPE_TIE_BREAK = {name: i for i, name in enumerate(TYPE_ENUM)}


def _is_trusted_anime_row(row):
    """该行的「动画」是否可信：类型为动画，且来源权威或标题有动画强特征。"""
    if not row or (row.get('type') or '其他') != '动画':
        return False
    if str(row.get('source') or '') in _ANIME_AUTHORITATIVE_SOURCES:
        return True
    return _has_strong_anime_title(row.get('title') or '')


def _type_rank(row):
    """单行具体类型的固定比较键：来源优先级高者优先，同级按 TYPE_ENUM 顺序。"""
    t = row.get('type') or '其他'
    return (_TYPE_SOURCE_PRIORITY.get(str(row.get('source') or ''), 0),
            -_TYPE_TIE_BREAK.get(t, len(TYPE_ENUM)))


def _resolve_merged_type(rows):
    """对同一去重键的全部候选行做与到达顺序无关的类型裁决。"""
    specific = [r for r in rows if (r.get('type') or '其他') != '其他']
    if not specific:
        return '其他'
    anime = [r for r in specific if r.get('type') == '动画']
    features = [r for r in specific if r.get('type') in ('电影', '剧集')]
    if anime and features:
        trusted = [r for r in anime if _is_trusted_anime_row(r)]
        candidates = trusted or features
    else:
        candidates = specific
    return max(candidates, key=_type_rank).get('type') or '其他'


# --------------------------------------------------------------------------
# 限流 / 服务暂不可用错误识别、一次退避重试与友好文案（阶段 14）
# --------------------------------------------------------------------------

# 「HTTP 429」「HTTP Error 503: ...」「HTTPError: 429」「HTTP/1.1 504」等状态码写法
_HTTP_STATUS_RE = re.compile(
    r'(?i)\bhttp(?:\s*error)?(?:\s*/\s*\d(?:\.\d)?)?[\s:]+(\d{3})\b')
_RATE_LIMIT_RE = re.compile(
    r'(?i)(?:触发限流\s*[（(]\s*429\s*[）)]'
    r'|\b429\s+too\s+many\s+requests\b'
    r'|\brate[\s_-]*limit(?:ed|ing)?\b'
    r'|\btoo\s+many\s+requests\b)')
_UNAVAILABLE_RE = re.compile(
    r'(?i)(?:\b(?:503|504)\s+service\s+unavailable\b'
    r'|\bservice\s+unavailable\b'
    r'|\btemporarily\s+unavailable\b)')


def _retryable_http_code(message):
    """识别限流/服务暂不可用，返回 429/503/504；其它错误返回 None。

    显式 HTTP 状态码优先：普通 4xx/5xx（非 429/503/504）、超时、解析错误一律不算；
    没有状态码时，rate limit / too many requests / 触发限流（429）视为 429，
    service unavailable / temporarily unavailable 视为 503。
    """
    text = str(message or '')
    if not text:
        return None
    status = _HTTP_STATUS_RE.search(text)
    if status:
        code = int(status.group(1))
        return code if code in (429, 503, 504) else None
    if _RATE_LIMIT_RE.search(text):
        return 429
    if _UNAVAILABLE_RE.search(text):
        return 503
    return None


def _is_retryable_http_error(message):
    """该错误是否值得做一次短退避重试（仅限流/服务暂不可用）。"""
    return _retryable_http_code(message) is not None


def _friendly_source_error(message):
    """把限流/暂不可用错误统一成可读文案；其它错误原样返回（幂等）。"""
    text = str(message or '')
    code = _retryable_http_code(text)
    if code == 429:
        return '服务限流（HTTP 429），请稍后重试'
    if code in (503, 504):
        return '服务暂不可用（HTTP %d），请稍后重试' % code
    return text


# 与 Android HashAndFormat 和浏览器回退使用同一组繁简映射。
_PRECISE_TRANSLATION = str.maketrans('偽蓮畫進擊貓動語雙簡劇場國學輩園樂視頻載資檔錄選總漢體廣準連遊戲終戰龍劍戀愛夢風雲電腦網級隊奧', '伪莲画进击猫动语双简剧场国学辈园乐视频载资档录选总汉体广准连游戏终战龙剑恋爱梦风云电脑网级队奥')
_PRECISE_SEPARATORS = re.compile(r'[\s._\-\[\]()（）【】《》·:]+')
_PRECISE_COMPACT = re.compile(r'[a-z0-9\u4e00-\u9fff\u3400-\u4dbf\u3040-\u30ff]{2,}')


def _precise_title_filter(query):
    def literal(value):
        return unicodedata.normalize('NFKC', value or '').lower()

    def normalize(text):
        return _PRECISE_SEPARATORS.sub(' ', text.translate(_PRECISE_TRANSLATION)).strip()

    raw = literal(query).strip()
    terms = dict.fromkeys(normalize(raw).split())
    if not terms:
        return lambda row: raw in literal(row.get('title'))

    # 仅普通文字词可以跨标题空格，不能把 C++、C# 或路径折叠成普通词。
    prepared = [(term, bool(_PRECISE_COMPACT.fullmatch(term))) for term in terms]

    def matches(row):
        title = normalize(literal(row.get('title')))
        compact = title.replace(' ', '')
        return all(term in (compact if join else title) for term, join in prepared)

    return matches


def search(q, source, typ, mode='broad', offset=0, limit=CLM_DEFAULT_LIMIT,
           sort='time', wait_timeout=None, *, still_needed=None):
    # 这里再夹一次，保证直接调用 search() 时 offset/limit 也安全（HTTP 层同样会夹）
    typ = (typ or '').strip()
    if typ.lower() == 'all':
        typ = ''
    # 只有 TYPE_ENUM 内的类型才传给各源适配器；非法值不直传上游，但仍按原筛选值
    # 参与下面的后置过滤（因此非法类型会得到 0 条，而不是悄悄变成“全部类型”）。
    source_typ = typ if typ in TYPE_ENUM else ''
    offset = max(0, _int_or_none(offset) or 0)
    limit = max(1, min(CLM_MAX_LIMIT, _int_or_none(limit) or CLM_DEFAULT_LIMIT))
    if not q:
        return {'results': [], 'errors': [{'source': source or 'all',
                                           'message': '请输入搜索关键词'}],
                'total': None, 'maxPage': None, 'offset': offset,
                'limit': limit, 'returned': 0}
    if source == 'all':
        names = list(SOURCES)
    elif source in SOURCES:
        names = [source]
    else:
        return {'results': [],
                'errors': [{'source': source, 'message': '未知来源'}],
                'total': None, 'maxPage': None, 'offset': offset,
                'limit': limit, 'returned': 0}

    results = []
    errors = []
    # 磁力猫的元数据（总数 / 页码上限 / 实际抓取的站点页）：其它源没有这些字段
    clm_meta = {'total': None, 'maxPage': None, 'page': None, 'pages': None}
    lock = threading.Lock()
    # 等待预算用尽后置位：仍在执行的源即使稍后返回，也不再写入本次结果/错误，
    # 避免超时任务的迟到结果污染已返回的 payload（线程池 shutdown 不等待它们）。
    closed = False
    # 已提交结果或最终错误的来源；未提交的源在预算结束时统一记「请求超时」
    committed = set()
    # wait_timeout 供测试或调用方显式覆盖总体等待预算；默认用 AGGREGATE_WAIT
    budget = (AGGREGATE_WAIT if wait_timeout is None
              else max(0.0, float(wait_timeout)))

    # 为聚合层保留部分结果的合并时间；小预算按比例缩短预留。
    deadline = time.monotonic() + budget
    clm_deadline = deadline - min(0.5, budget * 0.2)

    def attempt(name):
        """单次调用一个源，归一化为 (kind, out, message)。

        kind: 'items'（列表结果）、'window'（dict 结果，磁力猫窗口）、'error'。
        """
        try:
            if name == 'clm':
                out = src_clm_window(q, mode, offset, limit, sort, deadline=clm_deadline)
            else:
                out = SOURCES[name](q, source_typ, 1, mode)
        except Exception as exc:  # noqa: BLE001 - 单源失败不影响整体
            return 'error', None, '%s: %s' % (type(exc).__name__, exc)
        # 磁力猫返回 {items, total, maxPage, ...}，其余源返回 list
        if isinstance(out, dict):
            return 'window', out, None
        if isinstance(out, tuple):
            # 源以 (None, 错误信息) 表示失败（如限流或上游异常页）
            return 'error', None, out[1] if len(out) > 1 else '未知错误'
        return 'items', out or [], None

    def run(name):
        _request_scope.deadline = deadline
        if time.monotonic() >= deadline:
            return
        kind, out, msg = attempt(name)
        # 中央重试：仅对 429/503/504 等限流/暂不可用错误重试一次，重试前短退避；
        # 成功（哪怕空列表）不重试、不额外延迟、不多发请求。
        # clm 内部已有镜像回退和多页并发，重试整个窗口会重复抓多页，因此不额外重试。
        if (kind == 'error' and name != 'clm' and _is_retryable_http_error(msg)
                and time.monotonic() + RETRY_BACKOFF_SECONDS < deadline):
            with lock:
                if closed:
                    return
            if still_needed is not None and not still_needed():
                return
            time.sleep(RETRY_BACKOFF_SECONDS)
            with lock:
                if closed or time.monotonic() >= deadline:
                    return
            if still_needed is not None and not still_needed():
                return
            kind, out, msg = attempt(name)

        if kind == 'window':
            with lock:
                if closed or time.monotonic() >= deadline:
                    return
                results.extend(out.get('items') or [])
                clm_meta['total'] = out.get('total')
                clm_meta['maxPage'] = out.get('maxPage')
                clm_meta['page'] = out.get('page')
                clm_meta['pages'] = out.get('pages')
                for page_msg in out.get('pageErrors') or []:
                    errors.append({'source': name,
                                   'message': _friendly_source_error(page_msg)})
                committed.add(name)
            return
        if kind == 'error':
            with lock:
                if closed or time.monotonic() >= deadline:
                    return
                errors.append({'source': name,
                               'message': _friendly_source_error(msg)})
                committed.add(name)
            return
        with lock:
            if closed or time.monotonic() >= deadline:
                return
            results.extend(out)
            committed.add(name)

    pool = ThreadPoolExecutor(max_workers=min(21, max(1, len(names))))
    try:
        futures = {pool.submit(run, n): n for n in names}
        done, not_done = futures_wait(futures, timeout=max(0.0, deadline - time.monotonic()))
        # 预算结束：先封闭提交入口，再为未提交的源记超时；已到达的结果/错误保留。
        with lock:
            closed = True
            committed_names = set(committed)
        for fut, name in futures.items():
            if name in committed_names:
                continue
            if fut in not_done:
                with lock:
                    errors.append({'source': name,
                                   'message': _friendly_source_error('请求超时')})
                continue
            try:
                fut.result()
            except Exception as exc:  # noqa: BLE001 - 兜底：run 正常不应抛出
                with lock:
                    errors.append({'source': name,
                                   'message': _friendly_source_error(
                                       '%s: %s' % (type(exc).__name__, exc))})
            else:
                # run 已返回却未提交（理论上不可达，例如被 closed 拦截）：仍按超时记录
                with lock:
                    errors.append({'source': name,
                                   'message': _friendly_source_error('请求超时')})
    finally:
        try:
            pool.shutdown(wait=False, cancel_futures=True)
        except TypeError:
            pool.shutdown(wait=False)

    # 类型过滤（对未在服务端过滤的源生效）
    if typ:
        results = [r for r in results if r.get('type') == typ]

    # 精准模式：标题需命中全部分词（AND）
    if mode == 'precise':
        matches = _precise_title_filter(q)
        results = [r for r in results if matches(r)]

    # 去重：优先 info hash（大小写归一），其次标题+大小。
    # 重复行保留先到者的展示字段；type 由该键下全部候选行按固定规则裁决，
    # 因此与各源线程完成顺序无关，且「其他」不会覆盖明确类型。
    groups = {}
    merged = []
    for r, resource_key in _identified_rows(results):
        _sanitize_peer_row(r)
        if r.get('identityConflict'):
            merged.append(r)
            continue
        key = resource_key or ((r.get('title') or '').lower(), r.get('size'))
        group = groups.get(key)
        if group is not None:
            group.append(r)
            continue
        groups[key] = [r]
        merged.append(r)
    for group in groups.values():
        group[0]['type'] = _resolve_merged_type(group)

    return {'results': merged, 'errors': errors,
            'total': clm_meta['total'], 'maxPage': clm_meta['maxPage'],
            'offset': offset, 'limit': limit, 'returned': len(merged),
            'page': clm_meta['page'], 'pages': clm_meta['pages']}


PROBE_TIMEOUT = 5
# TokyoTosho 镜像实测约 10–16s 才返回 RSS；探测复用搜索的慢源 15s（SLOW_SOURCE_TIMEOUT），
# 不能沿用普通源的 5s，否则真实可用的镜像会被一键测速误报为不可用。
SLOW_PROBE_TIMEOUT = SLOW_SOURCE_TIMEOUT
# probe_all 的总等待上限必须覆盖慢源探测（+3s 收尾余量），否则会在慢源完成前判「探测超时」。
PROBE_WAIT_TIMEOUT = SLOW_PROBE_TIMEOUT + 3


def _probe_timeout(name):
    """各源探测的超时预算：仅 TokyoTosho 是 15s 慢源，其余仍为 5s。"""
    return SLOW_PROBE_TIMEOUT if name == 'tokyotosho' else PROBE_TIMEOUT


def _probe_error_detail(exc):
    """探测错误的可读 detail：429/503/504 转友好文案，业务 RuntimeError 不加类型前缀。"""
    message = _friendly_source_error(exc)
    if message == str(exc) and not isinstance(exc, RuntimeError):
        return '%s: %s' % (type(exc).__name__, message)
    return message


def _probe_rss(url):
    raw = fetch(url, timeout=PROBE_TIMEOUT)
    text = raw.decode('utf-8-sig', 'replace').strip()
    start = re.match(r'^(?:<\?xml\b[^>]*\?>\s*)?<rss(?:\s[^>]*)?>\s*<channel(?:\s[^>]*?)?(/?)>', text, re.I)
    if not start:
        raise RuntimeError('非 RSS 响应')
    valid = (text[start.end():].strip().lower() == '</rss>' if start.group(1)
             else re.search(r'</channel>\s*</rss>$', text, re.I))
    if not valid:
        raise RuntimeError('非 RSS 响应')
    return urllib.parse.urlparse(url).netloc


def _probe_source(name):
    """探测单个源的连通性与耗时（普通源 5s；TokyoTosho 慢源 15s）。"""
    t0 = time.monotonic()
    try:
        if name in ('animes', 'tpb'):
            url = ('https://api.animes.garden/resources?search=test&limit=1' if name == 'animes'
                   else 'https://apibay.org/q.php?q=test&cat=0')
            try:
                payload = json.loads(fetch(url, timeout=PROBE_TIMEOUT))
            except ValueError:
                raise RuntimeError('响应格式异常') from None
            if name == 'animes':
                payload = payload.get('resources') if isinstance(payload, dict) else None
            if not isinstance(payload, list):
                raise RuntimeError('响应格式异常')
            detail = urllib.parse.urlparse(url).netloc
        elif name == 'clm':
            # 三个镜像并行竞速，避免首个镜像慢时把可达备胎拖过 probe_all 的等待上限。
            # 阶段 88：只看 HTTP 200 会把死镜像的 JS 跳转页判成「可用」，必须同时校验页面内容。
            def _probe_clm_host(u):
                body = fetch(u, timeout=min(PROBE_TIMEOUT, 3))
                if not _clm_page_ok(body):
                    raise RuntimeError('非磁力猫页面')
                return urllib.parse.urlparse(u).netloc

            detail = fetch_first(
                ['https://%s/' % host for host in CLM_HOSTS],
                fn=_probe_clm_host,
            )
        elif name == 'nyaa':
            _probe_rss('https://nyaa.si/?page=rss&q=test&c=0_0&f=0')
            detail = 'nyaa.si'
        elif name == 'dmhy':
            _probe_rss('https://www.dmhy.org/topics/rss/rss.xml?keyword=test')
            detail = 'dmhy.org'
        elif name == 'eztv':
            fetch('https://eztvx.to/api/get-torrents?limit=1&page=1', timeout=PROBE_TIMEOUT)
            detail = 'eztvx.to'
        elif name == 'knaben':
            fetch_json_post('https://api.knaben.org/v1', {'query': 'test', 'size': 1}, timeout=PROBE_TIMEOUT)
            detail = 'api.knaben.org'
        elif name == 'acgnx':
            fetch('https://share.acgnx.se/rss.xml?keyword=test', timeout=PROBE_TIMEOUT)
            detail = 'share.acgnx.se'
        elif name == 'torrents_csv':
            data = fetch_json('https://torrents-csv.com/service/search?q=test&size=1', timeout=PROBE_TIMEOUT)
            _checked_result_list(data, 'torrents', 'Torrents CSV')
            detail = 'torrents-csv.com'
        elif name == 'yts':
            detail = fetch_first(
                [base + '?limit=1' for base in YTS_API_URLS],
                fn=lambda u: (fetch(u, timeout=PROBE_TIMEOUT), urllib.parse.urlparse(u).netloc)[1],
            )
        elif name == 'bt4g':
            fetch('https://bt4gprx.com/', timeout=PROBE_TIMEOUT)
            detail = 'bt4gprx.com'
        elif name == 'solidtorrents':
            detail = None
            if not _shared_quota_active():
                try:
                    _solid_api_data('test', timeout=PROBE_TIMEOUT)
                    detail = 'solidtorrents.eu'
                except _SharedQuotaExceeded:
                    detail = None
            if detail is None:
                def solid_html_probe(u):
                    raw = fetch(u, timeout=PROBE_TIMEOUT).decode('utf-8', 'ignore')
                    parse_solidtorrents_html(raw, u)
                    return urllib.parse.urlparse(u).netloc + '（HTML 回退）'

                detail = fetch_first(
                    ['%s/search?q=test&sortBy=seeders&order=desc&page=1' % host
                     for host in _SOLID_HTML_HOSTS],
                    fn=solid_html_probe,
                )
        elif name == 'bangumi_moe':
            fetch_json_post('https://bangumi.moe/api/v2/torrent/search', {'query': 'test', 'p': 1}, timeout=PROBE_TIMEOUT)
            detail = 'bangumi.moe'
        elif name == 'mikan':
            detail = fetch_first(
                ['%s/RSS/Search?searchstr=test' % host for host in _MIKAN_HOSTS],
                fn=_probe_rss,
            )
        elif name == 'tokyotosho':
            detail = fetch_first(
                ['https://%s/rss.php?terms=test' % tt_host for tt_host in _TOKYOTOSHO_HOSTS],
                fn=lambda u: (fetch(u, timeout=SLOW_PROBE_TIMEOUT), urllib.parse.urlparse(u).netloc)[1],
            )
        elif name == 'limetorrents':
            _search_rss_root(_LIME_RSS + 'test/', timeout=PROBE_TIMEOUT,
                             allow_inline_script=True)
            detail = 'limetorrents.lol'
        elif name == 'torrentdownloads':
            _search_rss_root(_DOWNLOADS_RSS + 'test', timeout=PROBE_TIMEOUT,
                             allow_inline_script=True)
            detail = 'torrentdownloads.pro'
        elif name == 'bitsearch':
            detail = None
            if not _shared_quota_active():
                try:
                    _bitsearch_api_data('ubuntu', timeout=PROBE_TIMEOUT)
                    detail = 'bitsearch.eu'
                except _SharedQuotaExceeded:
                    detail = None
            if detail is None:
                html_url = ('%s/search?q=ubuntu&sortBy=seeders&order=desc&page=1'
                            % _BITSEARCH_HTML_HOST)
                raw = fetch(html_url, timeout=PROBE_TIMEOUT).decode('utf-8', 'ignore')
                parse_bitsearch_html(raw, html_url)
                detail = 'bitsearch.eu（HTML 回退）'
        elif name == 'btgoogle':
            raw = fetch('https://btgoogle.com/partials/search/results?q=ubuntu&sort=relevance&page=1',
                        timeout=PROBE_TIMEOUT).decode('utf-8', 'ignore')
            if 'class="row"' not in raw and 'data-magnet=' not in raw and 'class="head"' not in raw:
                raise RuntimeError('BTGoogle 响应校验失败')
            detail = 'btgoogle.com'
        elif name == 'animetosho':
            raw = fetch('https://animetosho.org/search?q=frieren&page=0',
                        timeout=PROBE_TIMEOUT).decode('utf-8', 'ignore')
            _parse_animetosho(raw)
            detail = 'animetosho.org'
        elif name == 'rutor':
            raw = fetch('https://rutor.info/search/0/0/100/0/ubuntu',
                        timeout=PROBE_TIMEOUT).decode('utf-8', 'ignore')
            if 'class="gai"' not in raw and 'magnet:' not in raw.lower():
                raise RuntimeError('Rutor 响应校验失败')
            detail = 'rutor.info'
        else:
            raise RuntimeError('未知源')
        latency = int((time.monotonic() - t0) * 1000)
        return {'id': name, 'ok': True, 'latencyMs': latency, 'detail': detail}
    except Exception as exc:  # noqa: BLE001
        latency = int((time.monotonic() - t0) * 1000)
        detail = _probe_error_detail(exc)
        return {'id': name, 'ok': False, 'latencyMs': latency,
                'detail': detail}


def _valid_probe_sources(names):
    return (bool(names) and len(names) <= len(SOURCES) and all(n in SOURCES for n in names)
            and len(set(names)) == len(names))


def probe_all(sources=None):
    """旧版无参请求仍探测全部。指定子集时仅探测该集合，空值或未知来源不能跳回全选。"""
    names = list(SOURCES) if sources is None else list(sources)
    if not _valid_probe_sources(names):
        raise ValueError('测速来源无效')
    results_map = {}
    pool = ThreadPoolExecutor(max_workers=min(21, len(names)))
    try:
        futures = {pool.submit(_probe_source, n): n for n in names}
        done, not_done = futures_wait(futures, timeout=PROBE_WAIT_TIMEOUT)
        for fut, name in futures.items():
            timeout = _probe_timeout(name)
            if fut in not_done:
                results_map[name] = {
                    'id': name, 'ok': False,
                    'latencyMs': timeout * 1000, 'detail': '探测超时'
                }
            else:
                try:
                    results_map[name] = fut.result()
                except Exception as exc:  # noqa: BLE001
                    results_map[name] = {
                        'id': name, 'ok': False,
                        'latencyMs': timeout * 1000,
                        'detail': _probe_error_detail(exc)
                    }
    finally:
        try:
            pool.shutdown(wait=False, cancel_futures=True)
        except TypeError:
            pool.shutdown(wait=False)
    return {
        'ok': True,
        'checkedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
        'sources': [results_map[n] for n in names],
    }


# --------------------------------------------------------------------------
# HTTP 服务
# --------------------------------------------------------------------------

def _public_source_message(value):
    text = str(value or '')
    if text in ('服务繁忙，请稍后重试', '探测超时', '已取消', '请求超时'):
        return text
    page = re.match(r'^第 (\d{1,6}) 页(获取失败：|请求超时)', text)
    prefix = '第 %s 页' % page.group(1) if page else ''
    status = re.search(r'\bHTTP(?: Error)?\s*([1-5]\d{2})\b', text, re.I)
    # GET 和 POST 的 curl 回退只提供退出码。限定本程序的错误格式，不回显命令或地址。
    failure = re.search(r'curl 抓取失败（exit ([0-9]{1,3})）', text)
    curl_code = failure.group(1) if failure else None
    retry = _retryable_http_code(text)
    if retry in (429, 503, 504):
        reason = _friendly_source_error('HTTP %d' % retry)
    elif status:
        reason = '来源请求失败（HTTP %s）' % status.group(1)
    elif curl_code == '28' or re.search(r'timed out|timeout|超时', text, re.I):
        return prefix + '请求超时'
    elif curl_code == '35':
        reason = '安全连接失败，请稍后重试'
    elif curl_code == '60' or re.search(r'CERTIFICATE_VERIFY_FAILED|certificate verify failed', text, re.I):
        reason = '证书校验失败，请稍后重试'
    elif curl_code == '6' or re.search(r'getaddrinfo failed|Name or service not known|Temporary failure in name resolution', text, re.I):
        reason = '来源域名解析失败，请稍后重试'
    elif '非磁力猫页面' in text:
        reason = '镜像返回非磁力猫页面'
    elif re.search(r'验证|Cloudflare|被拦截', text, re.I):
        reason = '来源访问受限，请稍后重试'
    elif re.search(r'JSON|解析|非 RSS|异常页面|格式异常', text, re.I):
        reason = '来源返回格式异常，请稍后重试'
    elif re.search(r'certificate|SSL|TLS|handshake', text, re.I):
        reason = '安全连接失败'
    else:
        reason = '来源连接失败，请稍后重试'
    return (prefix + '获取失败：' if page else '') + reason


def _public_payload(payload):
    # 只处理对外响应，不修改缓存、合并请求共享的数据或正常结果。
    out = dict(payload)
    if 'errors' in out:
        out['errors'] = [dict(e, message=_public_source_message(e.get('message')))
                         for e in out['errors']]
    if 'sources' in out:
        out['sources'] = [s if s.get('ok') else dict(s, detail=_public_source_message(s.get('detail')))
                          for s in out['sources']]
    return out


def _client_connected(conn):
    """等待结果时 Handler 不再读入站数据，只检查 FIN/RST，不消费后续字节。"""
    if not isinstance(conn, socket.socket):
        return True  # 非 socket 调用方无法判断，保留原有行为。
    try:
        ready, _, _ = select.select([conn], [], [], 0)
        return not ready or bool(conn.recv(1, socket.MSG_PEEK))
    except (BlockingIOError, InterruptedError):
        return True
    except (OSError, ValueError):
        return False


class Handler(http.server.BaseHTTPRequestHandler):
    server_version = 'BTProxy/1.0'
    # 空闲连接超时：半开 / 僵尸连接不再长期占住处理线程（长时间运行会累积线程）。
    timeout = 20

    def _is_loopback_origin(self, origin):
        try:
            p = urllib.parse.urlparse(origin)
        except Exception:  # noqa: BLE001
            return False
        if p.scheme not in ('http', 'https'):
            return False
        host = (p.hostname or '').lower()
        return host in ('127.0.0.1', 'localhost', '::1')

    def _validate_local_request(self, path):
        port = getattr(self.server, 'server_port', 0)
        allowed_hosts = {
            '127.0.0.1:%d' % port,
            'localhost:%d' % port,
            '[::1]:%d' % port,
        }
        host = (self.headers.get('Host') or '').strip().lower()
        if host not in allowed_hosts:
            return False
        if path.startswith('/api/'):
            sec_fetch_site = (self.headers.get('Sec-Fetch-Site') or '').strip().lower()
            if sec_fetch_site == 'cross-site':
                return False
            origin = (self.headers.get('Origin') or '').strip()
            if origin and not self._is_loopback_origin(origin):
                return False
        return True

    def do_GET(self):  # noqa: N802 - BaseHTTPRequestHandler 约定
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        if not self._validate_local_request(path):
            return self._json({'error': 'Forbidden'}, 403)
        try:
            if path in ('/', '/index.html'):
                return self._static()
            if path == '/api/search':
                return self._api(parsed.query)
            if path == '/api/ping':
                _PING_STATE['seen'] = True
                _PING_STATE['last'] = time.time()
                return self._json({'ok': True})
            if path == '/api/health':
                return self._json({'ok': True, 'app': 'bt-search'})
            if path == '/api/probe':
                names = None
                if parsed.query:
                    options = urllib.parse.parse_qs(parsed.query, keep_blank_values=True)
                    values = options.get('sources', [])
                    if len(options) == 1 and len(values) == 1:
                        names = values[0].split(',')
                    if not _valid_probe_sources(names):
                        return self._json({'ok': False, 'error': '测速来源无效', 'sources': []}, 400)
                slot = _PROBE_SLOTS.acquire(timeout=_PROBE_SLOT_WAIT)
                if not slot:
                    return self._json(_probe_busy_payload())
                try:
                    if names is None:
                        return self._json(probe_all())
                    return self._json(probe_all(names))
                finally:
                    _PROBE_SLOTS.release()
            self.send_error(404, 'Not Found')
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as exc:  # noqa: BLE001
            try:
                self._json({'error': '本地服务异常，请稍后重试'}, 500)
            except Exception:
                pass

    def _static(self):
        try:
            with open(INDEX_FILE, 'rb') as fh:
                body = fh.read()
        except OSError as exc:
            self.send_error(500, 'index.html 读取失败: %s' % exc)
            return
        self.send_response(200)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('X-Frame-Options', 'DENY')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.end_headers()
        self.wfile.write(body)

    def _api(self, query):
        qs = urllib.parse.parse_qs(query, keep_blank_values=True)
        q = (qs.get('q', [''])[0] or '').strip()[:200]
        # 仅旧客户端完全省略来源时沿用默认。空白、重复、未知来源不能扩大成全部。
        requested = qs.get('source', ['all'])
        source = requested[0].strip()
        if len(requested) != 1 or 'sources' in qs or (source != 'all' and source not in SOURCES):
            return self._json({'error': '搜索来源无效', 'results': [], 'errors': []}, 400)
        typ = (qs.get('type', [''])[0] or '').strip()
        if typ.lower() == 'all':
            typ = ''
        mode = (qs.get('mode', ['broad'])[0] or 'broad').strip()
        if mode not in ('broad', 'precise'):
            mode = 'broad'
        sort = (qs.get('sort', ['time'])[0] or 'time').strip()
        if sort not in CLM_SORT_MAP:
            sort = 'time'
        try:
            offset = max(0, min(CLM_MAX_OFFSET, int(qs.get('offset', ['0'])[0])))
        except (TypeError, ValueError):
            offset = 0
        try:
            limit = int(qs.get('limit', [str(CLM_DEFAULT_LIMIT)])[0])
        except (TypeError, ValueError):
            limit = CLM_DEFAULT_LIMIT
        limit = max(1, min(CLM_MAX_LIMIT, limit))
        # 向后兼容：老调用方用 page/pages（1 基站点页 = 12 条/页）
        if 'offset' not in qs and 'limit' not in qs and ('page' in qs or 'pages' in qs):
            try:
                page = max(1, min(CLM_MAX_PAGE, int(qs.get('page', ['1'])[0])))
            except (TypeError, ValueError):
                page = 1
            try:
                pages = max(1, min(CLM_MAX_PAGES_PER_REQUEST,
                                   int(qs.get('pages', [str(CLM_DEFAULT_PAGES)])[0])))
            except (TypeError, ValueError):
                pages = CLM_DEFAULT_PAGES
            offset = (page - 1) * CLM_PAGE_SIZE
            limit = min(CLM_MAX_LIMIT, pages * CLM_PAGE_SIZE)
        cache_key = (source, q, typ, mode, sort, offset, limit)
        fresh = (qs.get('fresh', [''])[0] or '').strip().lower() in ('1', 'true', 'yes')
        payload = None if fresh else cache_get(cache_key)
        conn = getattr(self, 'connection', None)

        def run_search(needed):
            if not needed():
                return _busy_payload(source)
            options = {'still_needed': needed} if isinstance(conn, socket.socket) else {}
            return search(q, source, typ, mode, offset, limit, sort, **options)

        if payload is None and not fresh:
            # 相同参数的并发请求合并：只有 leader 真正抓取，其余等待并复用同一结果；
            # leader 失败（未写缓存）时等待者也拿到同一错误负载，不重复打上游。
            leader = False
            with _INFLIGHT_LOCK:
                holder = _INFLIGHT.get(cache_key)
                if holder is None:
                    holder = {'event': threading.Event(), 'payload': None, 'clients': set()}
                    _INFLIGHT[cache_key] = holder
                    leader = True
                holder['clients'].add(conn)
            if leader:
                def needed():
                    with _INFLIGHT_LOCK:
                        if _INFLIGHT.get(cache_key) is not holder:
                            return False
                        if any(_client_connected(c) for c in holder['clients']):
                            return True
                        # 无人等待，立即解绑。新请求可独立开始，旧 leader 不得清除新记录。
                        _INFLIGHT.pop(cache_key, None)
                        return False

                try:
                    slot = _SEARCH_SLOTS.acquire(timeout=_SEARCH_SLOT_WAIT)
                    if slot:
                        try:
                            payload = run_search(needed)
                        finally:
                            _SEARCH_SLOTS.release()
                        if not payload.get('errors') and needed():
                            cache_put(cache_key, payload)
                    else:
                        payload = _busy_payload(source)
                    holder['payload'] = payload
                finally:
                    with _INFLIGHT_LOCK:
                        if _INFLIGHT.get(cache_key) is holder:
                            _INFLIGHT.pop(cache_key, None)
                    holder['event'].set()
            else:
                try:
                    holder['event'].wait(timeout=_INFLIGHT_WAIT)
                finally:
                    with _INFLIGHT_LOCK:
                        holder['clients'].discard(conn)
                payload = holder['payload']
                if payload is None:
                    payload = _busy_payload(source)
        elif payload is None:
            # fresh=1：显式强制刷新，不读缓存也不参与 single-flight。
            slot = _SEARCH_SLOTS.acquire(timeout=_SEARCH_SLOT_WAIT)
            if not slot:
                return self._json(_sanitize_peer_payload(_busy_payload(source)))
            try:
                payload = run_search(lambda: _client_connected(conn))
            finally:
                _SEARCH_SLOTS.release()
            if not payload.get('errors') and _client_connected(conn):
                cache_put(cache_key, payload)
        self._json(_sanitize_peer_payload(payload))

    def _json(self, payload, status=200):
        body = json.dumps(_public_payload(payload), ensure_ascii=False).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('X-Frame-Options', 'DENY')
        self.send_header('Referrer-Policy', 'no-referrer')
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):  # 静默，避免控制台噪音
        pass


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True
    # 关闭 SO_REUSEADDR：Windows 下该标志允许两个进程同时绑定同一端口，
    # 会破坏“端口被占则顺延”的回退逻辑。
    allow_reuse_address = False


_BROWSER_IMAGES = {
    'msedge.exe', 'chrome.exe', 'firefox.exe', 'brave.exe', 'opera.exe',
    'vivaldi.exe', '360se.exe', '360chrome.exe', 'qqbrowser.exe',
    'sogouexplorer.exe', 'iexplore.exe', 'launcher.exe',
}


def _browser_process_ids():
    """返回当前浏览器进程 PID 集合，用于校验浏览器是否真的被拉起。"""
    try:
        flags = getattr(subprocess, 'CREATE_NO_WINDOW', 0x08000000) if os.name == 'nt' else 0
        proc = subprocess.run(['tasklist', '/FO', 'CSV', '/NH'],
                              capture_output=True, timeout=5, check=False, creationflags=flags)
        if proc.returncode != 0:
            return set()
        text = proc.stdout.decode('gbk', 'ignore')
        pids = set()
        for row in csv.reader(io.StringIO(text)):
            if len(row) >= 2 and row[0].strip().lower() in _BROWSER_IMAGES:
                pids.add(row[1].strip())
        return pids
    except Exception:  # noqa: BLE001
        return set()


def _browser_candidates():
    if os.name != 'nt':
        return []
    bases = [os.environ.get('PROGRAMFILES(X86)', ''), os.environ.get('PROGRAMFILES', ''),
             os.environ.get('LOCALAPPDATA', '')]
    rels = [
        ('Microsoft', 'Edge', 'Application', 'msedge.exe'),
        ('Google', 'Chrome', 'Application', 'chrome.exe'),
        ('Mozilla Firefox', 'firefox.exe'),
        ('BraveSoftware', 'Brave-Browser', 'Application', 'brave.exe'),
    ]
    out = []
    for base in bases:
        if not base:
            continue
        for rel in rels:
            path = os.path.join(base, *rel)
            if os.path.isfile(path) and path not in out:
                out.append(path)
    return out


def _open_browser_with_fallback(url):
    """多级回退拉起浏览器并校验；受限上下文（SmartScreen/受限令牌）下也不至于静默失败。"""
    before = _browser_process_ids()

    def appeared():
        after = _browser_process_ids()
        return bool(after - before) or (not before and bool(after))

    def wait_for_browser():
        for _ in range(10):
            time.sleep(0.15)
            if appeared():
                return True
        return False

    try:
        if webbrowser.open(url) and wait_for_browser():
            return True
    except Exception:  # noqa: BLE001
        pass
    for exe in _browser_candidates():
        try:
            subprocess.Popen([exe, url], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                             close_fds=True)
            if wait_for_browser():
                return True
        except Exception:  # noqa: BLE001
            continue
    msg = ('浏览器未能自动打开，本地服务仍在运行。\n请手动在浏览器地址栏打开：\n%s' % url)
    try:
        with open(LOG_FILE, 'a', encoding='utf-8') as fh:
            fh.write('%s  %s\n' % (time.strftime('%Y-%m-%d %H:%M:%S'), msg.replace('\n', ' ')))
    except OSError:
        pass
    try:
        import ctypes
        ctypes.windll.user32.MessageBoxW(0, msg, 'BT搜索', 0x40)
    except Exception:  # noqa: BLE001
        pass
    return False


def _lastport_path():
    if os.name == 'nt':
        base = os.environ.get('LOCALAPPDATA')
        if base:
            return os.path.join(base, 'BT搜索', 'lastport.txt')
    return os.path.join(_EXE_DIR if _IS_FROZEN else ROOT, 'lastport.txt')


def _is_our_server(port):
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            s.settimeout(0.05)
            if s.connect_ex(('127.0.0.1', int(port))) != 0:
                return False
    except Exception:  # noqa: BLE001
        return False
    try:
        req = urllib.request.Request('http://127.0.0.1:%d/api/health' % int(port))
        with urllib.request.urlopen(req, timeout=0.3) as resp:
            data = json.loads(resp.read().decode('utf-8', 'ignore'))
            return isinstance(data, dict) and data.get('app') == 'bt-search'
    except Exception:  # noqa: BLE001
        return False


def _find_existing_instance(budget=0.8):
    deadline = time.time() + budget
    candidates = []
    lp = _lastport_path()
    try:
        with open(lp, 'r', encoding='utf-8') as fh:
            p = int(fh.read().strip())
            if 17650 <= p < 17690:
                candidates.append(p)
    except Exception:  # noqa: BLE001
        pass
    for p in range(17650, 17690):
        if p not in candidates:
            candidates.append(p)
    for p in candidates:
        if time.time() >= deadline:
            break
        if _is_our_server(p):
            return p
    return 0


def main():
    no_browser = '--no-browser' in sys.argv

    if not os.path.exists(INDEX_FILE):
        fatal('缺少页面资源 index.html，程序无法启动。\n请重新下载完整的客户端。')

    existing_port = _find_existing_instance()
    if existing_port:
        if not no_browser:
            _open_browser_with_fallback('http://127.0.0.1:%d/' % existing_port)
        return

    httpd = None
    port = 0
    for candidate in range(17650, 17690):
        try:
            httpd = Server(('127.0.0.1', candidate), Handler)
            port = candidate
            break
        except OSError:
            continue
    if httpd is None:
        fatal('17650–17689 端口区间被占用，无法启动本地服务。\n请关闭占用端口的程序后重试。')

    try:
        lp = _lastport_path()
        os.makedirs(os.path.dirname(lp), exist_ok=True)
        with open(lp, 'w', encoding='utf-8') as fh:
            fh.write(str(port))
    except OSError:
        pass

    url = 'http://127.0.0.1:%d/' % port
    if not no_browser:
        threading.Timer(1.0, lambda: _open_browser_with_fallback(url)).start()

    start_ts = time.time()

    def watchdog():
        while True:
            time.sleep(5)
            if (not no_browser and not _PING_STATE['seen']
                    and time.time() - start_ts > 90):
                os._exit(0)
            if (_PING_STATE['seen']
                    and time.time() - _PING_STATE['last'] > _PING_TIMEOUT):
                os._exit(0)

    threading.Thread(target=watchdog, daemon=True).start()
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()


if __name__ == '__main__':
    main()
