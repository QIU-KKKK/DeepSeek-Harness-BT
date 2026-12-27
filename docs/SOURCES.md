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
- `sort`：`time` 最新、`hits` 热门、`length` 大小、`rele` 相关度。采集端按前端排序映射：时间 → `time`、大小 → `length`；名称 / 做种数没有服务端排序，统一使用 `time` 窗口取前 N 条后由前端本地排序（Host `CLM_SORT_MAP` 与浏览器插件 `clmSiteSortOf` 一致），保证翻页窗口与排序语义一致。
- 总数在页面文本「找到关键词相关结果 N 个」里；`尾页` 链接实测指向 **`p=80`**，即单次搜索最多只能翻 80 页（约 960 条），即使总数更多也取不到后面的。
- 采集端按 **offset/limit 取窗口**（如第 3 页、每页 20 条 → `offset=40&limit=20`）：换算成站点页码后第 1 页串行过验证门、其余页最多 4 路并发，单次请求最多 10 页（120 条），最后按偏移切片；「全部」来源按当前站点排序（时间/名称/做种数 → `time`，大小 → `length`）并入前 120 条（1 次 120 条窗口，避免双并发互踩），插件在「全部」统计行与导出范围说明中如实披露「磁力猫仅并入前 120 条（按当前时间/大小排序）」。浏览器插件「全部」模式下，时间类排序与大小排序之间切换时只重取这 120 条窗口（`offset=0&limit=120&sort=新排序`），其它来源不重取；有效站点排序纳入池键，旧窗口不会被当作新排序复用。单页失败只记录提示，不影响已取到的结果。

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
- 并发与容错：按镜像 host 隔离 Cookie 会话；没有已知健康主机时主请求做按镜像列表隔离的 Single-Flight 探测，多个等待者共享一次探测（引用计数：单个等待者取消不影响其他等待者，只有最后一个等待者也取消或聚合 deadline 触发时才中止该探测请求；取消导致的中止不计为镜像失败）；人机验证 POST 同样按 host 单飞并引用计数。单镜像连续失败 2 次熔断冷却 5 分钟，全部冷却时允许半开探测冷却最早的一台。前端可在「⚙️ 源设置」自定义公网镜像域名（后端做 SSRF 校验，拒绝 localhost / 内网 IP / 带端口或路径的输入），并可一键测试全部源连通性。

## Nyaa（RSS）

```
GET https://nyaa.si/?page=rss&c=0_0&f=0&q=<关键词>
```

- RSS 每条带 `title`、`link`（`.torrent` 下载）、`guid`（详情页）、`pubDate`、`nyaa:seeders`、`nyaa:leechers`、`nyaa:infoHash`（40 位 Hex）、`nyaa:size`（如 `70.2 GiB`）、`nyaa:categoryId`。
- 适配器做 XML 实体反转义（`&amp;` 等）与 `size` 文本解析；`btih` 直接用 40 位 Hex，磁力链接由适配器拼接；若返回 HTML（如风控页）会明确报解析错误而不是误报空结果。
- 适合动画 / 生肉 / 音乐；自带最准确的做种数与做种数排序。
- `nyaa:categoryId` 参与内容类型映射：`1_4`→RAW、`1_*`→动画、`2_*`→音乐、`3_*`→漫画、`4_*`→标题命中特摄词表时特摄、否则日剧、`6_2`→游戏；未匹配的类别回退标题启发式。

## 海盗湾（The Pirate Bay / apibay.org）

```
GET https://apibay.org/q.php?cat=0&q=<关键词>
```

- 返回 JSON 数组：`name`、`info_hash`、`seeders`、`leechers`、`size`（字节）、`num_files`、`added`（Unix 秒）、`username`、`category`。
- 无结果时返回占位 `id: "0", name: "No results returned"`（info_hash 为 40 个 0），适配器会过滤掉。
- 覆盖欧美影视 / 游戏 / 软件，JSON 解析稳定且响应快。
- `category` 参与内容类型映射：`205` / `208`→标题命中特摄词表时特摄、否则剧集、`201` / `202` / `207`→电影、`1xx`→音乐、`4xx`→游戏、`602`→漫画；其他 `2xx` 与未匹配类别回退标题启发式 `guessType`。
- 适配器在本地按查询词元对标题做相关性过滤：剔除 `1080p` / `x265` 等规格停用词后，至少一个核心词命中才保留，避免上游返回的无关结果混入。纯非 ASCII（如纯中文、不含任何字母数字）的查询会被 apibay.org 剥空并退化为全站 Top 100 英文热门，因此 `searchTpb` 直接短路返回空结果、不发出请求。
- 标题可能带 HTML/XML 实体（真实样例 `...-R&amp;H`）：`parseTpbJson` 先对 `name` 调用一次 `decodeXmlEntities`，再用于展示、类型判断与磁力 `dn`（`R&amp;H`→`R&H`，已有 `&` 不二次解码）；桌面 `src_tpb` 同样先 `html_unescape` 再 `_tpb_type` / `magnet_of`。

## 动漫花园直连（DMHY RSS）

```
GET https://www.dmhy.org/topics/rss/rss.xml?keyword=<关键词>
```

- 官方 RSS，每条带 CDATA 标题、`link`、`pubDate`、`author`、`category`、`enclosure`（磁力或 `.torrent` 链接，属性里的 `&amp;` 需要反转义）。
- `enclosure length` 常为占位的 `1`，大于 1024 才视为有效体积；磁力链中的 `btih` 可能是 32 位 Base32，适配器会归一为 40 位小写 Hex 以便与 Anime Garden 合并去重。
- 默认参与「全部」聚合（Anime Garden 已覆盖 dmhy / mikan / moe / ani，直连可作为独立源或备胎选择）。

## EZTV

```
GET https://eztvx.to/api/get-torrents?limit=100&page=1
```

- 该接口不支持关键词搜索，只返回最新 100 条，适配器在本地按统一 token 规则过滤（支持广泛 `broad` / 精准 `precise` 模式；插件、Windows 桌面端与 Android 三端规则一致）。
- 归一化与切分：查询与标题都先做 NFKC + 小写，再按 Unicode 字母/数字连续段切分 token（点、连字符、括号等标点都作为分隔）。
- 停用词：`the, a, an, of, and, or, to, in, on, at, for, from, with, by, vs, v, feat, ft` 仅在查询还有其它内容词时忽略；查询全部是停用词时按普通词处理（不能退化为空集合而放行任意标题）。
- 强约束（HARD）：4 位年份（`19xx` / `20xx`）、季标记 `s02`、集标记 `s02e07`（兼容 `12x07`）与技术/规格标签（`480p`、`576p`、`720p`、`1080p`、`1080i`、`2160p`、`4k`、`uhd`、`hdr`、`hdr10`、`dv`、`dovi`、`x264`、`x265`、`h264`、`h265`、`hevc`、`avc`、`av1`、`10bit`、`8bit`、`web`、`webrip`、`webdl`、`bluray`、`bdrip`、`bdremux`、`remux`、`hdtv`、`dvdrip`、`aac`、`ac3`、`eac3`、`dts`、`truehd`、`atmos`、`mp4`、`mkv`、`avi`、`flac`、`mp3`、`proper`、`repack`、`extended`、`unrated`、`internal`、`dl`）为 HARD；其余非停用词为 SOFT（片名内容词）。
- token 匹配：普通 Latin/数字 token 与标题 token 集合精确相等（不做子串匹配，`us` 不会命中 `house`、`the` 不会命中 `other`）；含 CJK（中日韩）的 token 用标题归一化字符串 `includes` 判断；季 `s02` 命中标题的 `s02` token 或以 `s02e` 开头的 token（故 `S02` 可命中 `S02E07`）；集 `s02e07` 精确命中或以 `s02e07` 开头的多集 token（如 `s02e07e08`）；年份/规格 token 精确匹配。
- 判定：`broad` 与 `precise` 在本地 matcher 内都要求全部内容 token（HARD + SOFT，忽略英文停用词后的全部内容词）命中，`broad` 仅忽略英文停用词（如 `slow horses` broad 只命中 `Slow Horses`，不命中仅共享 `slow` 的 `Slow Cooking Show`；`The Last of Us` broad 不命中仅共享 `last` 的 `The Last Ship` / `The Last Leg`；`S02E07`、`2024`、`1080p` 等含 HARD 查询的判定不变）。`precise` 仍额外经过搜索全局层的逐词字面过滤。空查询/无 token 返回 true。
- 返回 `filename`/`title`、`hash`、`magnet_url`、`seeds`、`peers`、`size_bytes`、`date_released_unix` 等。
- 适合近期英文美剧；默认参与「全部」聚合，但只拉最新 100 条，冷门老剧命中率有限。
- 空结果提示：正常搜索完成但无结果、且 EZTV 参与本次搜索（单选 EZTV，或「全部」中已启用 EZTV）时，插件与桌面端空态在原有文案下追加「提示：EZTV 只收录最新 100 条，旧剧集可能不在列表中；可切换其他来源或稍后重试。」；全部源失败、用户取消、加载中、二次筛选把已有结果过滤空或 EZTV 未参与时不显示。
- 明确的西方电视剧来源：适配器把 `type` 固定为「剧集」（不再是「日剧」）；`publisher` 固定为 `EZTV`（阶段 35 桌面 `src_eztv` 同步补齐，与插件既有值一致）。

## 动漫花园聚合（Anime Garden）

```
GET https://api.animes.garden/resources?search=<关键词>&limit=50&types=<类型>
```

