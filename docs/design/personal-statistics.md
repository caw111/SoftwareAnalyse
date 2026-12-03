# 公开门户与本人统计

对应C07/C08/C10、FR-STAT-005/008、FR-SCHOLAR-002和FR-PORTAL-001/009。不新增数据表，沿用当前有效授权与不可变目录修订。

## 统计与授权

公开门户使用独立scholar.id，不以姓名寻找或合并人物。确认关系须同时满足outcome_binding.scholar_id与portal_binding.scholar_id一致、属于同一账号且账号仍为RESEARCHER。成果使用EXISTS筛选，每个规范work.id只计一次。来源署名候选使用contributor_revision，排除有效确认集合；仅有署名或门户管理权不会自动确认成果。两个合著者分别确认同一成果时各自计一，全库数量仍只计一。

公开题录与统计读取同一catalog revision，人物元数据及确认授权按当前状态；公开历史目录不恢复已撤销的私人授权或成果关联。响应明确标注这一语义。每次门户请求在REPEATABLE_READ只读事务中完成，避免分页总数与分区统计跨不同关系状态。确认集合不使用只按catalog revision的旧缓存，撤销、解除门户或失效身份后下一次请求立即更新。

本人统计从认证会话确定user_id，接口不接受他人ID作为作用域。USER可看自己的申请和反馈，确认成果需有效RESEARCHER身份及门户授权；ADMIN使用已有管理统计。成果按real/demo分开，私有申请和反馈包含本人全部状态并明确不受成果数据集筛选。公开响应不返回账号ID、私有说明/标签、申请状态或材料。

类型、业务年份、引用来源/已知覆盖及OA覆盖复用CatalogService.aggregate；缺失年份单列，引用未知不按零计。未设置确认关系时返回空集合及零计数，不将候选数量冒充已确认数量。

## 桌面流程

公共成果中的已识别人员生成带独立ID的门户按钮，未识别姓名保留来源文本。学者列表的成果按钮打开同一门户。门户显示确认/候选分区、各自总量、分页和独立统计页；公开成果详情可继续按人员导航。模态窗口返回保留原成果、检索筛选和位置，题录沿用进入时的目录版本。本人统计入口位于个人成果页，显示类型、年度、引用覆盖、本人申请及反馈状态。

## 实现与验证位置

- PersonalStatisticsService/Controller：有效确认集合、门户分页和本人作用域。
- CatalogService：搜索/聚合共用过滤，既有全库缓存行为保持。
- MainWindow.PersonalStatistics.cs：门户、统计及人员按钮；MainWindow.IndexRequests.cs复用公开成果查看器。
- PersonalStatisticsTest：分区、双合著者去重、四类型、未知年份/引用、撤销、身份/门户失效、同名隔离、分页/非法输入、历史版本及HTTP对象权限。
- MainWindow.CoreSmoke.cs：真实WPF人员按钮、两分区、统计页、成果返回及本人统计，保存PNG。

C06软删除/归并已在目录发布层补足统一有效性规则，并验证这些集合，见[归并整合验收](../verification/work-merges-2026-12-03.md)。来源弱匹配改变来源候选，不自动增加确认统计；最新证据见[本批验收](../verification/source-identity-reviews-2026-12-03.md)。
