# 调研：类似项目怎么做推荐和片单（2026-12）

只记结论和来源。链接都是公开资料，复用前请重新核实。

## 推荐

- **Jellyfin Home Screen Sections**：首页按行组织，包括：
  - “因为你看过”“类型（按观看历史加权随机）”“常看的片商或电视台”“年代”“某某主演 / 执导”；
  - “高分遗珠”（7.5 分以上、没看过、随机取）、“补完系列”、“再看一遍”。

  “因为你看过”的做法：从最近 15 部里随机挑种子，同一系列只取一个，最多出 5 行，每行 16 部。
  https://github.com/IAmParadox27/jellyfin-plugin-home-sections
- **LocalRecs**：
  - 把类型、演员、导演、标签、年代做成 TF-IDF 特征；
  - 用观看历史算一份口味画像：收藏的权重乘 2，越久以前看的权重越低，按 365 天减半；
  - 用余弦相似度给没看过的片子打分；
  - 不调用任何外部服务。

  https://github.com/rdpharr/jellyfin-plugin-localrecs
- **SuggestArr、Recommendarr**：从观看历史出发，用 TMDB 的“相似”或者大模型找候选，再去掉已经有的。https://giuseppe99barchetta.github.io/SuggestArr
- **Netflix 拼首页的原则**（2015 年的技术博客）：
  - 每一行都要有依据；
  - 一行一行地挑，挑下一行时要考虑已经放上去的行，并去重；
  - 在相关和多样之间、在新鲜和稳定之间取平衡。

  https://gwern.net/doc/www/netflixtechblog.com/2f5717e8bbdc98d2caf5c7a972359fbb7e7c0b28.html
- Emby 自带的 `/Items/{id}/Similar` 主要看类型，**而且永远会返回一些结果，哪怕匹配得很弱**，所以必须加评分门槛。https://emby.media/community/topic/51833-please-fix-more-like-this-suggestions
- Emby 的接口里有 `GET /Movies/Recommendations`。在 Jellyfin 里，它会返回按类别分好的推荐，例如“类似最近看过的”“你喜欢的导演或演员”。**在 Emby 上返回什么还没验证。** https://dev.emby.media/reference/RestAPI/MoviesService.html
- Emby 的 `/Items` 支持这些筛选：
  - `MinCommunityRating`、`MinCriticRating`；
  - `Filters=IsUnplayed`、`Likes`、`Dislikes`；
  - `SortBy=Runtime,CommunityRating,Random`；
  - `AnyProviderIdEquals`。不过有报告说一次传多个编号时只返回一条，所以**片单匹配要在本地做**。

  https://dev.emby.media/reference/RestAPI/ItemsService/getItems.html

## 片单数据源

| 来源 | 结论 |
|---|---|
| TMDB | 官方接口，非商业用途免费，要注明来源；有趋势、热门、高分榜单 |
| MDBList | 镜像了 IMDb Top 250（电影和剧集）、IMDb Moviemeter、Trakt 趋势；需要 API key；第三方资料说免费额度是每天 1000 次；**没有豆瓣榜单**。https://mdblist.com/toplists/ |
| IMDb | 免费数据集只能个人、非商业使用，不包含 Top 250，并且禁止转载。不要在公开仓库里放一份“自己算的 IMDb Top 250” |
| Trakt | 公开接口只需要 client ID；免费账号能建的个人片单数量有限 |
| Letterboxd | 接口需要申请，而且明确不给个人项目、推荐类和大模型类项目用 |
| 豆瓣 | 没有可用的官方接口。MoviePilot 用的是从豆瓣 App 里提取的密钥去调用移动端接口，随时可能失效。豆瓣的法律声明禁止爬虫，也禁止基于豆瓣内容做插件或 App；有报告说请求太频繁会被封 IP 约 6 小时。https://www.douban.com/about/legal |

## 对我们最有用的几条

1. 每个种子单独一行，并加评分门槛（成本低）。
2. 用 `/Items` 的筛选条件做规则行（成本低）。
3. GitHub Actions 每天生成片单 JSON，电视在本地用编号匹配（中等成本）。
4. 按 Netflix 的原则拼首页（成本低）。
5. 在本地算口味画像（中等成本）。
6. 豆瓣：只做一份手工维护的编号清单，要不要做由用户决定。