- 响应是 `{ resources: [...] }`，条目字段：`title / type / size(字节) / createdAt / provider / providerId / magnet / href / publisher.name`（没有 `publishedAt`、`sizeBytes`、`torrent`）。发布者取值（阶段 35）：优先 `fansub.name`（去空白后非空），否则 `publisher.name`，否则空串；真实样本 `id=2468338` 的 `fansub.name=喵萌奶茶屋`、`publisher.name=nekomoekissaten`，发布者取「喵萌奶茶屋」（插件 Host / 插件面板直连兜底 / 桌面 `src_animes` 对齐）。
- 该接口返回 `Access-Control-Allow-Origin: *`，浏览器可以直连，因此也是 Host 代理不可用时的兜底路径。浏览器面板的直连兜底有独立的 17 秒外层超时（与用户取消合并、`finally` 清理定时器 / 监听器）：Host 路由失败后若直连网络挂起，超时即把该源标为失败（「请求超时」）并可单独重试，`anyLoading` 随之结束，不会让搜索永久停留在加载中；正常直连成功 / 非 2xx 失败路径不变。
- `types` 为上游接口的真实枚举：动画 / 漫画 / 音乐 / 日剧 / RAW / 合集 / 特摄 / 游戏 / 其他。插件自身的内容类型筛选另含「电影」「剧集」（由其他来源与标题分类产生；Anime Garden 结果仍使用上游 `type`）。
- 原始 `provider` 字段（dmhy / mikan / moe / ani）会被透传并在卡片中显示为子站标签，例如「动漫花园·蜜柑计划」；跨源合并时同一 40 位 `infoHash` 会合并多源标签并取最大做种数、最优磁力与 `.torrent` 链接。

## Knaben

```
POST https://api.knaben.org/v1
Content-Type: application/json

{ "query": "<关键词>", "size": 50, "order_by": "seeders", "order_direction": "desc" }
```

- 聚合型磁力索引，POST JSON 返回 `{ hits: [...] }`；每条命中含 `title`、`bytes`（字节体积）、`hash`、`magnetUrl`、`link`、`details`、`date`、`liveSeeders`、`livePeers`、`cachedOrigin`、`category`。
- 适配器优先取 `magnetUrl`（缺失时用 `hash` 拼磁力），做种数取 `liveSeeders`（缺失回退 `seeders`）、体积取 `bytes`、日期取 `date`；`link` 映射为 `.torrent` 下载、`details` 映射为详情页；provider 取非空 `cachedOrigin`（缺失/空白时回退非空 `origin`）再归一化为子站标签（`The Pirate Bay (proxy)`→`tpb`、`1337x` / `nyaa` / `rutracker` / `yts` / `eztv` 等，清洗后为空→`knaben`）；`publisher` 保持仅取原始 `cachedOrigin`。桌面 `src_knaben` 的 `provider` 使用同一 `_normalize_knaben_provider` 规则；`hash` 统一归一为 40 位小写 Hex 以便跨源合并。
- `category` 参与类型映射：`raw` / `raws` / 中文「生肉」→RAW；`batch` / 「合集」/「全集」→合集（这两条先于 anime，因此 `Anime / Raw`→RAW、`Anime / Batch`→合集，纯 `Anime` 不受影响）；含 anime / animation→动画；audio / music→音乐；games→游戏；manga / comic(s) / 中文「漫画 / 漫畫」→漫画；Books 单独类别→标题带漫画特征（manga / comic / 漫画 / 卷号如 `v01-14`、`vol. 1`、`volume 3`）则漫画、否则固定「其他」（不再回退标题猜电影/动画）；TV / television / series→标题命中特摄词表则特摄（先于强动画 / 剧集），否则标题带动画强特征（中文 动画/動畫/卡通、英文独立 anime/animation/cartoon、动漫发布组）则动画，否则剧集；movie / film→标题带动画强特征则动画，否则电影（阶段 34 起明确电影类别不被标题特摄覆盖，特摄电影与 TPB 201/202/207、YTS 一致保持电影）；没有匹配再走标题启发式 `guessType`。复用该映射的 TokyoTosho / LimeTorrents / TorrentDownloads 也遵循同一规则（TV 类别因此得到特摄 / 剧集 / 动画，Movies 类别得到动画 / 电影）。
- 标题 / description 兜底可能带 XML/HTML 实体（真实样例 `...-R&amp;H`）；插件 `parseKnabenJson` 在用于 `id`、类型判断与磁力 fallback 的 `dn` 之前对标题调用一次 `decodeXmlEntities`（description 兜底的 `textOf` 内部已解码，不重复解码）。因此标题与 fallback 磁力 `dn` 显示为 `R&H`，不残留 `&amp;`，已有 `&` 不会被二次解码。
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
- 适配器用 `infohash` 拼磁力，`created_unix` 换算为 ISO 时间，体积直接用 `size_bytes`，做种数取 `seeders`；偏英文资源，默认参与「全部」聚合。

## YTS 电影

```
GET https://movies-api.accel.li/api/v2/list_movies.json?query_term=<关键词>&limit=20
失败时回退 GET https://yts.lt/api/v2/list_movies.json?query_term=<关键词>&limit=20
```

- 返回 `{ status, data: { movies: [...] } }`；每部电影含 `title` / `title_long` / `year` 等字段以及 `torrents[]`。
- 适配器把 `data.movies[].torrents[]` **按清晰度展开为多条**：每个种子（720p / 1080p / 2160p，WEB / BluRay 等）各成一条，标题为 `片名（通常含年份）+ [清晰度 类型]`，`hash` 为 40 位 Hex，`size_bytes`、`seeds`、`peers`、`date_uploaded_unix` 映射为统一的体积、做种数、下载数与时间字段；`genres` 含 animation / anime 时类型为「动画」，否则为「电影」。
- `publisher` 固定为 `YTS`（阶段 35 桌面 `src_yts` 同步补齐，与插件既有值一致）。
- 仅收录电影、偏英文片源，默认参与「全部」聚合。

## BT4G

```
GET https://bt4gprx.com/search?page=rss&q=<关键词>
```

- 返回 RSS XML：`title`、`link`（磁力链接）、`guid`（详情页）、`pubDate`，以及 HTML 的 `<description>`（通常以 `<br>` 分段列出 InfoHash、体积与文件格式）。
- 适配器把描述按 `<br>` 切段后逐段识别：合法 hash 归一为 40 位小写 Hex；匹配 `^[\d.,]+\s*[KMGTP]?i?B$` 的段解析为体积；首个非标题的普通文本段作为文件格式（`format`）。磁力优先取 `link`，缺失时用解析出的 hash 拼接；hash 依次取磁力、描述中的 hash；仍无 hash 时以详情页尾部 ID 作为 `id`。
- 不提供做种数（`seeders: null`），排序按「未知」层级处理；`type` 由标题启发式推断。
- 容错：返回 HTML / 非 RSS 内容时明确抛出「返回异常 HTML（可能被拦截）」或「返回非 RSS 内容」，不误报空结果；单条 item 解析异常被跳过，不影响其它条目。

## SolidTorrents

```
GET https://solidtorrents.eu/api/v1/search?q=<关键词>&category=all&sort=seeders
失败时回退 GET https://solidtorrents.to/api/v1/search?q=<关键词>&category=all&sort=seeders
```

- 返回 `{ results: [...] }`，每条含 `title`、`infohash` / `infoHash`、`size`、`seeders`、`leechers`、`category`、`magnet`、`createdAt` / `updatedAt`、`_id`。
- `category` 的真实数字含义（2026-12 用 `/api/v1/search?category=all` 实测）：`1`=综合/其他（General/Other，混合内容：linux 包、照片、部分 ebook/manga 等）、`2`=电影（Movies）、`3`=剧集（TV）、`4`=动画（Anime）、`5`=软件/应用（Software/Apps，含 ISO、APK）、`6`=游戏（Games，多为 repack）、`7`=音乐（Music）、`9`=图书/文档（Books/Documents）、`10`=成人（Adult/XXX）；`8` 未确认，与缺失/其他未知类别一样按未知处理。旧映射（1 Video、2 Audio、3 Document、4 Image、5 Application、6 Archive）与真实类别错位，已废弃——`Dune 2024`（category 2）曾被误标成音乐、剧集曾被误标成文档。
- `format`（文件类型提示）只按真实类别映射：`2/3/4`→`Video`，`5/6`→`Application`，`7`→`Audio`，`9`→`Document`；`1/8/10`、缺失与未知类别→`null`（不再乱标 Image / Archive / Audio）。仅当 `category` 是非数字字符串（例如 `"Video"`）时才原样回退为 `format`；数字字符串按数字处理，未知数字字符串（如 `"8"`）不会变成格式名。
- `type`（内容类型）：`4`→动画、`7`→音乐、`6`→游戏；`2`→标题含动画强特征（`hasAnimeTitleFeature`：中文 动画/動畫/卡通、独立 anime/animation/cartoon 词、SubsPlease / Erai-raws / ToonsHub / StudioBand 等发布组）则动画，否则电影；`3`→标题含动画强特征则动画，否则剧集；`5`（Software/Apps）→固定「其他」，不调用标题启发式（Windows ISO、Linux 安装镜像、PC 游戏安装包等软件标题不会被误分到电影 / 游戏；`format` 仍为 `Application`，文件类型过滤不受影响）；`1/8/9/10`、缺失与其他类别→沿用标题启发式 `guessType(title)`（例如 `ebook pdf` 得到其他；category 1 里的 Ubuntu ISO 因 `.iso` 不再单独算视频也得「其他」；成人/APK 类别不会强制 Application）。注意 `Dune Part Two (2024) ...`（category 2）为电影，`Frieren 1080p`（category 4）为动画，`The Last of Us S02E07`（category 3）为剧集，音乐专辑为音乐，游戏为游戏。缺合法 hash 或标题的条目跳过。
- `hash` 归一为 40 位小写 Hex；磁力优先取 `magnet`，缺失时由 hash 拼接；详情页为 `https://solidtorrents.eu/torrents/<_id>`；创建时间取 `createdAt`，缺失回退 `updatedAt`。
- 使用与海盗湾相同的词元相关性过滤剔除上游返回的无关条目；镜像依次回退，全部失败时抛出最后一个错误；非 JSON 响应明确报「解析 JSON 失败」。
- 阶段37：API 429 + free-tier JSON 时回退同站 HTML 搜索页（与 BitSearch 共用额度、共用 resetAt），见下方「阶段37」章节。

