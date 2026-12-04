# E03 人物机构查询与机构治理

对应 SRS FR-SCHOLAR-001、FR-INST-001、FR-ADMIN-002/005、§6.3 与 §6.4。验收结果以本批验证记录为准，设计不代替实际运行证据。

## 身份与归并边界

机构使用独立 ID。同名、英文名和共享域名只生成公开候选，不自动合并；新建/编辑须明确核查候选，机构申请审批遇弱候选须显式 DISTINCT。ROR 及历史保留 ROR 被其他规范组占用时，不能以独立登记覆盖强标识。

归并仅处理同一机构的重复登记，不表示真实机构重组、拆分或上下级调整。管理员指定两边独立 ID，读取双边资料与版本，再提供证据、理由及 duplicateConfirmed。目标须启用，已归并旧 ID 不能假作独立机构。两个完整规范组的当前及历史 ROR 出现多个不同强标识时，预览和提交均拒绝，不能通过空 ROR 目标中转绕过。

## 存储与版本

| 表 | 内容 |
| --- | --- |
| institution_state | 当前状态、对象版本、最近修订与创建发布版本 |
| institution_revision | 名称、地区、网站、域名、ROR、状态的有效区间快照 |
| institution_identity_revision | 原 ID 在特定目录版本对应的规范 ID |
| institution_governance_alias | 旧名称、英文名、ROR 及治理事件、证据 |
| institution_change / institution_change_subject | 请求键、哈希、操作者、理由、证据、前后资料与受影响原始 ID |
| scholar_directory_state | 人物创建发布版本，固定版翻页不混入后来新增人物 |
| scholar_field_set / scholar_field_revision / scholar_field_change | 有来源的完整研究领域集合、公开来源及私有变更依据 |

V20 保持 institution 两列兼容。资料与身份区间为 [revision,valid_to)，空上界代表当前有效。机构治理按全局发布锁→机构登记锁，在同一事务写快照、身份、别名、事件、审计及发布指针；版本冲突返回409。同请求键同内容不重复发布，不同内容拒绝。

A→B 再 B→C 时，A/B 新映射到 C，旧版 A→B 区间保留。源机构行和所有原贡献/署名映射/来源 ID 均不移动。旧名称和 ROR 保留来源线索；公开接口不泄露治理理由或私有材料。

V21 为管理员新增、门户审批新增及可信 ORCID 来源新增人物记录创建版本。领域完整集合按全局基准版本发布，空集合表示明确清空，旧版继续读旧集合。

升级前缺少的历史不可重建：既有机构以0版 legacySnapshot 基线保存，既有学者创建版为0；演示或兼容直接录入行允许缺状态回退，首次治理前补基线。它们不证明升级前某日期的准确名称或任职。旧新增入口明确 internal:legacy-admin-institutions 来源未知，不捏造公开网址。不存在的目录版本返回410；长期回收策略另由E08实现。

## 停用与关系保留

ACTIVE允许新选择，DISABLED禁止新选择，MERGED旧ID用于历史及去向查询。新人物/门户/补录/导入/机构署名映射须明确选择启用规范ID；提交旧ID不静默换成目标。审批与复核采纳前再次检查状态与版本。

既有人员机构、门户权限、成果确认、私有说明及历史署名保留。仅改题名而不改旧机构关系的修订允许保存。不同已识别人物即使同名也不能套用原人的停用机构关系。重复成果归并可以保留两篇已有历史关系；恢复启用只恢复未来选择，不改变账号授权。

## 查询语义

学者机构筛选使用当前登记机构，经查询版本的规范映射解析，不将当前归属当作历史任职证明。成果检索和机构统计使用当时成果署名机构：同一成果多个原ID在该版归到一机构时计1，旧版仍按旧身份统计。贡献保留原institutionId，补canonicalInstitutionId及该版名称/状态；详情规范机构集合附sourceIds。

fieldScope=profile默认使用有公开来源登记的研究领域，展示来源名称/网址，明确不代表本人认证；outcomes使用该版明确关联的署名成果领域，不推断为本人当前方向。两范围可按该版领域分类树包含子领域，不从简介猜测标签。姓名/确认别名可命中多个独立人物，桌面不自动选择首人。公开别名仅显示文本、来源和版本；门户已认领状态显示当前授权。

## 接口与桌面入口

匿名 GET /api/institutions 支持q/state/page/size/revision，GET /api/institutions/{id}显示请求ID/规范去向/rawProfile/aliases/relatedIds。GET /api/scholars支持姓名、机构、领域、范围、子领域、数据集和固定版分页；GET /api/scholars/{id}/fields读取公开领域来源。未传page的旧人物接口仍返回最多100项数组，分页默认20/最多100。

管理员 POST /api/admin/institution-register、/api/admin/institutions/{id}/edit、/state，GET /api/admin/institution-merges/preview，POST /api/admin/institution-merges，GET /api/admin/institutions/{id}/history，POST /api/admin/scholars/{id}/fields。机构修改携带对象版本；领域发布携带基准目录版，最多20项/每项100字。所有写入须通过认证管理员及参数校验。

桌面人物页和管理目录有机构入口，机构20条分页固定目录版，按旧ID可读原始资料/去向。历史按钮查询请求的原ID；编辑/状态操作明确进入规范对象。新选择只列启用规范机构，旧申请保存的失效ID保留标记且必须明确改选后保存。检索词表保留停用机构用于历史分析。改变筛选重新查最新版并回第一页，翻页延续上次成功条件与版本；取消/错误保留输入。

## 验证边界

接口测试覆盖旧名/旧目录、链式归并与ROR中转、统计去重、署名/来源/授权保留、停用拦截、已识别同名人替换、固定人物创建版、竞争与事务回滚。Windows原生检查必须实际操作登记/编辑/启停/双边归并/旧ID及人物两范围筛选并复核PNG。H2、PostgreSQL、WPF与完整运行包结果记录到本批验收及总台账，尚无证据的门槛保持未完成。
