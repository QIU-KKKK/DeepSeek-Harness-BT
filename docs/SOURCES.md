# 数据源说明

本文记录每个数据源的接口形态与实测结论。所有结论都用本仓库的采集代码对线上站点验证过。

## 磁力猫（Cilimao）

`clm19.vip`、`clm17.vip`、`clm9.in` 都是 **磁力猫 v3.0**（`cilimao.app`，页面页脚 `磁力猫 v3.0`）的镜像域名（官网首页 2026-12 已跳转到 `clm19.vip`，采集代码按 `clm19 → clm17 → clm9` 顺序回退）。它**不是聚合站**：结果来自自己的 BT 索引（首页称"热门资源一天内索引"，详情页有"浏览次数""最近下载"等自有字段，结果里没有第三方来源标识）。

### 搜索

```
GET https://<host>/search?word=<base64(关键词)>&sort=time|hits|length|rele&p=<页码>
```

- `word` 必须是关键词 UTF-8 字节的 **标准 base64**，并做 URL 编码；直接传中文不起作用。
- `p` 从 1 起，每页 12 条。
- `sort`：`time` 最新、`hits` 热门、`length` 大小、`rele` 相关度。采集端按前端排序映射：时间 → `time`、大小 → `length`（名称没有服务端排序，由前端页内排），保证翻页窗口与排序语义一致。
- 总数在页面文本「找到关键词相关结果 N 个」里；`尾页` 链接实测指向 **`p=80`**，即单次搜索最多只能翻 80 页（约 960 条），即使总数更多也取不到后面的。
- 采集端按 **offset/limit 取窗口**（如第 3 页、每页 20 条 → `offset=40&limit=20`）：换算成站点页码后第 1 页串行过验证门、其余页最多 4 路并发，单次请求最多 10 页（120 条），最后按偏移切片；「全部」来源并入前 120 条（1 次 120 条窗口，避免双并发互踩）。单页失败只记录提示，不影响已取到的结果。

### 人机验证门

首次访问会返回"验证页面/Verification Page"，其内联脚本点击后执行：

```js
fetch("", { method: "POST",
  headers: { "Content-Type": "application/x-www-form-urlencoded" },
  body: "act=challenge" })
  .then(r => r.json())
  .then(a => a.code === 1 ? location.reload() : alert(a.msg));
```

所以程序化通过方式就是：`GET`（拿到会话 cookie）→ `POST 同一个 URL` 且 body 为 `act=challenge`（返回 `{"code":1}`）→ 再次 `GET` 即返回正常页面。会话 cookie（`server_name_session`，24 小时）内后续请求不再触发验证。实测首次约 2.6 s（含过门），之后约 0.9 s。

### 结果页结构

```html
<ul id="Search_list_wrapper">
  <li>
    <a href="/information/<32位小写ID>" class="SearchListTitle_result_title">
      <em>奥</em><em>德</em><em>赛</em>.The.Odyssey.2026...
    </a>
    <div class="Search_list_info">
      <span class="Search_result_type"><i …></i>32</span>
      <em>文件大小：</em>90.46 GB
      <em>创建时间：</em>2026-11-17
      <em>文件格式：</em>.iso
    </div>
  </li>
</ul>
```

- 标题里的 `<em>` 是关键词高亮，需要去标签。
- 总数在 `找到<b>关键词</b>相关结果73个` 中；无结果时页面是 `div#No_result_container`。

### 关键捷径：ID 就是 infohash 的 base32

`/information/<ID>` 里的 32 位小写 ID 是 infohash 的 **base32（RFC 4648，字母表 A-Z2-7）**编码，32 字符 × 5 bit = 160 bit = 20 字节：

```
4fyv3fcx45tvpf5ezg4rgtzlkyrptcjt
  → E1715D9457E7675797A4C9B9134F2B5622F98933
```

已用该条目的详情页真实磁力链接交叉验证一致。**因此列表页一次请求就能拿到全部磁力链接**，不需要为每条结果再请求详情页（否则每页要多发 12 个请求）。

### 语义与限制