## 萌番组（Bangumi.moe）

```
POST https://bangumi.moe/api/v2/torrent/search
Content-Type: application/json

{ "query": "<关键词>", "p": 1 }
```

- POST JSON 返回 `{ torrents: [...] }`，每条含 `title`、`magnet`、`infoHash`、`size`、`publish_time`、`_id`、`team.name` / `uploader.username`、`seeders`、`leechers`。
- 磁力优先取 `magnet`，缺失时由归一后的 hash 拼接；`.torrent` 下载地址为 `https://bangumi.moe/download/torrent/<_id>/<title>.torrent`，详情页为 `https://bangumi.moe/torrent/<_id>`；发布者取字幕组名，缺失回退上传者用户名。
- 时间由 `publish_time` 归一为 ISO；做种数 / 下载数缺失为 `null`；单条缺标题或解析异常直接跳过，不影响其它条目。

## 蜜柑计划（Mikan）

```
GET https://mikanani.me/RSS/Search?searchstr=<关键词>
失败时回退 GET https://mikanime.tv/RSS/Search?searchstr=<关键词>
```

- 返回 RSS XML：每条含 `title`、`link`（详情页）、`pubDate`、`contentLength` 以及 `enclosure`（`url` 为 `.torrent` 下载地址、`length` 为字节数）。
- 适配器从 `enclosure url` 或 `link` 中提取 40 位 Hex hash 并归一，用 hash 拼磁力；`enclosure url` 作为 `.torrent` 直链；体积优先解析 `contentLength`，缺失时 `enclosure length > 1024` 才视为有效字节数。不提供做种数（`seeders: null`）。
- 镜像 `mikanani.me` → `mikanime.tv` 依次回退；返回 HTML / 非 RSS 明确报错；单条解析异常跳过，不影响其它条目。

## TokyoTosho

```
GET https://www.tokyotosho.se/rss.php?terms=<关键词>
GET https://tokyo-tosho.net/rss.php?terms=<关键词>
```

- 双镜像并发竞速（`raceMirrors`），任一成功即返回并中止另一个；插件健康检查与桌面端 `src_tokyotosho` / `_probe_source` 也使用同一组镜像，已移除长期超时的旧 `.info` 域名（不再探测或引用旧域名）。桌面端 `src_tokyotosho` 搜索对两个镜像显式传 15s 慢源超时（`SLOW_SOURCE_TIMEOUT`），其它来源仍用默认 10s。
- 2026-12 实测：旧 `.info` 镜像 Node fetch 12s+ 无响应；`.se` 偶有 10–16s 波动；`tokyo-tosho.net` 返回 HTTP 200、约 10.4s 给出完整 RSS（149 items）。插件搜索受单源 15s 与整体 20s deadline 约束，先到者胜出；桌面端 TokyoTosho 搜索与探测同样使用 15s 慢源预算，避免约 10–12s 的响应被默认 10s 截断。
- 健康探测同样按慢源处理：插件 `probeOneHealth` 与桌面端 `_probe_source` 对 TokyoTosho 使用 15s 超时（`SLOW_SOURCE_TIMEOUT=15`，与搜索统一；探测侧 `SLOW_PROBE_TIMEOUT` 为同一数值），仍为双镜像并发竞速；其它源探测保持 5s。插件健康检查单源仅 TokyoTosho 最长约 15s，其余源并发完成；桌面端 `probe_all` 总等待上限为 18s（`SLOW_PROBE_TIMEOUT + 3`），不会在慢源完成前提前判「探测超时」，确实超时未完成的源记「探测超时」且已完成结果保留。探测错误中 HTTP 429/503/504 统一为友好文案（限流 / 服务暂不可用），BTDig 验证页仍提示需完成人机验证。
- 返回 RSS XML：每条含 `title`、`category`、`link`（`.torrent`）、`guid`（详情页）、`pubDate` 与 HTML 的 `description`。
- 适配器用正则从 `description` 提取：`magnet:?xt=...` 磁力（其 `btih` 归一为 40 位小写 Hex）、`Size: 1.2 GB` 体积、`Submitter: xxx` 发布者；`link` 作为 `.torrent` 下载、`guid` 作为详情页。
- `category` 既作为格式字段，也交给分类映射推断 `type`：`Raws`→RAW、`Batch`→合集、`Anime`→动画（`Anime / Raw` 等组合类别 RAW 优先；与 Knaben 复用同一映射）。桌面 `src_tokyotosho` 走 `_acgnx_type`，同样 `Raws`→RAW、`Batch` / `complete` / 合集→合集、`Anime`→动画。不提供做种数（`seeders: null`）。返回 HTML / 非 RSS 明确报错；单条解析异常跳过。

## LimeTorrents

```
GET https://www.limetorrents.lol/searchrss/<关键词>/
```

- 返回 RSS XML：每条含 `title`、`category`、`link`（详情页）、`pubDate`、自定义 `<size>` 标签、`description`（内含 `Seeds: N , Leechers N`）以及 `enclosure`（`url` 含 40 位 Hex hash）。
- 适配器从 `enclosure url` 提取并归一 hash，用 hash 拼磁力；`enclosure url` 作 `.torrent` 直链；体积取 `<size>` 文本解析；做种数 / 下载数用正则从描述提取；`category` 参与类型映射并作为格式。插件与桌面 `src_limetorrents` 使用同一 Knaben 类别映射（raw `Anime.`→动画、`Movies`→电影、`TV Shows`→剧集、`Music/Audio`→音乐、`Games`→游戏、`Books/Comics`→漫画；Books 单独类别按标题漫画特征判漫画、否则其他，未知/空类别才回退标题），桌面不再按标题猜测。
- 搜索结果再经与海盗湾相同的词元相关性过滤；返回 HTML / 非 RSS 明确报错；单条解析异常跳过。

## TorrentDownloads

```
GET https://www.torrentdownloads.pro/rss.xml?type=search&search=<关键词>
```

- 返回 RSS XML：每条含 `title`、`<info_hash>`（40 位 Hex）、`<category>`、`<link>`（详情页，可能是站内相对路径，适配器补齐 `https://www.torrentdownloads.pro`）、`<pubDate>`、`<size>`、`<seeders>`、`<leechers>`。
- 适配器从 `info_hash` 归一 hash 并用 hash 拼磁力（该源不返回种子直链，`torrent: null`）；体积解析 `<size>`；做种数 / 下载数取 `<seeders>` / `<leechers>`；`category` 参与类型映射并作为格式。插件与桌面 `src_torrentdownloads` 使用同一 Knaben 类别映射（`Anime`→动画、`Movies`→电影、`TV Shows`→剧集、`Music`→音乐、`Games`→游戏、`Books`→标题带漫画特征（manga / comic / 漫画 / 卷号）则漫画、否则其他，未知/空类别才回退标题），桌面不再按标题猜测。
- 搜索结果再经与海盗湾相同的词元相关性过滤；返回 HTML / 非 RSS 明确报错；单条解析异常跳过。

## BTDig（DHT 综合磁力）

```
GET https://btdig.com/search?q=<关键词>&p=0
```

