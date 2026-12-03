# 成果生命周期阶段验收

C06的生命周期部分已实现，C06整体尚未完成，仍缺成果归并、旧ID/关系迁移、弱匹配及授权纠正。V15为work/work_revision增加生命周期状态并新增lifecycle_change，既有V1–V14迁移保持不变。

管理员从成果目录进入生命周期窗口，按独立ID/标题和状态分页检索，填写原因及证据，执行RETRACT/REINSTATE/DELETE/RESTORE。请求带baseRevision和requestKey，发布锁保证状态、历史快照、倒排、审计及目录指针同事务提交；同键相同请求重放不重复发布，不同请求拒绝。

默认目录/统计保留显式标记的撤稿成果，excludeRetracted=true可以排除；软删除从新版检索、分面、公开/本人统计、共著证据及参考内链移除，最新详情410 WORK_REMOVED，旧版本保持可读。恢复沿用删除前撤稿状态，解除撤稿须独立操作。来源更新保留生命周期，不静默复活。新确认及纠错/旧申请终审拒绝已删除目标。个人说明/标签/顺序保留，仅本人可从失效成果入口只读访问，恢复后重新展示。

本机完整153项测试通过，含七项生命周期专项：跨入口传播、旧版本、私人说明、撤稿恢复、来源更新、待审拒绝、索引故障回滚/重试、幂等/冲突及双审核竞争、HTTP授权。V7旧库逐步迁移验证扩展至V15。Release桌面编译零警告/零错误。

新增具名原生检查lifecycle-native-retract-delete-private-history-and-restore，必须取得远端JSON和PNG及PostgreSQL完整结果后才标生命周期最终通过。当前记录为等待远端验收。

5143ee0的[流水线](https://github.com/caw111/SoftwareAnalyse/actions/runs/47066902732)已取得H2完整通过、19项原生流程通过及PNG。已下载JSON并复核软删除窗口、完整统计数字和底部按钮，截图裁剪已修正。PostgreSQL发现旧测试随机选择已删除记录及仍计入删除总量的两处假设；863ef81将通用活动成果测试数据限定到可见集合、统计预期对齐生命周期过滤，保留生命周期专项的删除拒绝断言。本机PlatformIntegrationTest专项复验通过；修正提交的远端完整验收待核对，尚不标生命周期最终通过。

863ef81的[最终复验](https://github.com/caw111/SoftwareAnalyse/actions/runs/47067724957)整条流水线成功，已核对JUnit：H2和PostgreSQL各153项，失败/错误/跳过均0。原生19项及打包通过，生命周期部分记为通过；C06其他治理仍按完整范围继续。
