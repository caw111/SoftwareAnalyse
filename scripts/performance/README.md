# 服务器性能验收

普通构建、推送、PR 和部署均跳过压测。性能结论以对应提交的实际测量产物为准。

## GitHub 托管服务器

在已有的 CI 工作流上手动选择分支和性能验收选项。可使用命令 `gh workflow run ci.yml --ref Group2 -f hosted_performance=true`。工作流在本次 H2 和 PostgreSQL 回归通过后，下载同一提交的已测试 JAR 并校验 SHA-256。

一次性 Ubuntu runner 上运行 PostgreSQL 17、单个 Java 21 API 和 k6 1.4.2。目标固定为 runner 内的回环地址；模拟数据、数据库用户和端口只属于本次运行。先初始化 10,000 项模拟成果，再保留数据库与操作系统缓存、重启 JVM，分别记录 readiness 及首次检索、详情和统计。随后使用 20 个 VU 预热 300 秒、测量 300 秒。共享 CPU、内存和回环网络会影响与独立负载机、生产服务器的比较。

工作流产物 `hosted-performance-<commit>` 包含实测环境、冷启动、资源采样、完整 k6 指标、错误分类、服务端日志及恢复结果。测量后在同一容器内执行 `pg_dump -Fc`，再通过 `pg_restore` 恢复至第二个空库，核对目录版本及规范成果、来源、关联、审计的数量与内容指纹。数据库转储用临时文件保存，关闭后删除。指标越界或比对失败会使验收作业失败，已完成的测量仍保留。

## 独立验收服务器

在隔离的服务器验收环境部署 API + PostgreSQL，准备 ≥10,000 条模拟或真实成果并明确范围。可对**空的验收数据库**设置 `APP_DEMO=true, DEMO_COUNT=10000` 初始化模拟数据。此模式会创建公开文档中的演示密码，只能用在隔离验收环境；生产使用新库和 `APP_DEMO=false`。

安装 [k6](https://grafana.com/docs/k6/latest/set-up/install-k6/)，从独立负载机执行；若负载机和被测服务共机，必须说明竞争 CPU 的偏差。

```sh
BASE_URL=https://academic.example.com \
CONFIRM_SERVER_TEST=yes DATASET=demo CONCURRENCY=20 DURATION_SECONDS=300 \
ENVIRONMENT='server=4cpu/4GB; os=...; postgres=...; jvm=21/...; commit=...; apiReplicas=1; pool=8; client=separate-host; RTT=...' \
k6 run scripts/performance/server-load.js
```

脚本先确认至少 1 万条规范成果，固定发布版本。20 个 VU 预热 300 秒，等待 5 秒结束预热请求，再测量 300 秒。请求混合为 60% 检索、25% 详情、15% 统计；固定 50 组检索条件含合法空集合，其中 10 组非空文本查询使用 relevance 排序，覆盖 v0.3 的倒排与 BM25 路径。测量阶段的独立指标避免将预热混入 P95，慢失败也记入耗时；检验 HTTP 状态、载荷及版本号。阈值为检索 P95 < 2s、详情 < 1s、统计 < 3s、错误率 < 1%；验收报告另列实际错误原因，不能只看阈值绿灯。

输出 `server-load-results.json` 包含参数、查询集、计数、各端点 p50/p95/p99、错误率及元数据。服务端指标来自私有管理端口 `/actuator/prometheus`。生产不暴露 8081 到公网。

需要分别做的服务器试验：

1. 冷启动：重启测试 API，记录启动至 readiness、第一次检索/详情/统计及当时数据库缓存状态，独立成表。脚本 setup 的第一次请求不自动代表冷缓存。
2. 固定 1 副本基线：记录 CPU、RSS、GC、Hikari active/pending、数据库慢查询/连接数、网络 RTT；确认压测器自身没有饱和。
3. 固定 2 副本：保持数据集、请求集和数据库不变，比较吞吐/尾延迟。进程缓存分别预热，不将数据库瓶颈解释为自动扩容失效。
4. HPA：在服务器上观察升至 2 副本、稳定窗口及降回 1 副本，记录 Kubernetes 事件。默认 CPU 指标可能无法捕获数据库等待，应结合连接池和查询耗时判断。
5. 扩展不同查询集、冷缓存、随机/深分页与写入竞争。固定热查询不能证明 10 万条、真实中文相关度、突发流量或持续写入下达标。

可以使用 `kubectl top pods -n academic`、`kubectl get hpa -n academic -w`、`docker stats` 和 PostgreSQL 慢查询日志。结果提交到 `docs/verification/` 时保留硬件配置、测试日期、代码提交、数据来源与模拟占比，勿提交令牌或密码。