- 返回 HTML：每个结果在 `<div class="one_result">` 块内，包含标题（`torrent_name`）、`torrent_size`、`torrent_files` 与 `href="magnet:?xt=urn:btih:..."` 磁力链。
- 适配器解码 HTML 实体后提取 magnet 与 infoHash，体积解析 `torrent_size`，文件数解析 `torrent_files`；不提供做种数（`seeders: null`）。
- 2026-12-25 实测：桌面端 curl / Android OkHttp / 插件 Node fetch 均可直连返回 10 条约 20 个 magnet；偶发限流时页面含 `too many requests` / `rate limit`，Host 解析为 `BTDig 触发限流（429），请稍后重试`（聚合调度层会先做一次短退避重试，仍失败才提示），桌面端会明确提示稍后重试。**阶段 19 修复**：插件 `parseBtDigHtml` 只在页面**没有任何结果标记**（无 `one_result` 且无 `magnet:`）且含上述限流短语时才判为限流页；正常结果页（`one_result` + `magnet:`）即使标题或搜索回显含 `Rate Limit 101` / `Too Many Requests` 也正常解析、保留条目，不再被误判为 429 而丢弃整源结果。纯限流页仍报原限流错误并走阶段 14 单次重试；纯挑战页仍报人机验证，判定顺序与文案不变；真实 HTTP 429 由 `fetchBtDigPage` 的非 2xx 分支抛 `HTTP 429`，不依赖正文短语。
- 2026-12 阶段 15 实测：本机 Node fetch 直连 `https://btdig.com/search?q=Frieren&p=0` 报 `TypeError: fetch failed`（底层 `UND_ERR_CONNECT_TIMEOUT`），而系统 `curl.exe -sS -L --max-time 12 -A <UA>` 约 1.5s 返回 HTTP 200、约 59KB HTML。因此插件 `searchBtDig` 增加 curl 回退（桌面端此前已直接使用 curl）。
- **curl 回退触发条件**：仅当 Node fetch 发生网络 / 连接失败或超时（`TypeError`、`fetch failed`、`TimeoutError`、`UND_ERR_CONNECT_TIMEOUT` 等）时回退；fetch 返回的 HTTP 429/503/普通非 2xx、HTML 解析失败（含 200 纯限流页 / 人机验证页）绝不改用 curl，阶段 14 的限流单次重试 / 错误文案 / timeout 不重试等语义保持不变。`signal` 已取消或 AbortError 时绝不启动 curl。
- **curl 调用方式**：使用 `node:child_process.spawn` 直接传参（不经 shell）：`-sS -L --compressed --max-time <整数秒> -A <UA> -H 'Accept: text/html' -w <状态标记>%{http_code} <URL>`；Windows 设置 `windowsHide: true`，不会弹出控制台窗口。最终 HTTP 状态码由 `-w` 标记从 stdout 末尾解析；非 2xx 抛 `HTTP <code>`（交给阶段 14 限流重试 / 友好文案），2xx 正文交给 `parseBtDigHtml`（仅无结果标记且含 `too many requests` / `rate limit` 的纯限流页判为限流；正常结果页的限流短语不误判）。curl 不存在、退出码非 0 或两侧都失败时，抛出的错误同时包含原 fetch 失败原因与 curl 失败原因；取消时立即 kill 子进程并 reject AbortError，监听器与定时器全部清理。
- **BTDig 超时预算**：初次 Node fetch 6 秒（`BTDIG_FETCH_TIMEOUT_MS`），失败后 curl 最多 10 秒（`BTDIG_CURL_TIMEOUT_MS`），单次尝试 ≤16 秒，为整体 20 秒 deadline 留出余量；其它来源的 fetch 超时不变。`searchAll` 的整体 deadline / 调用方取消仍最优先，触发时通过 signal 立即中止并 kill curl 子进程。
- **人机验证页不再静默成空结果**：2026-12 阶段 15 实测 `btdig.com/search` 会对 curl 与 Node fetch 都返回 HTTP 200 的 reCAPTCHA 安全校验页（正文含 `One more step` / `Please complete the security check` / `g-recaptcha`，约 59KB，**0 个 `one_result`、0 个 magnet**）。`parseBtDigHtml` 仅在「无 `one_result` 且无 `magnet:`，同时含挑战特征」时抛 `BTDig 需要完成人机验证，当前不可用`；挑战特征覆盖 `recaptcha`、`captcha`、`security check`、`one more step`、`challenge-platform`、`just a moment`、`cf-chl`、`checking your browser`、`verify you are human`、`attention required`、`human verification`（大小写不敏感）。普通空结果页仍返回 `[]`，正常结果页（含 `one_result` / `magnet:`）即使标题带 captcha / security check 字样也不会被误判；HTTP 429/503 的限流重试与 curl 回退触发条件均不变。阶段 19 起，限流短语判定也采用同样的「无结果标记」前提：正常结果页即使标题 / 回显含 `Rate Limit 101` / `Too Many Requests` 也不会被误判为限流，纯限流页仍按原限流错误与单次重试处理。该错误在阶段 14 `classifyError` 中归为 `parse`（验证错误），保留原文案、不匹配 429/503/504 重试；插件健康检查的 btdig 分支同样把挑战页判为 `ok:false`、detail 为 `BTDig 需要完成人机验证，当前不可用`（品牌字样不再算可用）。桌面端 `src_btdig` 返回 `(None, 'BTDig 需要完成人机验证，当前不可用')`；`_probe_source('btdig')` 与插件健康检查一致改为探测 `btdig.com/search?q=ubuntu&p=0`（首页仍可能正常，不能代表搜索可用），遇到验证页返回不可用与同一提示。
- **健康探测同样支持 curl 回退（阶段 17）**：`probeOneHealth` 的 btdig 分支复用与搜索相同的 `fetchBtDigPage` 传输 helper（可注入 curl、`signal` 透传），仅当 Node fetch 网络 / 连接失败或超时时回退 curl；取消 / AbortError、fetch 的 HTTP 429/503/普通非 2xx 与解析失败不回退（取消时立即 kill curl 子进程）。健康探测使用更短预算：fetch 3.5 秒（`BTDIG_HEALTH_FETCH_TIMEOUT_MS`）+ curl 最多 4.5 秒（`BTDIG_HEALTH_CURL_TIMEOUT_MS`），合计约 8 秒，避免「一键测速」被拖慢。取回正文后先经 `isBtDigChallengePage` 判定：挑战页给出 `ok:false`、detail 为 `BTDig 需要完成人机验证，当前不可用`（`classifyError` 归 `parse` 并保留原文案），不再因 Node fetch 连接超时误报「请求超时」；非挑战页沿用原格式校验（`one_result` / `magnet:` / `btdig` 品牌字样）。fetch 与 curl 都失败时 `ok:false`，detail 同时保留两段失败原因。搜索侧仍为 fetch 6 秒 + curl 10 秒，语义不变。
- **健康检查总预算与不缓存语义（阶段 24）**：`checkSourcesHealth({ mirrors, signal, force, deadlineMs })` 新增 25 秒总预算（`HEALTH_DEADLINE_MS = 25000`；`deadlineMs` 可覆盖用于测试，非法 / 非正数回退默认值），多波次慢探测（普通源 5 秒、TokyoTosho 15 秒、BTDig 健康探测 3.5 秒 + 4.5 秒、CLM 顺序多个镜像）不再叠加成 30 秒以上。内部 `AbortController` 同时承接总预算到点与调用方取消：到点先对已完成探测做快照，再中止内部 signal（已发起的 fetch / curl / 镜像竞速随之收到中止），并用 race 立即返回，**不等待已发起的慢探测自然结束**；未完成（含 `mapLimit` 因中止未启动）的来源按 `SOURCE_META` 原顺序补齐，保持 22 条完整长度，已完成项保留真实结果，占位为 `{ id, label, ok:false, timeout:true, detail:'健康检查超时（25 秒总预算用尽）' }`（文案按本次总预算秒数生成，`latencyMs` 为已等待毫秒；测试传入短 `deadlineMs` 时秒数相应变化）。报告顶层增加 `partial:true`、`timedOut:true`、`deadlineMs`；完整完成时 `partial:false`、`timedOut:false`。仅「22 条全部按时完成且调用方未取消」的报告写入 20 秒 `healthCache`；partial / deadline / aborted 结果绝不缓存，deadline 之后仍在后台收尾的探测不会回写缓存或已返回数组。调用方取消沿用「已取消」语义（未完成 / 未启动项以「已取消」占位补齐），在途探测最多等约 300ms 收尾宽限期；取消监听器与总预算 timer 都在 finally 中释放。单源探测的 HTTP 状态 / 异常映射、22 源、CLM 仅 2xx 镜像健康、BTDig CAPTCHA 文案等均不变。
- **官方 onion / 本机 Tor SOCKS 优先（阶段 37）**：clearnet `btdig.com/search` 对部分出口 IP 返回 HTTP 200 人机验证页，因此 BTDig 在检测到本机 Tor SOCKS 时改用官方 onion（`btdigggink2pdqzqrik3blmqemsbntpzwxottujilcdjfz56jumzfsyd.onion`）的 `http://<onion>/search?q=…&p=0`，只经系统 curl 的 `--socks5-hostname <host:port>` 访问；Tor 不可用时保持原 clearnet fetch→curl 行为与验证页文案。SOCKS 发现优先读环境变量 `BT_SEARCH_TOR_SOCKS`（如 `127.0.0.1:9050`，支持裸端口 / localhost；`off` / `none` / `false` / `0` / `disabled` 强制关闭），未设置时只探测本机 `127.0.0.1:9050` 再兼容 `9150`；仅接受回环地址，只做 SOCKS5 无认证握手（350ms 超时），成功缓存 10s、失败缓存 3s，不扫描端口、不接触控制端口、不修改系统代理。`socks` 参数只允许用于官方 onion 的 HTTP URL（其它主机在拼 curl 参数前直接报错），onion 请求不带 `-L` 重定向，避免 SOCKS 被用于非官方目标；其他来源永不经过 Tor。`parseBtDigHtml(html, baseUrl)` / 桌面 `_parse_btdig_html(raw, base)` 识别相对、clearnet 绝对与 onion 绝对 href，详情链接基于实际请求 base（缺省从页面 canonical / 首个结果块推断），onion 样本中 `.one_result`、magnet、size、fileCount 语义与 clearnet 一致。Tor 路由下健康探测同样只请求 onion，成功 detail 为 `官方 onion（Tor）`；onion 抓取失败时不回退 clearnet。离线测试默认用 `BT_SEARCH_TOR_SOCKS=off` 隔离本机 Tor；真实端点验证详见阶段 37 的 `btdig-core/VERIFY-btdig-core.md`。
- **客户端健康请求超时与防陈旧（阶段 24）**：`client.js` 的 `runHealthCheck` 用 `AbortController` + 30 秒超时（`HEALTH_REQUEST_TIMEOUT_MS = 30000`，比服务端 25 秒总预算多 5 秒余量）调用同一 `/plugins/dsh-plugin-bt-search/health?mirrors=…&force=…` 路由，并把 `signal` 传给 `fetch`；成功 / 错误 / 超时都在 finally 清理 timer。超时中止请求并提示「健康检测超时（30 秒），请稍后重试」，不再显示英文 AbortError 原文，按钮从「测试中…」恢复。连续触发、关闭设置弹层或组件卸载会 abort 旧请求；旧请求的 catch / finally 不会覆盖新请求的 loading 状态或弹错误 toast。服务端返回 HTTP 200 的 `partial:true` 报告时正常渲染，并在列表上方显示一条可换行的紧凑提示「部分来源未在 25 秒内完成，已显示其余结果；可点击『测试全部源连通性』重试」；逐源 label / 图标 / detail / latency 渲染不变。

