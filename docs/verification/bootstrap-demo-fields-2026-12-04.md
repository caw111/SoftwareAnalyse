# 新建模拟库的项目和奖励字段回归

2026-12-04。本轮使用新 Bootstrap 的固定 JAR，在全新目录初始化 H2 2.4.240，经真实公开 HTTP API 串行核对筛选、固定版本详情和统计。所有输入均为课程模拟资料，不代表真实科研事实或人工清洗正确率。

JAR SHA-256：`1129d4853bd0225524e2b954251798d6dd108e8a848fefe7a30e1b6415ec7957`。该 JAR 对应的 `AdvancedSearchIntegrationTest` 整类 90 项通过；本页只报告另起服务后的独立公开 API 结果。

新样本给项目补充“课程模拟重点项目／青年项目”类别，给奖励补充两个模拟奖名、两个模拟等级及 PERSON／ORGANIZATION 类型。机构奖励保存完成单位，个人贡献数组仍为空；原有 `i % 19 == 0` 的未知日期规则不变。`authority=DEMO` 仍为模拟标识，没有补造真实资助方或授奖机构。

## 实际分母

标准新库路径为 `artifacts/verification/demo-field-regression-64-1129d4853bd0/catalog.mv.db`，发布版本 1，共 64 条模拟、0 条真实：论文 40、专利 8、项目 8、奖励 8。40 个串行公开请求全部符合预期：39 个 HTTP 200，1 个不兼容筛选参数的 HTTP 400，无业务请求超时。

另一次全新 10,000 条初始化位于 `artifacts/verification/demo-field-regression-10000-1129d4853bd0/catalog.mv.db`，发布版本 50：论文 6,250、专利 1,250、项目 1,250、奖励 1,250，真实记录为 0。全目录 100 页及全部 2,500 条项目／奖励详情均已读取；2,623 个串行公开请求为 2,622 个 HTTP 200、1 个预期 HTTP 400，没有业务 HTTP 503。[紧凑机器证据](evidence/bootstrap-demo-fields-2026-12-04.json)分开保存两个新库及其分母。

沿用[旧机械审计](frozen-catalog-quality-2026-12-04.md)公开声明的每类型 15 项业务检查表，所有记录保留在分母。字段槽位完整率与“全部字段齐全记录比例”分开统计，不借缺失删除记录。

| 新库／类型 | 记录数 | 已填／适用字段槽位 | 槽位完整率 | 全部检查字段齐全记录 | 缺口 |
| --- | ---: | ---: | ---: | ---: | --- |
| 64 条库／PROJECT | 8 | 118/120 | 98.3333% | 7/8 | 日期及精度各 1 |
| 64 条库／AWARD | 8 | 120/120 | 100% | 8/8 | 无该检查表缺失 |
| 10,000 条库／PROJECT | 1,250 | 18,618/18,750 | 99.2960% | 1,184/1,250 | 日期及精度各 66 |
| 10,000 条库／AWARD | 1,250 | 18,618/18,750 | 99.2960% | 1,184/1,250 | 日期及精度各 66 |

64 条库的两个项目类别、两个奖名、两个等级分别各 4 条；机构奖励 4 条、个人奖励 4 条。全库未知业务日期 4 条，包含上述 1 条项目；奖励的未知日期本次为 0/8，不据此声称生成器不再产生未知奖励年份。

10,000 条新库的两个项目类别各 625 条，两个奖名分别 626／624 条，两个等级各 625 条；机构奖励和个人奖励各 625 条。全库未知业务日期为 527 条，其中项目和奖励各 66 条，没有用新类别或奖项元数据补造年份。

## 公开行为和保留边界

全目录分页、类型分布、详情内容修订、统计及未知年份桶均使用同一发布版本。回归逐条读取所有项目／奖励详情；通过现有 `projectNumber`、`projectLead`、`funder`、`awardName`、`awardObject` 检查返回总数与统计相等。机构对象筛选只返回机构奖励，个人奖励的署名单位不当作获奖对象。加年份范围时未知日期记录被排除；不加范围时仍保留。项目类别与奖级从固定版详情核对，没有新增或假设独立筛选参数。

两个服务均已关闭，再使用已有只读导出器读取各自全量公开投影，项目／奖励逐字段计数与 API 完全相同，全部新记录来源可定位。两个新库的只读导出前后 SHA-256 均未改变：64 条库为 `21798973fa4383eaa212de5b91de5c48b703f5ca52639622a7eaa011f17ab25d`，10,000 条库为 `762cd31c8850cb8a07ad036f3defc3754f03575266c7e4a11dda301ce0ecf185`。

新字段仅影响新初始化的演示库。五个旧冻结目录的数据库 SHA-256 仍与已接收的旧审计一致，旧 10,000 条目录、514 条真实资料及人工评阅包没有被覆盖。尤其真实 CNIPA 的 30 条授权日期缺失仍在旧报告分母内，本次没有关闭整体 SRS §8.9 门槛。计划起止日期、来源发布日期／修订时间等补充字段仍按缺失或未知报告，没有用采集时刻代填。

## 复验和证据

在全新工作目录，用上述固定 JAR 启动 `--app.demo=true --app.demo-count=64`，显式给定新的 H2 路径，例如 `artifacts/verification/demo-field-regression-64-recheck/catalog`；禁用采集 worker／precheck，等待 readiness 为 UP。然后运行：

```powershell
python scripts/verify-demo-fields.py --self-test
python scripts/verify-demo-fields.py --api http://127.0.0.1:19183 --expected-count 64 --jar artifacts/verification/bootstrap-demo-filters/academic-platform-api-1129d4853bd0.jar --database artifacts/verification/demo-field-regression-64-recheck/catalog.mv.db --out artifacts/verification/demo-field-regression-64-recheck
```

10,000 条复验改为 `--app.demo-count=10000` 和 `--expected-count 10000`，同时再换一个全新数据库／输出目录；两个规模的启动和请求均串行。脚本拒绝覆盖已完成的 `verification.json`。运行目录保留 `verification.json`、`query-results.json`、`request-log.json`、逐条 `project-award-details.ndjson` 及服务关闭后的 `closed-db-quality.json`、`closed-public-projection.ndjson`。API 字段脚本与旧机械检查脚本的 SHA-256 均记录在结果中；此次只作串行功能核验，未作并发、性能、WPF 或人工正确率测量。
