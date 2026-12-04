# 核心模块行覆盖率

SRS §8.8 要求至少三个核心模块分别达到 80% 行覆盖率。H2 工作流使用 Java 21 和 JaCoCo 0.8.15 对完整后端测试套件计数，分别检查下列模块。

| 模块 | SPEC | 计入的实现 |
| --- | --- | --- |
| 清洗、去重与消歧 | DATA-01、DATA-02、DATA-03 | 来源解析与字段映射、导入发布、规范成果身份、冲突与归并、人物与机构候选复核、机构规范化、署名 ORCID 规范化、论文链接和来源核验 |
| 检索与排序 | SEARCH-01 | 版本与修订、索引构建、词项与排序、高级筛选、成果检索与详情、学者目录检索、领域树 |
| 统计计算 | STAT-01 | 公共聚合、个人与管理统计、共著图、版本化快照、重建任务及其控制器与执行器 |

各模块具体源文件在 `scripts/core-coverage.py` 的 `SOURCES` 中；跨职责类以 `METHOD_OWNERS` 指定方法归属。公开统计与搜索共用的筛选、检索谓词及路由计入检索模块；公共统计聚合与快照读取计入统计模块。测试、迁移、桌面视图和传输层不进入上述三个后端业务模块的分母。

同一源文件中的嵌套类、Lambda 和写在同一行的多个表达式按 JaCoCo 源文件行号去重。有执行指令的源码行进入分母，该行至少一条指令运行即计为已覆盖。判定使用整数比较 `covered × 100 ≥ total × 80`，显示的百分比保留两位小数。

## 复现与查看

在项目根目录运行以下命令。Windows 可将第一行的启动方式替换为 `backend\gradlew.bat -p backend`，其余参数相同。

```sh
bash backend/gradlew -p backend --no-daemon --console=plain -Pcoverage test jacocoTestReport
python scripts/core-coverage.py backend/build/reports/jacoco/test/jacocoTestReport.xml backend/build/reports/jacoco/test/core-modules.json
```

工作流将 XML、逐行着色的 HTML 以及包含每个文件分子、分母和未覆盖行号的 `core-modules.json` 放入 `backend-h2-tests` 产物。门禁依据每个模块的结果，任何一个模块低于 80% 均会使检查失败。PostgreSQL 另跑同一功能测试套件；桌面操作和原生运行包另有对应的 Windows 工作流。

## 2026-12-04 本地 H2 全量验收

E08 的目录保留、统计重建、热点计算及一万条数据上的 BM25 检索修订均参与本次构建。341 项测试通过，失败、错误和跳过均为 0。测试包含 9 项目录保留及迁移、6 项统计重建、8 项个人统计，以及按完整语料复算 BM25 和验证精确别名、历史词项及同分排序的回归。

| 模块 | 已覆盖行 | 可执行行 | 行覆盖率 |
| --- | ---: | ---: | ---: |
| 清洗、去重与消歧 | 1,333 | 1,392 | 95.76% |
| 检索与排序 | 481 | 486 | 98.97% |
| 统计计算 | 312 | 330 | 94.55% |

本次 H2 构建的 JaCoCo XML 的 SHA-256 为 `5fae9b21eb7df36131276a710a17645d8073b0b5627726ddfe910d80630b3697`。三个模块均达到逐模块 80% 门槛。[逐文件行数及未覆盖行号](evidence/core-coverage-2026-12-04.json)