## BitSearch（JSON API）

```
GET https://bitsearch.eu/api/v1/search?q=<关键词>&page=1&limit=100&sort=seeders&order=desc
```

- JSON 响应：`{ success, query, results: [{ id, infohash, title, size, category, subCategory, seeders, leechers, downloads, createdAt, updatedAt }], pagination, took }`。
- `infohash` 为 40 位 Hex；`size` 为字节数；`createdAt` 常为 null，回退 `updatedAt`（ISO 时间）；磁力链用 infoHash + title 构造。
- 做种/下载数字段实测偶发溢出（如 `4294967324` / `4294967556`，SolidTorrents 亦有 `4294967327`）：Host 所有来源统一经共享 `peerInt` 清洗，只接受有限非负整数且 `<= 10,000,000`，超限、负值、NaN、Infinity 均按未知（`null`）处理，`0` 保留为 0；客户端 `mergeByHash` 与结果归一化会再做一次 `0..10,000,000` 校验，三端行为一致。匿名额度约 200 次/IP/天，每次搜索只发 1 个请求。
- 阶段37：API 429 + free-tier JSON 时回退同站 HTML 搜索页（与 SolidTorrents 共用额度、共用 resetAt）；HTML 类别文本与 API 的 `category` 均按 Solid 数字类别决策改善 `type` / `format`，见下方「阶段37」章节。

## 阶段37：SolidTorrents / BitSearch 共用免费额度与 HTML 搜索页回退

SolidTorrents（`solidtorrents.eu` / `solidtorrents.to`）与 BitSearch（`bitsearch.eu`）共用同一后端，也共用同一份匿名免费额度（按 IP 计数，约 200 次/天）。2026-12-27 实测三家 API 均返回 HTTP 429：

```json
{"success":false,"error":"Free tier limit exceeded",
 "message":"You have exceeded the free tier limit of 200 requests per day...",
 "limit":{"type":"free_tier_daily","limit":200,"current":448,"remaining":0,
          "resetAt":"2026-12-28T00:00:00.000Z"}}
```

### API 优先 + 回退规则

- 正常仍先走 JSON API：Solid 双镜像 `https://<solidtorrents.eu|solidtorrents.to>/api/v1/search?q=<关键词>&category=all&sort=seeders`；BitSearch `https://bitsearch.eu/api/v1/search?q=<关键词>&page=1&limit=100&sort=seeders&order=desc`。
- **只有 HTTP 429 且响应体是 free-tier JSON** 才判为额度耗尽：`error` / `message` 含 `free tier`，或 `limit.type` 含 `free_tier`。解析 `limit.resetAt`（UTC ISO）换算成毫秒/时间戳，记录在进程内共享状态。`resetAt` 缺失、非法或已过期时给 60 秒短冷却，避免同进程每次搜索都先撞 429。
- 额度重置前，Solid 与 BitSearch 的**搜索和健康探测都直接走 HTML**，不再请求 API。`resetAt` 过去后才重新尝试 API。
- HTTP 5xx、普通 429（响应体不是 free-tier JSON）、JSON 解析失败、网络错误**不算额度耗尽**：不记录 resetAt、不回退 HTML，原样抛出真实错误。
- HTML 回退失败（HTTP 错误、验证页/结构异常）抛出真实错误，**绝不返回假 0 条**。Solid 搜索仍做既有 `filterTpbRelevant` 相关性后过滤；BitSearch 保持上游查询语义，不做该后过滤。
- 同一 source 内按 `infoHash` 去重并保留先出现条目；不跨源合并或伪造条目。Solid / BitSearch 各自仍保持自己的 `source` / `provider` 与 `solidtorrents:<listingId或hash>` / `bitsearch:<listingId或hash>` 前缀。

### HTML 搜索页

```
GET https://solidtorrents.eu/search?q=<关键词>&sortBy=seeders&order=desc&page=1
失败时并发竞速 https://solidtorrents.to/search?q=<关键词>&sortBy=seeders&order=desc&page=1
GET https://bitsearch.eu/search?q=<关键词>&sortBy=seeders&order=desc&page=1
```

两站返回同一套卡片结构（真实样本 `solidtorrents` / `bitsearch` 各 20 条）：

- 每个 `.torrent-result-card` 为一块；标题取 `h3 a[href="/torrent/<id>"]` 的文本（去标签、HTML 实体解码一次、按阶段35规则归一空白）；listing id 取该 `<a>` 的 `data-listed-torrent`。
- 首个 `.torrent-result-meta` 内的三类文本依次为类别、大小、日期：大小复用现有 `parseSize`（`138.02 MB` → 字节），日期为 `MM/DD/YYYY`，按 UTC 解析为 `YYYY-MM-DDT00:00:00.000Z`；非法日历日期为 `null`。
- 做种/下载数取 `data-swarm-field="seeders|leechers"` 的文本，复用 `peerInt` / `_peer_count` 清洗（0 保留，溢出/负数→null）。
- hash 从原始 magnet 的 `xt=urn:btih:` 提取；magnet 缺失或无效时回退 `/download/torrent/<HASH>` 路径。磁力优先保留 HTML 实体解码后的**原始完整 magnet**（含全部 `tr` tracker 参数，不重建）；只有原始 magnet 的 hash 无效时才用 hash + 规范标题重建。
- `href`（详情）与 `torrent`（`/download/torrent/<HASH>?title=...`）均按**实际成功页面的域名**转绝对 URL（Solid `.to` 镜像成功时用 `.to`，BitSearch 用 `bitsearch.eu`），标题查询串的空格/非 ASCII 统一转义，已有 `%XX` 保留。
- 0 结果判定：真实空结果页为 `.torrent-results` 容器为空，且页面有 `Found 0 results` 或可见 `<h3>No results found</h3>`，返回 `[]`。没有该容器（Cloudflare/验证页/维护页）或存在卡片但全部无法解析时抛「页面结构异常」，不当作 0 条。

### 类别文本 → Solid 数字类别（插件 / 桌面同一决策）

HTML 的类别文本先取第一个 `/` 之前的顶层类别（如 `Other/Audio` 的顶层是 `Other`），映射回现有 Solid 数字语义，再复用 `solidFormatFromCategory` / `solidTypeFromCategory`：

| HTML 类别文本（顶层） | Solid 数字类别 | `format` | 说明 |
| --- | --- | --- | --- |
| `Other/Audio`、`Other/Video`、`Other/Image`、`Other` | `1` | `null` | 顶层 Other 优先；不把 `Other/Audio` 误当 Music |
| `Movies`、`Movies/BluRay` | `2` | `Video` | 标题含动画强特征时 type 为动画，否则电影 |
| `TV` | `3` | `Video` | 标题含动画强特征时动画，否则剧集 |
| `Anime` | `4` | `Video` | type 动画 |
| `Softwares` | `5` | `Application` | type 固定「其他」 |
| `Games` | `6` | `Application` | type 游戏 |
| `Music`、`Music/Lossless`、`Music/mp3`、`AudioBook`、`AudioBook/Fiction` | `7` | `Audio` | type 音乐；**AudioBook 统一按 7（不启用未确认的 8）** |
| `Ebook/Course`、`Ebook/Course/Ebook` | `9` | `Document` | type 沿用标题启发式 |
| `XXX` | `10` | `null` | type 沿用标题启发式 |

`AudioBook → 7` 的决定与现有 Solid JSON `7=Music/Audio` 一致，插件 Host 与 Windows 桌面端共用同一张表；阶段37 的修改范围仅这两端（Android 仍按 JSON API 的数字类别处理，未在本阶段改动；之后若接入 HTML 类别文本，应按此表使用 7）。BitSearch 的 JSON API 真实 `category` 也使用同一数字类别语义（样本 `5=Software`、`9=Books`、`1=General`），因此 `parseBitSearchJson` / 桌面 `src_bitsearch` 也复用该类别决策来改善 `type` / `format`。

### 健康探测

- 插件 `checkSourcesHealth` 的 `solidtorrents` / `bitsearch` 分支与桌面 `_probe_source`：API 429 free-tier 后立即用同一 HTML 解析校验；成功时插件 detail 为 `可用（HTML 回退）`，桌面 detail 为 `<实际成功域名>（HTML 回退）`。
- 共享额度未重置前，两个源的健康探测都跳过 API；其它 API 错误不回退，保留真实 detail。HTML 探测失败保留真实错误（HTTP 状态/结构异常），不伪装可用。

阶段37 真实验证记录见 `bt-local-build-phase37/source-fix/VERIFY-core-sources.md`，可复现脚本为同目录 `verify_core_sources.mjs` / `verify_core_sources.py`。

## BTGoogle（元搜索 partial HTML）

```
GET https://btgoogle.com/partials/search/results?q=<关键词>&sort=relevance&page=1
```

- 返回 partial HTML：按 `<div class="row">` 分段；`<a class="rname">` 给标题与 `/info/...` 详情，`data-magnet` 给完整磁力链（属性中 `&amp;` / `&#43;` 等需 HTML 实体解码），`<span class="size">` 给体积，`<span class="seed">` 给做种数（class 可能带 `dead`），第二个 `<span class="src">` 给 `YYYY-MM-DD` 日期。
- 做种数 0 是有效值，不应当未知；没有 `data-magnet` 的异常行跳过。

## AnimeTosho（动漫种子索引 HTML）

```
GET https://animetosho.org/search?q=<关键词>&page=0
```