- 多关键词是 **AND**：`奥德赛 2160p` 返回 10 条，标题全部含 `2160p`。服务端没有 OR 能力，所以"广泛"模式只能退化为只发最长的一个分词。
- 中文索引；纯英文关键词经常 0 结果。
- 镜像实测（2026-11-17）：`clm17.vip`（有验证门，v3.0）、`clm9.in`（无验证门，v3.0，同一索引）；2026-12-17 官网首页跳转到 `clm19.vip`。镜像可用性会波动，`clm.cc`、`clm.la`、`cilimao.biz` 已不是 v3.0 前端，不可用。
- 这些域名都不返回 `Access-Control-Allow-Origin`，浏览器不能直连 —— 这是插件必须有 Host 侧代理的原因。
- 并发与容错：按镜像 host 隔离 Cookie 会话，主请求做 Single-Flight 探测（内部独立超时，不受单个调用方取消影响）；单镜像连续失败 2 次熔断冷却 5 分钟，全部冷却时允许半开探测冷却最早的一台。前端可在「⚙️ 源设置」自定义公网镜像域名（后端做 SSRF 校验，拒绝 localhost / 内网 IP / 带端口或路径的输入），并可一键测试全部源连通性。

## Nyaa（RSS）

```
GET https://nyaa.si/?page=rss&c=0_0&f=0&q=<关键词>
```

- RSS 每条带 `title`、`link`（`.torrent` 下载）、`guid`（详情页）、`pubDate`、`nyaa:seeders`、`nyaa:leechers`、`nyaa:infoHash`（40 位 Hex）、`nyaa:size`（如 `70.2 GiB`）、`nyaa:categoryId`。
- 适配器做 XML 实体反转义（`&amp;` 等）与 `size` 文本解析；`btih` 直接用 40 位 Hex，磁力链接由适配器拼接；若返回 HTML（如风控页）会明确报解析错误而不是误报空结果。
- 适合动画 / 生肉 / 音乐；自带最准确的做种数与做种数排序。

## 海盗湾（The Pirate Bay / apibay.org）

```
GET https://apibay.org/q.php?cat=0&q=<关键词>
```

- 返回 JSON 数组：`name`、`info_hash`、`seeders`、`leechers`、`size`（字节）、`num_files`、`added`（Unix 秒）、`username`、`category`。
- 无结果时返回占位 `id: "0", name: "No results returned"`（info_hash 为 40 个 0），适配器会过滤掉。
- 覆盖欧美影视 / 游戏 / 软件，JSON 解析稳定且响应快。

## 动漫花园直连（DMHY RSS）

```
GET https://www.dmhy.org/topics/rss/rss.xml?keyword=<关键词>
```

- 官方 RSS，每条带 CDATA 标题、`link`、`pubDate`、`author`、`category`、`enclosure`（磁力或 `.torrent` 链接，属性里的 `&amp;` 需要反转义）。
- `enclosure length` 常为占位的 `1`，大于 1024 才视为有效体积；磁力链中的 `btih` 可能是 32 位 Base32，适配器会归一为 40 位小写 Hex 以便与 Anime Garden 合并去重。
- 默认不参与「全部」聚合（Anime Garden 已覆盖 dmhy / mikan / moe / ani），可在源设置开启或单源选择作为直连备胎。

## EZTV

```
GET https://eztvx.to/api/get-torrents?limit=100&page=1
```

- 该接口不支持关键词搜索，只返回最新 100 条，适配器在本地按关键词过滤（支持广泛/精准模式）。
- 返回 `filename`/`title`、`hash`、`magnet_url`、`seeds`、`peers`、`size_bytes`、`date_released_unix` 等；`broad` 模式下任意词命中，`precise` 需全部命中。
- 适合近期英文美剧；默认不参与「全部」聚合，避免对中文或冷门关键词发出空请求。

## 动漫花园聚合（Anime Garden）

```
GET https://api.animes.garden/resources?search=<关键词>&limit=50&types=<类型>
```

- 响应是 `{ resources: [...] }`，条目字段：`title / type / size(字节) / createdAt / provider / providerId / magnet / href / publisher.name`（没有 `publishedAt`、`sizeBytes`、`torrent`）。
- 该接口返回 `Access-Control-Allow-Origin: *`，浏览器可以直连，因此也是 Host 代理不可用时的兜底路径。
- `types` 为真实枚举：动画 / 漫画 / 音乐 / 日剧 / RAW / 合集 / 特摄 / 游戏 / 其他。
- 原始 `provider` 字段（dmhy / mikan / moe / ani）会被透传并在卡片中显示为子站标签，例如「动漫花园·蜜柑计划」；跨源合并时同一 40 位 `infoHash` 会合并多源标签并取最大做种数、最优磁力与 `.torrent` 链接。

