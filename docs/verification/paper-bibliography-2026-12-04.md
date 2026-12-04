# 论文卷期页的采集、展示与旧版复核

Group2 功能提交 `eaa29e9` 把两个正式来源提供的出版信息写入规范论文详情。检索结果的主详情与参考文献跳转后的公开详情使用相同的中文标签。字段保留来源给出的前导零、增刊期号、电子页码和文章号。

| 来源字段 | 规范字段 | 展示 |
| --- | --- | --- |
| Crossref `volume`、`issue`、`page`、`article-number` | `volume`、`issue`、`pages`、`articleNumber` | 卷、期、页码、文章编号分别展示 |
| OpenAlex `biblio.volume`、`biblio.issue` | `volume`、`issue` | 卷、期 |
| OpenAlex 同时给出 `first_page` 和 `last_page` | `firstPage`、`lastPage`、`pages` | 展示页码范围，两端相等时展示一个值 |
| OpenAlex 只给出 `first_page` | `pageOrArticleNumber` | 标为“页码或文章编号”。OpenAlex 可能将电子文章号放在该字段 |
| OpenAlex 只给出 `last_page` | `lastPage` | 标为“末页” |

## 真实资料核对

Group2 `121840b` 的 Windows 复测通过全部 32 项原生检查，保存 149 张截图。主详情截图能看到完整的卷、期、页码范围与独立文章号，参考论文子窗口保留了含义未区分的“页码或文章编号”。两处均已复核实际图像。H2、PostgreSQL 各通过 344 项。[复测运行](https://github.com/caw111/SoftwareAnalyse/actions/runs/47341359792) · [原生证据与截图](https://github.com/caw111/SoftwareAnalyse/actions/runs/47341359792/artifacts/15846471604)

Crossref 将六份原始响应重新送入正式解析器，按 DOI 与版本 6 的 270 篇逐条对齐。逐项比较卷、期、页、文章号的值及缺失状态，共 1,080 项，差异为 0。原文和解析结果均为 260 篇有卷、260 篇有期、270 篇有页、0 篇有独立文章号。冻结数据库复核前后的 SHA-256 一致。[Crossref 重放证据](evidence/crossref-bibliography-2026-12-04.json)

OpenAlex 的旧请求没有选择 `biblio`。本次用正式采集任务在独立空库重新请求同样的四个 OpenAlex ID，两页均返回 HTTP 200。公开版本 2 下，四篇都有卷、期，两篇给出完整页码范围，一篇只有定位值 `31`，一篇未提供页码。逐条比对原始响应与公开详情，四篇一致，统计总数也是四篇。[公开详情与原始字段对照](evidence/openalex-bibliography-2026-12-04.json) · [OpenAlex 论文属性说明](https://help.openalex.org/data/works/attributes/)

复测运行包内层 ZIP 共 227 项，SHA-256 为 `5563ea881a419211f096c30fb1814b95caa7d4d8db56854b626cdd2eed737f7e`。包内 JAR 和 EXE 与同一运行的独立测试产物逐字节匹配，包内 Java 启动后的桌面连通检查通过。[完整 Windows 运行包](https://github.com/caw111/SoftwareAnalyse/actions/runs/47341359792/artifacts/15847470192)

## 已发布记录

对已经发布的 Crossref 记录，管理员用原采集来源重新处理，同一原文产生新版解析结果时，可在元数据冲突队列比较原文、当前值、候选值和解析版本。选择采纳后，系统按原成果 ID 发布新版本，历史版本仍显示当时的题录。如同一来源已有较早的复核决定，可通过成果修订入口比较新原文、记录理由并发布明确修订。OpenAlex 的旧响应缺少 `biblio` 时需要重新采集来源。

`PaperAccessTest` 使用相同原文依次执行旧版导入、重采、管理员采纳、重复提交，检查旧版本保留、新版本字段、来源共用、审核锁以及重复提交计数。Windows 原生用例从主详情进入参考文献、打开另一篇论文并返回，同时检查全字段和单个定位号两类题录。

首轮 Windows 检查 32 项全部通过，148 张 PNG 文件均可解码。其中，参考文献子窗口截图完整显示了“页码或文章编号”，主详情截图只拍到 DOI。补充的主详情测试会滚动至题录并检验其边界完整落在可见区域内。该轮完整 Windows 包有 227 项，包内应用使用自带 Java 启动并连通，内层 ZIP 的 SHA-256 为 `d97b7cd31430e58d3567be1e03ebfa897314c5fbd116de87f3fbcd306f418f93`。[双库与原生运行](https://github.com/caw111/SoftwareAnalyse/actions/runs/47339779819) · [下载运行包](https://github.com/caw111/SoftwareAnalyse/actions/runs/47339779819/artifacts/15844580912)