- 返回 HTML：每个条目是 `<div class="home_list_entry ...">`；`<div class="link"><a>` 给标题与详情，`href="magnet:?xt=..."` 给磁力链（`btih` 可能为 32 位 Base32 或 40 位 Hex），`<div class="size" title="Total file size: N bytes">` 给精确字节数，`<span title="Seeders: N / Leechers: M">` 给做种/下载数，`<div class="date" title="Date/time submitted: DD/MM/YYYY HH:MM">` 给日期（按 UTC 解析），`<em>(N files)</em>` 给文件数，`class="dllink"` 给 `.torrent` 链接。
- 本机 `feed.animetosho.org` TLS 握手失败，因此统一用 `animetosho.org/search` HTML 端点；Node fetch / Python urllib 实测可用。

## Rutor（俄文综合磁力站 HTML）

```
GET https://rutor.info/search/0/0/100/0/<关键词>
```

- 返回 HTML：结果行是 `<tr class="gai">` / `<tr class="tum">`；标题链接 `/torrent/...`，磁力 `href="magnet:?xt=..."`，`<a class="downgif">` 给 `.torrent` 下载，`<td align="right">` 同时用于评论数和体积（详见下一条），`<span class="green">` / `<span class="red">` 给做种/下载数（0 有效），首个 td 的日期形如 `23 Июл 26`，按俄文月份映射转 ISO。
- **体积与评论数区分**：真实结果行有两个 `<td align="right">`，先评论数（如 `5`）、后体积（如 `15.74&nbsp;GB`）。解析时遍历该行所有 right 单元格，只取带尺寸单位（B / KB / MB / GB / TB 及 KiB / MiB / GiB / TiB 等）的单元格交给 `parseSize`；纯数字评论数不参与体积解析，找不到带单位单元格时 `size = null`，不会回退成评论数字节数。`&nbsp;` 归一为空格，逗号千分位（`1,234.5 MB`）与小数逗号（`15,74 GB`）均按既有规则处理。插件 `parseRutorHtml` / `parseRutorSize` 与桌面 `src_rutor` / `_rutor_size` 同一策略。
- 关键词中的 `&` 以 `AND` 代替再 URL 编码；单页约 100 条。

## 跨源合并、并发、缓存与超时