## Knaben

```
POST https://api.knaben.org/v1
Content-Type: application/json

{ "query": "<关键词>", "size": 50, "order_by": "seeders", "order_direction": "desc" }
```

- 聚合型磁力索引，POST JSON 返回 `{ hits: [...] }`；每条命中含 `title`、`bytes`（字节体积）、`hash`、`magnetUrl`、`link`、`details`、`date`、`liveSeeders`、`livePeers`、`cachedOrigin`、`category`。
- 适配器优先取 `magnetUrl`（缺失时用 `hash` 拼磁力），做种数取 `liveSeeders`（缺失回退 `seeders`）、体积取 `bytes`、日期取 `date`；`link` 映射为 `.torrent` 下载、`details` 映射为详情页；`cachedOrigin` 归一为子站标签（`tpb` / `1337x` / `nyaa` 等）；`hash` 统一归一为 40 位小写 Hex 以便跨源合并。
- 默认参与「全部」聚合。

## 末日动漫（AcgnX）

```
GET https://share.acgnx.se/rss.xml?keyword=<关键词>
```

- 返回 RSS XML：`title` 用 CDATA 包裹，另有 `link`、`pubDate`、`author`、`category`、`enclosure`（`url` 为磁力链接）。
- 体积不在独立字段里，而是从 `description` 文本中按 `| 7.6GB |` 这类格式提取（未命中时回退 `enclosure length > 1024`）；`btih` 可能是 32 位 Base32 或 40 位 Hex，适配器统一归一为 40 位小写 Hex 后再参与去重。
- 以中文动画资源为主，默认参与「全部」聚合。

## TorrentsCSV

```
GET https://torrents-csv.com/service/search?q=<关键词>&size=50
```

- 返回 `{ torrents: [...] }`，每条含 `infohash`、`name`、`size_bytes`、`created_unix`、`seeders`、`leechers`、`id`。
- 适配器用 `infohash` 拼磁力，`created_unix` 换算为 ISO 时间，体积直接用 `size_bytes`，做种数取 `seeders`；偏英文资源，默认不参与「全部」聚合。

## YTS 电影

```
GET https://movies-api.accel.li/api/v2/list_movies.json?query_term=<关键词>&limit=20
失败时回退 GET https://yts.lt/api/v2/list_movies.json?query_term=<关键词>&limit=20
```

- 返回 `{ status, data: { movies: [...] } }`；每部电影含 `title` / `title_long` / `year` 等字段以及 `torrents[]`。
- 适配器把 `data.movies[].torrents[]` **按清晰度展开为多条**：每个种子（720p / 1080p / 2160p，WEB / BluRay 等）各成一条，标题为 `片名（通常含年份）+ [清晰度 类型]`，`hash` 为 40 位 Hex，`size_bytes`、`seeds`、`peers`、`date_uploaded_unix` 映射为统一的体积、做种数、下载数与时间字段；`genres` 含 Animation 时类型为「动画」，否则为「其他」。
- 仅收录电影、偏英文片源，默认不参与「全部」聚合。

## 跨源合并、缓存与超时

- 统一把 40 位 Hex 与 32 位 Base32 的 `btih` 归一为 40 位小写 Hex 后去重合并；无合法 hash 的条目按 `source:id` 独立保留，避免被空 hash 合并成一条。
- `seeders` 区分 `null`（源不提供/未知）与 `0`（明确无种）：排序为「>0 降序 → null → 0」，合并时保留最大有效数值。
- Host 侧 60 秒内存缓存（最多 80 条）绝不缓存全失败或被取消的响应；按源独立 `AbortSignal` 超时（通用 10 秒、磁力猫 6 秒），响应断开时自动向上游透传取消并清理定时器。插件共 10 个来源，健康检查 `/plugins/dsh-plugin-bt-search/health` 逐一探测并返回全部 10 个源的连通状态与耗时；桌面版在此基础上另含 BTDig，共 11 源。

## 磁力链与公共 Tracker

- 源设置提供「磁力链自动附加公共 Tracker」开关（默认开启）：复制、打开、批量导出磁力时，自动在磁力链上去重拼接精选公共 Tracker（`tr` 参数），加速下载器获取元数据。
- 该处理只作用于输出给用户的磁力链，不影响按 `infoHash` 的跨源去重、排序与筛选；关闭开关后输出各源原始磁力链。