- 统一把 40 位 Hex 与 32 位 Base32 的 `btih` 归一为 40 位小写 Hex 后去重合并；无合法 hash 的条目按 `source:id` 独立保留，避免被空 hash 合并成一条。
- `seeders` 区分 `null`（源不提供/未知）与 `0`（明确无种）：排序为「>0 降序 → null → 0」，合并时保留最大有效数值。「隐藏死种」快捷过滤只剔除明确为 0 的条目，保留 `null` 未知源；而 `≥5种` / `≥20种` 快捷过滤按已知做种数阈值过滤，做种数未知的 `null` 条目不命中。做种/下载数在来源解析、Host 合并输出（`mergeAndDedupe`）以及客户端 `mergeByHash` / `fetchHost` 归一化时都会做同一上限清洗（合法范围 `0..10,000,000`，异常大数如 ~2^32 溢出、负值、NaN、Infinity 一律按未知 `null` 处理），`maxNullable` 只合并清洗后的合法数值；因此溢出值进入「未知」层，不会被当作最高做种数，也不会让 `≥5种` / `≥20种` / `隐藏死种` 误判。收藏页同样只读归一：`sortFavorites` 的做种数排序与 `seederBadge` 徽标显示复用同一清洗规则（旧收藏中异常 seeders 不参与排序、不显示超大做种数，异常 leechers 不显示），但不会改写收藏存储或 JSON 备份中的原始记录。
- **10 路并发限流 + 引用计数单飞去重**：全部搜索源进入同一并发调度队列，最多 10 路同时请求上游，慢源不会占满并发槽位；同一来源、同一关键词的并发在途请求共享同一个 flight（single-flight），重复触发时复用同一次上游请求。每个调用方是独立 consumer：单个调用方取消只让自己立即以 `AbortError` 返回，只要还有活跃 consumer，flight 继续并可正常写缓存；只有最后一个活跃 consumer 取消时才中止 flight 的 `AbortController`（signal 透传到 `fetch` / `withTimeoutSignal`；磁力猫的镜像探测与人机验证 POST 也按等待者引用计数，最后一个等待者取消 / 到 deadline 时才中止，共享期间单个调用方取消不影响其他等待者），取消结果不写缓存、立即从单飞表摘除，后续重搜会重新请求上游。没有调用方 signal 的请求计为活跃 consumer，直到 flight 落定。磁力猫自身另有按镜像 host 隔离的 Single-Flight 探测与熔断。
- **整体 deadline 与部分结果**：一次 `searchAll` 搜索（聚合或单源）默认有 20 秒整体截止时间（`AGGREGATE_DEADLINE_MS`，`searchAll({ deadlineMs })` 可覆盖用于测试）；到点后中止 flight 的上游 `AbortController`，把已完成来源的结果合并返回，未完成 / 被中止的来源逐条写入 `errors`（`code: 'timeout'`，`message: '整体搜索超时，已返回已到达的部分结果'`），`sourceStats` 对应标 `code: 'timeout'`，绝不把未完成来源误标为成功或空结果（deadline 之后才落定的结果也不计入）。deadline 触发时不写任何缓存；`bt_search` 工具执行超时 25 秒，大于 20 秒 deadline + 约 300ms 收尾宽限期（`AGGREGATE_DEADLINE_GRACE_MS`），慢网络下工具仍能拿到 `ok: true` + 部分 items + errors。某个源即使不响应 abort，也会在 deadline + 宽限期后按 timeout 收尾，不会无限挂起。
- **429 / 503 / 504 单次重试与友好提示**：每个源在聚合调度层若首次尝试抛出可识别的限流 / 暂不可用错误（`HTTP 429` / `503` / `504`、BTDig 的 `触发限流（429）`、`rate limit` / `too many requests` / `service unavailable` 等），在未被取消且未到 deadline 时等待约 400ms（`AGGREGATE_RETRY_BACKOFF_MS`，测试可用 `searchAll({ retryBackoffMs })` 覆盖）后重试一次；最多 1 次，退避可被调用方取消或 deadline 打断，中断后不会再发第二次请求。重试成功不产生 error；重试仍失败则保留失败信息并统一为友好文案：429 → `服务限流（HTTP 429），请稍后重试`（BTDig 保留 `BTDig 触发限流（429），请稍后重试`），503 / 504 → `服务暂不可用（HTTP 503/504），请稍后重试`，对应 `sourceStats.code` 为 `rate_limit` / `unavailable`。timeout、parse（解析 / 非 RSS / 验证等）、普通 4xx/5xx 与 AbortError 不重试。
- Host 侧内存缓存（最多 80 条；正常 60 秒、局部失败 10 秒短 TTL）只在 flight 成功完成、未被取消、未触发整体 deadline、无 aborted 来源且非全失败时写入；全失败、被取消与 deadline 部分结果一律不缓存。按源独立 `AbortSignal` 超时（通用 10 秒、Anime Garden / SolidTorrents / 蜜柑计划 / TokyoTosho 等慢源 15 秒、磁力猫 6 秒）仍保留；BTDig 单独为初次 Node fetch 6 秒 + curl 回退最多 10 秒；取消 / deadline 时同步清理该 flight 的定时器、监听器与 curl 子进程。
- **来源口径**：DSH 插件、Windows 桌面客户端与 Android 手机 APP 均为 **22 个搜索源**（默认全部开启）：动漫花园聚合、磁力猫、Nyaa、海盗湾、Knaben、末日动漫、动漫花园直连、EZTV、TorrentsCSV、YTS 电影、BT4G、SolidTorrents、萌番组、蜜柑计划、TokyoTosho、LimeTorrents、TorrentDownloads、BTDig、BitSearch、BTGoogle、AnimeTosho、Rutor。健康检查 `/plugins/dsh-plugin-bt-search/health` 逐一探测并返回全部源的连通状态与耗时（25 秒总预算，超时以 `partial:true` 的部分报告返回 22 条，未完成项标 `timeout:true`）；桌面版另提供 `/api/probe` 一键测速。
- **文件类型筛选（阶段 35，三端统一规范）**：`detectFileType`（插件 Host `sources.js` / 插件面板 `client.js` / 桌面 `index.html` 与 Android 同一判定顺序与集合）按以下严格顺序归类，输出语义值 `video` / `image` / `audio` / `archive` / `doc` / `app` / unknown（插件返回 `doc`/`app`/`''`，桌面对外仍为过滤下拉值 `document`/`software`/`other`）。① 输入归一化：`format`/`type` trim + lowercase，标题按统一空白规则（去首尾 Unicode White_Space、连续空白折叠为单个 ASCII 空格）后 lowercase。② `format` 非空时按固定顺序做**普通子串**匹配，命中即返回：`video/movie/film/tv/anime` → video；`image/picture/photo/pic` → image；`audio/music/sound` → audio；`archive/compress` → archive；`document/doc/book/ebook/pdf/text` → doc；`application/app/software/game/program` → app。③ 高优先级视频：标题末尾**不**是任何明确非视频后缀（image/audio/doc/archive/app 扩展名集合 ∪ `{iso}`），且满足「末尾命中强视频后缀 `mp4/mkv/avi/mov/m2ts`」或「强视频词 `2160p`、`1080p/1080i`、`720p/720i`、`4k`、`hevc`、`x265`、`x264`、`av1`、`bdrip`、`web[\s._-]?dl`、`webrip`、`remux`」或「type ∈ 动画/电影/剧集/日剧/特摄/raw/合集」→ video。④ 其余按不可变顺序：标题末尾 `IMAGE_EXT`（`jpeg/jpg/png/gif/webp/bmp/tiff/psd/heic/avif/svg/ico/raw`）或 `IMAGE_WORDS`（`画集/写真/图包/图集/壁纸/插画/套图/相册/美图/原图/cg集` + `artbook/photobook/pixiv/fanbox/wallpapers?/images?/pictures?/gallery/cosplay/gravure`）→ image；`type=音乐` 或末尾 `AUDIO_EXT`（`flac/mp3/wav/aac/ape/alac/ogg/opus/m4a/wma/dsf/dff`）或 `AUDIO_WORDS`（`无损/原声/专辑/广播剧/有声书` + `flac/mp3/wav/alac/ape/dsd/ost/soundtrack/discography/lossless/hi-?res/audiobook/podcast`）→ audio；`type=漫画` 或末尾 `DOC_EXT`（`pdf/epub/mobi/azw3/djvu/txt/doc/docx/ppt/pptx/xls/xlsx/rtf`）或 `DOC_WORDS`（`电子书/书籍/杂志/小说/轻小说/漫画/文档/教程/教材/讲义` + `pdf/epub/mobi/azw3/ebooks?/books?/novel/manga/comics?/magazine/tutorial/course/manual`）→ doc；末尾 `ARCHIVE_EXT`（`zip/rar/7z/tar/gz/bz2/xz/cbz/cbr/cab`）或 `ARCHIVE_WORDS`（`压缩包/合辑` + `zip/rar/7z/cbz/cbr/archive`）→ archive；`type=游戏` 或末尾 `APP_EXT`（`exe/msi/apk/ipa/dmg/pkg/deb/rpm/appimage/nsp/xci/cia/vpk`）或 `APP_WORDS`（`软件/安装包/系统/镜像/破解/绿色版/游戏` + `ubuntu/debian/windows/macos/android/apk/exe/msi/dmg/installer/portable/repack/fitgirl/dodi/codex/plaza/gog/steam/switch/nsp/xci/ps4/ps5/software/games?`）→ app；`type ∈ 视频 type 集合` 或末尾 `VIDEO_FALLBACK_EXT`（`wmv/flv/webm/ts/mpg/mpeg/rmvb/m4v/vob`）或 `VIDEO_FALLBACK_WORDS`（强视频词 + `480p/uhd/fhd/h\.?265/h\.?264/hdtv/dvdrip/hdrip` + `电影/剧场版/新番/全集/字幕/生肉/日剧/美剧/纪录片/合集`）→ video；否则 unknown。⑤ 扩展名证据只允许标题**末尾真实后缀**（`\.(ext)\s*$`，大小写不敏感）；`.AAC-AnimesForAll`、`.x265-Group` 等中间点号不是扩展名证据。⑥ 英文关键词使用 ASCII 边界 `(?<![a-z0-9])…(?![a-z0-9])`，中文关键词直接子串匹配。该筛选为本地零请求计算。
- **标题空白统一（阶段 35）**：聚合结果的所有来源标题在公共出口（插件 `searchAll` + `mergeAndDedupe` + 面板 `mergeByHash`，桌面 `item()` + 合并出口，Android 同步）规范为「去首尾 Unicode White_Space，连续空白折叠为单个 ASCII 空格」；插件各 RSS / JSON / HTML 解析器与桌面各适配器在构造标题及本地 `dn` 前使用同一规则。只改标题字段，不做 NFKC / 大小写改写，不影响 description、发布者或搜索关键词；上游自带完整 magnet 不改写其 `dn`，仅本地构造的磁力使用规范标题。
- **内容类型与合并冲突**：内容类型集合为 动画 / 漫画 / 音乐 / 电影 / 剧集 / 日剧 / RAW / 合集 / 特摄 / 游戏（`bt_search` 的 `type` 枚举、插件类型筛选与胶囊配色一致）。标题兜底 `guessType` 完整优先级为 漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他（阶段 34 与 Android `guessTypeFromTitle` / 桌面 `_guess_type_from_title` 对齐；游戏位于动画 / 剧集之后、电影之前，特摄先于日剧）；只在强特征时判动画（中文 动画/動畫/卡通、英文独立 anime/animation/cartoon、发布组 SubsPlease/Erai-raws/ToonsHub/HorribleSubs/AniLibria/AniBaza/AniDub/StudioBand；AniLibria/AniBaza/AniDub 为俄语动漫字幕组，StudioBand（Студийная банда）为俄语动漫配音组，与英文组名一样按 ASCII 独立词边界、大小写不敏感；StudioBand 兼容 Studio Band / studio-band / studio.band / studio_band 等空格/点/下划线/连字符写法，但不匹配 StudioBandit / The Studio Bandits 等更长单词；DreamCast 兼作 Sega 游戏品牌，故意不纳入。例如 Rutor 带 `[S02]` 季标记且仅含 StudioBand（无 AniBaza/AniLibria）的 Frieren 标题仍优先判动画，而无这些组标记的普通 `Frieren S01E01` / `Frieren S02 1080p` 仍为剧集）；BDRip / WEBRip / 1080p / 720p / 2160p / 4K / .mp4 / .mkv 本身不再证明动画。剧集由 SxxExx、独立季标记 S05 / S2、Season N、2nd Season 等序数季、Episode N、EPxx、第N集 / 第N话 / 第N話 / 第N期 / 第N季（含中文数字，如第十二集）、TV / Series 等判定；电影由 电影 / 電影 / movie / film、年份（1900–2099）+ 画质/片源规格、或仅有视频特征且无剧集特征时兜底判定；标题兜底不再把单独的 `.iso` 当作视频特征（`.iso` 是通用光盘镜像，Ubuntu / Windows 安装镜像得「其他」），带 movie 词或年份 + 画质/片源规格的 ISO 电影（如 `Some.Movie.2024.1080p.BluRay.ISO`、`Movie.2020.BluRay`）仍为电影；`.mp4` / `.mkv` 等视频封装仍算视频特征；文件类型筛选 `detectFileType` 已按阶段 35 规范把 `.iso` 列为明确非视频后缀（仅阻止高优先级视频；媒体 type / 关键词仍可在回退步判 video，例如 `Ubuntu 24.04.iso` → app、`Dune 2024 2160p.iso` + type=电影 → video），与内容类型判断相互独立；英文音乐词仍要求词边界（Ghost / Lost 不误判音乐）；明确音乐主题（中文 音乐 / 音樂、独立英文 `ost` / `album` / `soundtrack` / `music`）始终优先，纯音频格式 `flac` / `mp3` / `lossless` 只在无视频证据时判音乐（带 1080p / BDRip / REMUX / x265 等视频规格的 Frieren FLAC 仍走正常视频类型），RAW 仅匹配 ASCII 边界独立 `raw` 或中文「生肉」（`_RAW_` 命中；Erai-raws / Erai_raws / Some.RAWs 等 `raws` 与 draw 不算）。特摄使用精确词表（三端一致：中文 特摄 / 特攝 / 假面骑士 / 假面騎士 / 奥特曼 / 奧特曼 / 超级战队 / 超級戰隊；英文 ASCII 边界 ultraman / kamen rider / super sentai / tokusatsu，空格可为零或多个；裸 rider / sentai 已移除，Easy Rider / Rider 1080p / Sentai 1080p 不再误判），位于音乐 / 合集 / 日剧 / RAW 之后、游戏 / 动画 / 剧集 / 电影之前（`特摄 RAW 1080p` 仍为 RAW）。Nyaa `4_*`、TPB `205` / `208` 与 Knaben TV / Series / Movies 类别在标题命中特摄词表时优先归特摄（其余类别优先级不变）。游戏按明确信号（中文 游戏 / 遊戲、PC Game(s)、FitGirl、Switch ROM 标记 NSP / XCI）无条件判定，泛化词 repack / switch 只在非视频且不命中剧集特征时归游戏（裸 game(s) 不再作为依据，`Dune ... REPACK 2160p` 是电影，`Game of Thrones (2011)` 不是游戏）。日剧保留 日剧 / 日劇 / 真人 / jdrama / dorama，单独英文 drama 不再强行归日剧。跨源合并（Host `mergeAndDedupe`、客户端 `mergeByHash`、桌面 `index.html` 的 `mergeAllRows` 与 `server.py` 的 `_resolve_merged_type` 同策略）中，动画与电影 / 剧集冲突时只保留可信动画（动漫来源类别或标题强特征，含仅含 StudioBand 的标题；YTS `genres: Animation` 等可信动画同样保留），避免旧的标题式误判覆盖明确的电影 / 剧集；其余类型冲突按来源优先级处理。

- **阶段 26 类型与实体修复**：`guessType` 将明确音乐主题（中文 音乐 / 音樂，独立英文词 `ost` / `album` / `soundtrack` / `music`）与纯音频编码（`flac` / `mp3` / `lossless`）分开——前者始终优先，后者只在无视频证据时判音乐，带 `1080p` / `BDRip` / `REMUX` / `x265` / `HEVC` 等视频规格的动画或影片（如 Frieren FLAC）继续走合集 / 动画 / 剧集 / 电影判断，纯动画来源再归动画；视频规格补齐 `avc` / `10bit` / `brrip` / `webdl` / `hdtv` / 常见容器词 / `1920x1080` / `1280x720` / `3840x2160` 等 Android 同款 token；Knaben provider 取非空 `cachedOrigin`（缺失/空白回退 `origin`）归一化，空→`knaben`；Knaben / TokyoTosho / 桌面 LimeTorrents / TorrentDownloads 的类别映射新增 `Raws`→RAW、`Batch`→合集（先于 anime）；Knaben 标题 HTML 实体先解码一次再用于展示 / 类型 / 磁力 `dn`（`R&amp;H`→`R&H`）；桌面 `_acgnx_type` 将 raw 判断先于 batch（`Raw / Batch`→RAW）并补 `batch`→合集，`src_limetorrents` / `src_torrentdownloads` 改用 `_knaben_type(cat, title)` 对齐插件与 Android。

- **阶段 30 第二轮真实审计修复（插件 / 桌面 / Android 对齐）**：标题强特征 `ANIME_TITLE_RE` 与资源规格 `VIDEO_SPEC_RE` 的英文词边界由 JS `\b` 改为 ASCII lookaround（`(?<![a-z0-9])` / `(?![a-z0-9])`），`..._ToonsHub_.mkv` 命中动画、`...BDRip_...` 命中电影，`StudioBandit` 仍被拒绝；合集规则补 `全季|全\s*\d+\s*[集话話期]`（三体 第一季[全8集]→合集）；剧集 SxxExx 允许 `.` 与版本后缀 `v\d+`（`S01E20v2`、`S01.E20`→剧集，`S01E20x`、4 位集数 `S01E2000` 不命中），Season/Episode/EP/TV/Series 同用 ASCII 边界；TPB 标题实体先解码一次（`R&amp;H`→`R&H`，磁力 `dn` 同步解码且不残留 `&amp;`）；Knaben Books 单独类别按标题漫画特征（manga / comic(s) / 漫画 / 卷号 `v01-14`、`vol. 1`、`volume 3`）判漫画、否则「其他」，`Comics` / `Manga` / `Books / Manga` 仍直接漫画，Music/Audio/TV/Movies/Anime/RAW/Batch 等既有类别不变；桌面 `src_nyaa` 补读 `<nyaa:size>` 并复用 `_parse_size`（70.2 GiB→75376676044 字节），桌面 `src_tpb` / `_guess_type_from_title` / `_SERIES_RE` / `_knaben_type` 与插件同步。

- **阶段 32 最后一致性收尾（插件 / 桌面 / Android 对齐）**：RAW 标题识别统一为 Android 同款语义 `(?<![a-z0-9])raw(?![a-z0-9])|生肉`（大小写不敏感），`_RAW_` / `RAW` / `Raw 1080p` / `某片 生肉 1080p` → RAW，`Erai-raws` / `Erai_raws` / `Some.RAWs` / `draw` 不命中（TokyoTosho Raws 等类别映射不受影响），`guessType` 中 RAW 的优先级位置未改。客户端 `ANIME_MERGE_TITLE_RE`（插件 `client.js`）与桌面 `index.html` 的外层 `\b` 改为 ASCII 边界，`_ToonsHub_` / `_SubsPlease_` 等带下划线标题可作合并信任的动画强特征，StudioBandit / ToonsHubX 等更长单词仍拒绝。插件 `knabenCategoryOf` 的 games / books / manga / comics / tv / series / movies / films / raws / batch 类别 token 统一 ASCII 边界（`TV_Shows`、`Movies_HD`、`Some_Raws` 命中；`Anime / Raw`、`Raw / Batch` 仍 RAW，`Books` 策略不变）。桌面 `src_bt4g` 的 title 与 description 各段统一折叠连续空白并 trim（`www.UIndex.org    -    Dune …` → 单空格），标题段比较与 `magnet_of(hash, title)` 使用同一折叠 title；真实 60 条 BT4G 对照插件 title / format / size / type 60/60 一致。

## InfoHash 规范化与 magnet 校验（Host / 客户端一致）

- `normalizeInfoHash`（客户端 `normalizeHash`）：去空白并剥离一次 `urn:btih:` 前缀（大小写不敏感），把 40 位 Hex 或 32 位 Base32 归一为 40 位小写 Hex；解码后全零（含 32 个 `A` 的 Base32）与非法长度（如 41 位 Hex 不被截断）返回 `null`；64 位 v2 hash 不在此函数处理。
- `infoHashOf(magnet)` 只读取查询串中的 `xt` 参数（按 `&` 分段、`key=value`、分别安全 `decodeURIComponent`，支持 `xt=urn%3Abtih%3A<hex>` 等编码形式）：只从 `xt=urn:btih:<40位 hex 或 32位 Base32>` 取 btih，`dn` / `tr` / `xl` 等参数里的 `btih:` 文本不参与；多个 btih 中任一非法（nothex / 全零 / 41 位 / 编码损坏）即整条哈希判定失败，全部合法时取首个。
- 原始 magnet 的可用性（`usableOwnMagnet`）：必须是 `magnet:?` 且至少带一个 `xt`，所有 `xt` 都必须为受支持形式——`urn:btih:`（规则同上）、v2 纯 sha2-256 multihash `urn:btmh:1220<64 位 hex>`（大小写不敏感，digest 全零拒绝，与桌面 `magnetXtKind` 一致）或旧式 `urn:sha1:<40 位 hex>`。无 `xt`（如 `magnet:?dn=OnlyName`）、空 `magnet:?`、编码损坏或夹带非法 btih / 畸形 btmh（短值如 `urn:btmh:abcd`、`1220` 后非 64 位 hex、含非法字符、全零 digest）的多 `xt` 一律拒绝，回退到合法 `infoHash` 重新生成磁力（无可用 infoHash 则判无磁力）；合法纯 btmh（无 btih）原样保留。合法原始 magnet 不改写其参数顺序或内容。
- `magnetOf` / 客户端 `magnetFromHash` / 桌面 `magnet_of` 生成 `magnet:?xt=urn:btih:<40 位小写 hex>[&dn=...]`：标题先按阶段 35 规范折叠空白（去首尾 Unicode White_Space、连续空白折叠为单个 ASCII 空格），为空不带 `dn`；编码前把标题中的孤立 UTF-16 代理项替换为 `U+FFFD`（正常 emoji 等成对代理项不变），避免 `encodeURIComponent` 抛 `URIError`。上游自带的完整合法 magnet 保持原样、不改写其 `dn` / 参数顺序。
- 客户端 Hash 按钮、收藏新增 / 批量收藏、JSON 导入与 JSON 备份统一使用规范 hash；旧收藏里的 Base32 / `urn:btih:` 前缀 / 大写 Hex 也会显示 Hash 按钮并复制规范 hex（无法归一的非法 / 全零值保留原值）。

## 磁力链与公共 Tracker

- 源设置提供「磁力链自动附加公共 Tracker」开关（默认开启）：复制、打开、批量导出磁力时，自动在磁力链上去重拼接精选公共 Tracker（`tr` 参数），加速下载器获取元数据。
- 该处理只作用于输出给用户的磁力链，不影响按 `infoHash` 的跨源去重、排序与筛选；关闭开关后输出各源原始磁力链。

## 阶段38：搜索源安全与三端一致性修复

- **BTDig 0 结果判定（F-2，插件 / 桌面 / Android 对齐）**：`parseBtDigHtml` / `_parse_btdig_html` 在没有 `one_result` 块时，只有页面含显式 0 结果文案（`No results found`、`Found 0 results`、`0 개의 결과가 있습니다`、`没有找到`、`找到 0 条结果` 等，与 Android `BtdigParser.ZERO_RESULT_RE` 同一组）才返回 `[]`；空正文、维护页、软 404、上游 200 错误页、或存在 `one_result` 外壳但全部无法解析时一律抛「BTDig 返回异常页面」（桌面 `src_btdig` 按既有约定返回 `(None, 'BTDig 返回异常页面')` 源错误）。健康探测复用同一解析器：真实结果块或显式 0 结果页才可用，仅含 `btdig` 品牌字样的维护页判失败。阶段15/17 中「普通空页返回 []」「含 btdig 品牌标记即判可用」的旧断言已按 Android 新语义更新。
- **BTDig 路由与详情链接（F-1/F-4）**：插件/桌面 onion 请求继续使用 curl 且不带 `-L`，SOCKS 仅接受回环端点；详情 href 只接受官方 `btdig.com`（含子域）/ 官方 onion（含语言子域）的绝对 URL 或站内相对路径，并统一改写为本次实际入口 origin；外域绝对 URL、`//evil` 协议相对外域、`javascript:` / `data:` 一律丢弃。Android 侧 BTDig 专用请求使用关闭重定向的独立 client（3xx 视为错误，Location 仅进入诊断信息，不发起第二次请求），`parseProxy` 与 `BtdigRoute` 拒绝非回环 SOCKS；其它来源保留原有重定向与 HTTP 代理行为。
- **Android 429 回退规则（F-3）**：仅 HTTP 429 且 JSON 含可解析 `limit.resetAt` 才记录 Solid/BitSearch 共享额度并回退同站 HTML；429 无 resetAt 时保持 `HTTP 429`，交给阶段15 `NetworkPolicy.withOneRetry` 做一次退避重试，重试仍失败则抛原错误，不再静默回退 HTML 或误记额度；非 429 继续不记录、不回退。
- **三端类别 / 字段（F-5）**：BitSearch API（数字或文本）与 HTML、SolidTorrents API 数字类别与 HTML 类别文本使用同一套类别映射（Movies→2、TV→3、Anime→4、Softwares→5、Games→6、Music/AudioBook→7、Ebook/Course→9、XXX→10、Other→1；文本取 `/` 前首段；API 数字类别沿用 `SOLID_CAT_MAP`）；SolidTorrents API 的历史非数字字符串（`Video` / `Audio` 等，真实 API 不返回）保留阶段22既有的 format 原样回退。Android 类别表补 `animation→4` 与顶层未知时的整串兜底，移除裸 `audio`、`podcast`、`erotic`、`docs`、`program`、`show`、`others` 等与规范冲突的别名。BitSearch / Solid / BTDig 的 `provider` 在 API 与 HTML 路径均与源名一致；hash 统一为 magnet 的合法 `btih` 优先、下载链接 hash 兜底；桌面 BTDig `id` 改为 `btdig:<hash>`（与插件/Android 一致），`provider` 为 `btdig`。Solid/BitSearch HTML 的详情与种子链接只保留与实际成功页面同 host（含端口）的 URL；外域/协议相对外域链接置 `null`，不再作为可点击详情输出。
