# API v0.5

返回 UTF-8 JSON。公开目录匿名可读；私有操作用 `Authorization: Bearer <token>`。随机会话令牌有效 8 小时，数据库只存 SHA-256 摘要，登出即失效；密码用 PBKDF2。服务端每次核对最新角色和对象授权，客户端显示不是权限依据。远程使用有效 TLS，或本次部署采用的 SSH 加密隧道；本机回环入口为 `http://127.0.0.1:18080`，见 [部署说明](deployment.md)。

## 接口

| 方法与路径 | 授权 | 说明 |
| --- | --- | --- |
| POST `/api/auth/register` | 公开 | username、password、displayName；只能注册 USER |
| POST `/api/auth/login` | 公开 | 返回 token、expiresAt、user；密码运算并发上限 2 |
| GET `/api/auth/me` | 本人 | 最新角色、当前 scholarId |
| POST `/api/auth/logout` | 本人 | 撤销当前会话 |
| GET `/api/reference` | 公开 | 机构、已收录领域和最新 revision |
| GET `/api/works` | 公开 | 同版筛选、分页、总数、类型分面 |
| GET `/api/works/expansions` | 公开 | 百度翻译目标语种列表，每项包含 `code`、`zh`、`en`。读取列表不调用翻译 |
| POST `/api/works/expansions` | 公开，配置百度翻译或 Ollama 后启用 | 接收 `{q}`，百度翻译还可指定 `languages`，返回多语种检索词 `queries` |
| GET `/api/works/{id}` | 公开 | 题录、日期语义、贡献者、单位、领域、类型字段、来源摘要 |
| GET `/api/scholars` | 公开 | q、dataset；姓名不合并，返回独立 ID；最多 100 条 |
| GET `/api/statistics` | 公开 | 与检索相同筛选/版本，按规范成果去重 |
| GET `/api/graph/path` | 公开 | start、end、dataset、revision、from/to、field、institution |
| GET/POST `/api/claims` | 本人 | 查询本人申请 / 新建草稿 |
| GET `/api/claims?review=true` | ADMIN | 最近 200 条审核记录 |
| GET `/api/claims/{id}` | 本人或 ADMIN | 私有证据及有序状态历史 |
| POST `/api/claims/{id}/actions` | 按动作 | 带 version 的状态迁移 |
| POST `/api/institution-applications` | USER / RESEARCHER | 保存机构注册草稿，无需先认证科研身份 |
| POST `/api/institution-applications/{id}` | 本人 USER / RESEARCHER | 带 version 修改草稿或待补充机构资料 |
| POST `/api/portal-applications` | RESEARCHER且未绑定门户 | 保存新建门户草稿 |
| POST `/api/portal-applications/{id}` | 本人 RESEARCHER | 带version修改草稿/待补充门户资料 |
| POST `/api/outcome-applications` | RESEARCHER | 保存非论文补录草稿 |
| POST `/api/outcome-applications/{id}` | 本人 RESEARCHER | 带version修改草稿/待补充补录资料 |
| POST `/api/index-applications` | RESEARCHER | 保存四类型补采草稿 |
| POST `/api/index-applications/{id}` | 本人 RESEARCHER | version及details修改草稿/待补充范围 |
| POST `/api/index-applications/{id}/precheck` | 本人 RESEARCHER | version，显式重查本地及Crossref预览 |
| GET `/api/index-applications/{id}` | 本人或ADMIN | 范围、预检查、审核及执行进度 |
| GET `/api/index-applications/{id}/results` | 本人或ADMIN | page/size分页公开结果 |
| POST `/api/index-applications/{id}/actions` | ADMIN | version/action/reason，停止、接续或候选确认 |
| GET `/api/works/{id}/correction-template` | 公开 | 最新修订、锁定状态和可核对公共资料 |
| POST `/api/correction-applications` | RESEARCHER | workId/baseRevision/proposal/evidenceUrl/evidence保存纠错草稿 |
| POST `/api/correction-applications/{id}` | 本人RESEARCHER | version/details修改草稿或待补充提案 |
| POST `/api/admin/works/{id}/revision` | ADMIN | 有依据的原子公开修订 |
| POST `/api/admin/works/{id}/lock` | ADMIN | baseRevision/locked/reason，记录级人工锁定 |
| GET `/api/admin/works/{id}/changes` | ADMIN | 修订前后值、操作者、依据和来源 |
| GET/POST `/api/admin/quality/conflicts/{id}` | ADMIN | 对比来源 / version/baseRevision/action/reason/locked裁决 |
| GET `/api/feedback/challenge` | 公开 | 一次性匿名提交校验，5分钟有效并限流 |
| POST `/api/feedback` | 公开或登录 | 成果/门户反馈，匿名需challengeId/answer |
| GET `/api/me/feedback` | 本人 | page/size分页本人反馈 |
| GET `/api/feedback/{id}` | 本人或ADMIN | 私有资料、处理进度及历史 |
| POST `/api/feedback/{id}/status` | 查询凭据持有人 | receipt查询单条记录 |
| POST `/api/feedback/{id}/supplement` | 本人或凭据持有人 | version/description/evidenceUrl/receipt补充待补充反馈 |
| GET `/api/admin/feedback` | ADMIN | page/size分页反馈审核队列 |
| POST `/api/admin/feedback/{id}` | ADMIN | version/action/reason/relatedChangeId审核反馈 |
| GET `/api/me/outcomes` | RESEARCHER | 本人已确认成果，最多 500 项 |
| POST `/api/me/outcomes/{id}/annotation` | 本人 RESEARCHER | 保存本人有效确认关系下的标签、说明及展示顺序 |
| GET/POST `/api/admin/imports` | ADMIN | 最近 100 批 / 受控结构化导入 |
| GET `/api/admin/audit` | ADMIN | 最近 200 条操作记录 |
| POST `/api/admin/institutions` | ADMIN | 显式登记独立机构 id、name |
| POST `/api/admin/scholars` | ADMIN | 显式登记 id、name、institutionId、bio、simulated |

公共 reference 是词表，不代表每个数据集都存在对应成果；目录与统计明确用 `dataset=real|demo` 分开，默认 real。当前每个机构/学者列表有数量上限，完整后台分页管理后续实现。

## 检索与版本

`GET /api/works` 与 `GET /api/statistics` 支持预设论文主题，例如 `?topic=software-testing`。主题匹配论文题名中的中英文相关术语，可叠加关键词、年份和其他筛选条件。主题只查询论文，未登记主题返回 400。检索、分页与统计共享同一主题和目录版本。

配置百度翻译或 Ollama 后，目录响应带 `searchAgentEnabled: true`。仅百度翻译返回 `baiduTranslation`，其中 `defaultLanguages` 为服务器指定的默认语种代码，`canTranslate` 表示本次关键词可以翻译。目录 GET 本身不请求翻译。

`POST /api/works/expansions` 接收 160 字以内的单行 `q`，返回至多四组可用词。请求示例为 `{"q":"固态电池","languages":["jp","de"]}`。省略 `languages` 时使用服务器默认值。指定时限 1 至 4 个不同的[百度目标语种代码](https://ai.baidu.com/ai-doc/MT/4kqryjku9#语种列表)，不接受 `auto`。翻译缓存按关键词与有序语种列表隔离，保留 15 分钟。

网页版默认在用户提交普通关键词检索且第一页确认总数为零时自动扩展一次，用户可关闭。没有自选语种且站内词表有对应译词时，优先使用词表，其余可翻译的请求调用百度翻译。布尔条件、已有扩展、标识符、清除扩展、翻页和历史导航不会自动请求。客户端带原 `q` 和重复的 `variant` 参数调用检索或统计，例如 `q=固态电池&variant=solid%20state%20battery&variant=твердотельная%20батарея`。每组词独立匹配，结果在现有目录版本和过滤条件下合并去重。扩展命中返回 `expandedMatchQuery`。同一组 `variant` 随分页和统计传递。

PostgreSQL 下按相关度检索时，`quick=true` 支持原词和至多 4 组扩展词。每组最多取 384 个候选，合并去重后按加权词频排序，原词命中优先。仅命中扩展词时显示得分最高的译词，同分取较早的一组。快速页返回 `quickSearch=true` 和 `hasMore`，不含 `total`，排序和覆盖范围可能与完整检索不同。第一页候选不足以确认还有下一页时自动回退到完整检索。点击「查看全部结果和准确总数」会保留检索条件和目录版本，去掉 `quick`，从第一页重新计算完整结果。

`booleanQuery` 与原词和扩展词的合并结果求交。带 `variant` 的请求直接使用关键词检索，因此即使同时设置 `preferExact=true`，也会展示扩展结果。外部论文检索通过 `POST /api/papers/external-search` 接收研究问题和用户选定的扩展词。

```text
GET /api/works?dataset=demo&type=PAPER&q=并发&from=2020&to=2026&scholar=S1&institution=I1&page=0&size=20&sort=year
GET /api/works/{id}?revision=1
```

条件包括 q（最多 500 字）、type、scholar、institution、field、from/to、sort=`relevance|year|citations|title`、page、size（1–50）、revision。默认 relevance：精确规范标识命中优先，其后按加权 TF 的 BM25 变体排序；拉丁词、中文二元组与独立单字按 AND 求交。空查询按最近内容版本排序。跨维度 AND；指定 scholar 时 institution 必须属于同一个人的贡献记录。排序最终以成果 ID 打破并列，未知年份/引用置后。排序公式、词规则、权重和局限见 [构件设计](design/component-design.md)。

不传 revision 时读取当前公开版本，后续分页/详情/统计继续携带该版本。成果、贡献、机构、领域和检索倒排按不可变内容修订及 `[revision, valid_to)` 有效区间查询；来源证据同时按接受状态与发布版本过滤。现阶段旧版本不回收，非法/未来版本返回 410。增量更新同一成果不会改变旧版详情、旧版排序和统计。

## 审核

新建：`{kind,targetId,evidence,contributionRole}`，kind 为 IDENTITY / PORTAL / OUTCOME / REVOKE；贡献角色分别为 AUTHOR / INVENTOR / PI / AWARDEE。身份证明/门户申请的 contributionRole 为空字符串。IDENTITY 的 targetId 必须是本人账号 ID。其他申请要求已认证 RESEARCHER，成果申请还需已绑定门户。

动作：`{version,action,reason,evidence}`；version 是上次读取的整数版本，reason 必须存在（提交/撤回可以为空，终审必须非空）。

- 本人 SUBMIT：DRAFT → PENDING_REVIEW。门户保留 PENDING_VERIFICATION → VERIFYING → PENDING_REVIEW 的每一步审计；本地结构检查在同一事务完成，外部身份证明仍须人工核验。
- 本人补充 SUBMIT：NEED_MORE_INFO 提供非空 evidence；材料版本递增，门户重新经过验证状态。
- ADMIN TAKE：PENDING_REVIEW → UNDER_REVIEW，领取 10 分钟审核占用。
- 占用者 APPROVE / REJECT / NEED_MORE_INFO：必须有当前版本、有效占用和理由。
- 占用者 RELEASE：主动释放；超时后其他审核员可 TAKE，原占用者不能终审。**首版超时释放采用重新领取时惰性恢复，不是定时自动迁移。**
- 本人 WITHDRAW：任一非终态撤回。终态不可覆盖，再申请创建新 ID；同类在审申请返回本人原记录。

申请行锁 + version 条件更新防止过期写入；审批时再次锁定申请人账号并核对绑定，数据库约束保证门户两端唯一、每人每成果唯一。批准授权、状态、审计同事务；门户授权不改变 RESEARCHER 角色，也不确认任何源贡献。管理材料仅本人和管理员可见，未引入私人笔记权限。

## 机构注册申请

新建机构使用专用入口，提交`{name,englishName,country,website,emailDomain,rorId,reason}`。名称、国家/地区、官网、理由必填；可选文本传空字符串。名称及英文名最多200字符，国家/地区100，官网2048，邮箱域名253，ROR输入80，理由8000。官网只接受无登录凭据的HTTP/HTTPS地址；邮箱域名不接受邮箱地址。ROR可用短ID或ror.org地址，规范化后检查格式及校验位，不进行远端身份认证。

返回`kind=INSTITUTION`的DRAFT申请；之后沿用`/claims/{id}/actions`提交、领取、待补充、重提、批准、驳回及撤回。通用`POST /claims`不接受INSTITUTION草稿，避免缺少机构字段。申请详情的`institution`包含完整资料及批准后的`approvedInstitutionId`，仅申请人和管理员可读取。普通用户和科研人员可申请，管理员使用审核入口。

修改请求为`{version,details:{上述七个字段}}`。仅本人且DRAFT/NEED_MORE_INFO状态可改，成功递增申请和材料版本，记录审计。名称变更同步更新本人的活动申请键；同名活动申请返回409。修改后仍须显式SUBMIT。

创建、编辑及提交检查已注册机构的规范名称/英文名、官网/邮箱域名和ROR；批准前持有数据库登记锁，再次查重，将机构、扩展资料、申请状态与审计在同一事务写入。两份竞争申请只能批准一份，另一份保留原审核状态并返回409。名称按NFKC、大小写及空白规范化，域名规范化www前缀和大小写；这是强匹配复核，不是自动同名消歧。旧机构只有名称时仅具备名称匹配依据。

未通过的机构不进入`/reference`。批准后成为认证机构词表项，申请人角色仍保持原值，后续身份材料照常人工审核。管理员直接新增机构也执行名称查重并审计；机构编辑、禁用、合并属于后续工作。

## 新建门户与申请材料历史（V10）

门户草稿提交`{name,institutionId,bio,sourceUrl,orcid,simulated,evidence}`，姓名、已注册机构、有效HTTP/HTTPS来源和依据必填；ORCID可空，填写时校验。返回kind=PORTAL_NEW的私有DRAFT。编辑请求为`{version,details:{上述字段}}`，只有本人且DRAFT/NEED_MORE_INFO可修改。提交、领取、补充、撤回沿用claims动作，ROLE必须仍为RESEARCHER且没有已有门户。

管理员APPROVE额外传`resolution`：`CREATE`明确新建，或`LINK:学者ID`明确关联。缺失选择返回400；关联的机构及数据集不符、门户已有管理人、重复ORCID新建返回409。姓名相同不会自动归并或授予权限；详情portal.candidates展示同机构同名或相同ORCID候选。新建与绑定、申请状态和审计同事务，角色不升级，来源成果不批量确认为本人贡献。

`GET /claims/{id}`新增materials（按materialVersion保存证据和结构化资料快照）、events（申请版本、操作者、前后状态、原因、时间）、predecessorId和relatedApplications。终态申请重新申请用新ID关联前次驳回/撤回记录。材料和历史仍仅本人/管理员可读；桌面提供“材料与申请历史”及前次申请导航。V10以前只保存迁移时仍存在的材料版本和状态，不能重建此前已被覆盖的原文；旧审计继续保留。

## 非论文补录（V11）

新建请求`{work:WorkInput,evidence}`，编辑为`{version,details:{work,evidence}}`。WorkInput沿用受控导入的类型结构，但只接受PATENT、PROJECT、AWARD，拒绝论文、引用/OA字段、rawPayload和sourceUpdatedAt。私有证据最多8000字；来源、人员、机构和类型字段分别验证，不将申请人/提名者写成人员贡献。

- 专利：申请号及application_number、司法辖区、grantEvidence、发明人和applicants必填；授权日期可未知。申请日期与当前权利状态分别保存；声称已核验权利状态时须有核验日期。
- 项目：资助年度YYYY、资助机构、负责人及依托单位；identifierType明确区分approval_number/scientific_department_number/source_number，编号文本保留前导零。计划开始日不得晚于结束日。
- 获奖：奖励年度YYYY、奖励体系、award_project_number/source_number；个人完成人与完成单位、提名者分开。单位获奖可无个人，但须有正式公布的完成单位及已识别机构关系。

三个类型的details只接受各自适用的文本/列表字段。名称/编号/来源和资料编辑均纳入版本快照。提交后进入统一审核中心，批准使用同库发布事务创建成果、来源、修订和倒排；索引失败回滚申请状态与全部公开写入，可按原版本重试。批准不自动确认本人贡献，需后续独立认领。

申请详情的supplement含work、possibleDuplicates、approvedWorkId及publishedRevision。创建、编辑、提交及批准前检查已收录的规范标识与来源键；不同大小写/空白的同一强标识也拒绝。来源编号等弱标识按类型/年度/体系/名称列疑似重复，管理员需核对后驳回重复，或在APPROVE传resolution=DISTINCT明确确认独立成果。DISTINCT不能绕过强标识重复。发布后可用approvedWorkId进入公开目录。

## 本人成果附加信息（V8）

`GET /api/me/outcomes`增加bindingId、personalTags、personalNote、displayOrder和annotationVersion，按displayOrder升序、年份降序、成果ID稳定排序。旧记录通过V8迁移获得空标签/说明、默认排序0和版本0。

保存请求为`{bindingId,version,tags,note,displayOrder}`。tags最多500字符，note最多4000字符，允许空字符串清除内容；displayOrder为0–100000整数，较小值在前。这些信息仅本人可见，服务端只更新有效outcome_binding下的附加字段。

缺少有效本人关联返回404，非科研人员返回403。关联编号或版本过期返回409，包括撤销后重新认领的旧表单。批准撤销会删除关联及其附加信息，新认领产生新的关联编号。更新写入审计，公共成果元数据、公开目录版本和其他贡献者信息保持各自的数据边界。

## 导入

使用 [四类型 JSON 样例](../scripts/samples/import-demo.json)。每批 ≤200 条、HTTP body ≤2 MiB，requestKey 为幂等键。同一 requestKey+相同内容返回原任务，不同内容返回 409。出版 DOI 去前缀并规范小写；授权专利按司法辖区+申请号，项目仅有可信批准号时按资助机构+批准号，获奖按体系+年度+项目编号归并；其他记录按来源稳定键保存，不按同名/近似题名自动合并。真实与模拟具有不同规范键。

每批在发布行锁下原子提交成果、贡献、来源原文/校验和、来源观测、内容修订、倒排、任务、审计和发布版本；批次失败全部回滚。相同来源键和原文/规范哈希只记录观测；同主来源的较新元数据更新稳定成果 ID。跨源差异、过期数据、人工锁定及相同原文的规则重处理进入质量冲突记录，保留原文，禁止静默覆盖。JSON 导入是高级兼容入口；主要数据入口为下述服务器采集任务。导入记录 SUCCESS 仅表示一批结构化数据原子发布成功，不等于整个采集窗口完成。

来源 URL 仅保留和显示，API 不抓取用户输入 URL。人物/机构 ID 必须事先显式登记；缺少人物证据可只留贡献姓名，不按姓名创建或合并学者。时间保留实际精度，缺失为 null；单位奖可没有个人贡献者。

## 错误与容量

统一 `{code,message}`：400 非法输入，401 未登录/过期，403 越权，404 不存在，409 版本/唯一关系冲突，410 无此版本，413 超大批次，422 图计算范围超限，429 有界并发超限，503 查询/锁等待超时，500 其他服务错误。正常空集合为 200 + total=0。写请求超时可能已经提交，客户端提示先刷新，禁止盲目重复写入。

默认 Hikari 8 连接、查询超时 4 秒、连接等待 2 秒、入口并发上限 96；搜索缓存 256 个键、统计 64 个键、图 16 个键，均有过期。缓存只存公开数据且含版本键。共著计算仅论文来源关系，最多 2,000 节点 / 10,000 边 / 6 跳，每边展示 20 篇证据并标注截断；超限提示缩小范围，不假装返回完整网络。

管理端口：`8081/actuator/health/liveness`、`/readiness`、`/prometheus`。默认绑定回环；容器内开放但不通过 Ingress 发布。


## 服务器采集任务与质量查看（v0.5）

以下接口全部要求 ADMIN；列表和详情返回的数据库字段以 camelCase 命名。当前可用来源为 `crossref` 和 `openalex`（论文）和 `cnipa-patents`、`nsfc-projects`、`most-awards` 三个固定公告适配器。`lynu-patents` 只保留历史解释，已弃用。管理员选择范围或已登记批次，不输入任意抓取 URL；固定批次与字段边界见 [来源说明](design/sources-v0.5.md)，当前实测范围与未完成项见 [v0.5 验证记录](verification/server-v0.5.md)。

| 方法与路径 | 说明 |
| --- | --- |
| GET `/api/admin/crawl/sources` | 来源状态、配置版本、scopeKind/outcomeType、固定 batches、supportsIncremental/supportsSchedule、available/deprecated/deprecationReason、联系邮箱是否已配置 |
| POST `/api/admin/crawl/sources/{id}/settings` | 带配置 version 的更新；停用来源请求其活动任务停止 |
| GET `/api/admin/crawl/checkpoints` | 各来源/范围最近完整扫描的截止日 |
| GET `/api/admin/crawl/tasks?page=0&size=20` | 分页任务 `{items,total,page,size}`，size 1–100 |
| POST `/api/admin/crawl/tasks` | 创建 PENDING、不立即执行的任务 |
| GET `/api/admin/crawl/tasks/{id}` | 任务字段、状态日志 logs、已提交页面 pages |
| GET `/api/admin/crawl/tasks/{id}/pages/{page}` | 指定页原始证据、校验和、排除原因、发布版本；公告解引用整份冻结文档并附切片信息 |
| POST `/api/admin/crawl/tasks/{id}/actions` | `{version,action:"START|STOP|RETRY"}` |
| GET `/api/admin/quality?page=0&size=20` | 只读质量队列、未分类/未匹配机构/失败采集等计数 |

示例仅创建一条 DOI 任务；再以返回的 id、version 调用 START 才会联网：

```json
{"sourceId":"crossref","doi":"10.1038/nphys1170","mode":"BOUNDED","maxRecords":1,"pageSize":1,"maxPages":1}
```

范围任务示例：

```json
{"sourceId":"crossref","issn":"1476-4687","query":"quantum","fromDate":"2026-11-01","untilDate":"2026-11-02","fromPublicationYear":2020,"toPublicationYear":2026,"mode":"BOUNDED","maxRecords":40,"pageSize":20,"maxPages":2}
```

- OpenAlex 使用 `sourceId=openalex`、`mode=BOUNDED`、关键词 `query` 和可选出版年。固定页大小，条数预算为页大小的正整数倍。配置状态通过 `apiKeyConfigured` 返回。[实际请求与字段规则](verification/openalex-2026-12-04.md)
- 论文历史补采使用 `mode=BACKFILL`，`fromDate` 和 `untilDate` 为来源的出版日期，包含首尾两天。每个窗口最多 31 天。Crossref 按期刊 ISSN 查询，OpenAlex 按搜索范围查询。只有 `SUCCESS/SOURCE_EXHAUSTED` 表示该窗口扫描完毕。任务记录列出收到、新增、更新、未变、排除与冲突的条数；每日增量采集继续使用自己的断点。
- Crossref 的 DOI 与 ISSN/关键词互斥。非 DOI 请求须至少给出 ISSN 或关键词，固定索引时间窗口为 1–31 天，不能晚于当前 UTC 日期。出版年可选，索引日期与出版日期含义不同。
- pageSize、maxPages 均 1–100；maxRecords 为来源返回的原始记录总预算（1–10,000），包含重复、更新和排除记录，**不承诺等量新增**。返回分别统计 received、inserted、updated、unchanged、excluded、conflicts。
- BOUNDED 达预算可以 SUCCESS/LIMIT_REACHED，但从不推进完整同步水位。INCREMENTAL 仅在窗口扫尽时 SUCCESS 并推进水位；预算先耗尽则 FAILED/LIMIT_REACHED，已提交页仍可查，可创建 parentTaskId 关联的新任务扩大预算。DOI 定向任务不推进水位。
- 单页原始响应、增量入库、公开版本、已提交游标在同一事务提交。游标过期允许从窗口起点重扫并依赖幂等去重；预算不会重置。失败不跳过未扫描页。
- 六状态为 PENDING/RUNNING/SUCCESS/FAILED/RETRYING/STOPPED。STOP 在运行中先置 stopRequested，在提交边界确认，终态不可重新 START；重试受次数限制，终态重跑创建关联新任务。
- 所有变更使用 version；过期提交返回 409。多实例通过来源数据库租约、任务 attempt/token 和源级 nextRequestAt 协调；网络等待不持有数据库事务。
- Crossref 和 OpenAlex 各有一份独立计划，默认关闭。管理员通过各自来源的 settings 接口保存配置。两者共用 `version`、`enabled`、`minIntervalMs`（1,000–60,000）、`scheduleEnabled`、`scheduleEveryMinutes`（60–10,080）、`schedulePageSize` 和 `scheduleMaxPages`。来源对象中的 `nextScheduleAt` 为下次检查的 Unix 毫秒时间戳。
- Crossref 启用时填写 `scheduleIssn` 和 `scheduleLookbackDays`（1–31），按上次完成的索引窗口增量采集至 UTC 昨日。OpenAlex 启用时须已配置服务器 API key，填写 `scheduleQuery`（1–200 字的单行关键词）。每次按出版日期从新到旧采集，在页数与条数预算内发布并去重；当两次检查之间的新记录多于预算时，超出的记录可能未被收录。公告来源继续按登记批次手动发起。
- 尊重 robots、Retry-After、HTTP 缓存约束、来源速率/并发头。401/403、挑战页和非法响应可见失败；访问拒绝、robots 拒绝或验证挑战会在有效租约且配置版本仍匹配时暂停定时计划、递增配置版本，等待人工复核。429 只退避；不自动绕过认证或验证码。
- 质量队列当前只读，不能在此界面批准冲突、合并学者或机构。Crossref ORCID 仅作为学术人物标识，不赋予用户身份或门户权限。

统计 `/api/statistics` 在原类型/年份/机构计数外增加热点 `hotspots`、分母 `hotspotDenominator`、逐年 `hotspotTrend`/`hotspotBuckets`、规则 `hotspotRule` 和覆盖率 `coverage`。热点频次按每篇成果去重，只使用题名/摘要；未知年份单独成桶，不推测未来趋势。完整算法和 ER 见 [构件设计](design/component-design.md)、[数据库设计](design/database-er.md)。

## 固定公告批次 API

来源对象增加 sourceName、outcomeType、scopeKind、endpoint、batches、supportsIncremental、supportsSchedule。batches 每项包含 id、label、year、url、contentType；year 表示注册批次年度，不保证等于每条成果业务年（CNIPA 专利授权年份仍未知）。客户端应按能力切换参数，不能把公告视为 Crossref 期刊窗口。

| sourceId | 已登记 batchId | 状态 |
| --- | --- | --- |
| cnipa-patents | cnipa-25-gold-2025 | 可用 |
| nsfc-projects | nsfc-life-key-2019 | 可用 |
| most-awards | most-natural-science-2023、most-natural-science-2020 | 可用，按所选批次核对公告年度 |
| lynu-patents | lynu-grants-2025 | 已弃用，仅解释历史任务 |

来源状态新增 `available`、`deprecated`、`deprecationReason`。`available=false` 是应用弃用策略，与管理员临时配置的 `enabled=false` 不同，不能用来源设置重新启用。创建 LYNU 任务、修改其设置、START 或 RETRY 返回409；历史任务、原始页和已发布成果继续可读。内部执行/迁移终止原因是 `SOURCE_DEPRECATED`，不是新增HTTP状态码。客户端隐藏弃用来源的新建/设置入口，历史页显示弃用说明并禁止重启。

~~~json
{"sourceId":"nsfc-projects","batchId":"nsfc-life-key-2019","mode":"BOUNDED","maxRecords":10,"pageSize":5,"maxPages":2}
~~~

公告任务只接受 BOUNDED；不得附加 DOI、ISSN、query、fromDate/untilDate、fromPublicationYear/toPublicationYear。Crossref 不能带 batchId。未知或不属于该来源的批次返回400，管理员不能用这些字段指定任意地址。创建后仍需 START；所有动作继续带 version，角色继续仅ADMIN。

预算限制的是本任务处理的原始行数，包含排除/未变/冲突，不是新增数或HTTP下载大小。pageSize为事务切片大小；服务读取整份注册文档后从固定顺序取预算内行。LIMIT_REACHED可作为BOUNDED成功原因，但公告任务不写完整同步水位，也不支持定时。重跑可通过parentTaskId关联已结束的同源任务。

GET `/api/admin/crawl/tasks/{id}/pages/{page}`：

- Crossref：rawJson 为原 JSON 文本，contentType=application/json、bodyEncoding=utf-8。
- 公告：rawJson 为整份冻结正文；HTML使用utf-8文本，PDF使用base64原字节。新增sliceMetadata保存本页documentTaskId/batchId/offset/count/documentChecksum；contentType/bodyEncoding用于选择显示/解码方式，byteChecksum/recordCount/parserVersion/fetchedAt说明原始字节、整份文件行数、冻结解析器版本与抓取时刻。
- responseChecksum按原始page.raw()计算；公告时为整份冻结正文文本，与sliceMetadata.documentChecksum一致，而不是切片定位字符串的哈希。PDF的Base64文本哈希与原始字节byteChecksum不同。
- 原文受ADMIN权限保护，不允许客户端执行原HTML脚本。任务冻结parser_version；恢复解析器版本、登记URL或行数变化时返回可见DOCUMENT_CHANGED失败，须新建任务，旧快照不变。

首批冻结文档、成果及修订/倒排、页记录与断点同事务提交。后续页从已冻结文档恢复，不混用源站后来的版本。来源发布日期独立于fetchedAt，也不等同记录修订时间；本轮公告解析器sourceUpdatedAt为null，无可信更晚源时间的内容变化进入质量复核，不依据抓取时间覆盖主值。

NSFC固定来源使用主机限定的PKIX信任配置，详见 [TLS说明](../backend/src/main/resources/tls/README.md)。TLS_VALIDATION_FAILED是不可自动/手动重试的来源失败；管理员应复核证书/运行时配置后创建新任务，不能用RETRY跳过验证。配置不修改全局信任库，源站主机名与标准证书校验继续生效。

## 补采申请（V12）

创建`{scope,evidence}`，scope含kind=PAPER/ISSUE/JOURNAL/CONFERENCE、doi、issn、paperTitle、containerTitle、year（可空）、volume、issue、sourceUrl、publisher、maxRecords（默认1000，1–10000）。可选文本传空字符串；单篇标题必填，无DOI须按标题核对；期刊/会议需ISSN或容器；期次必须单年度+卷+期。编辑为`{version,details:{scope,evidence}}`，仅本人草稿/待补充可改。

SUBMIT会先做无锁外部预检查，再在版本/状态校验下提交；预检查可显式POST `/index-applications/{id}/precheck`。返回FOUND、AMBIGUOUS、NO_DATA、NO_MATCH_IN_PREVIEW或UNAVAILABLE，预览不等于完整扫描/审核或公开收录。预检查6秒超时，错误不阻止人工核验；默认生产开启，可用CRAWL_PRECHECK_ENABLED关闭，CI关闭外网检查。

管理员APPROVE自动建并启动有界定向任务；NO_DATA为有依据的终态人工结论，可重新申请。与审核版本独立的processingVersion用于`/index-applications/{id}/actions`：`{version,action,reason,workId,maxRecords}`，action=STOP/RETRY/SELECT_RESULT。RETRY对已结束任务建立同范围关联任务并接续游标；最多3次人工接续。SELECT_RESULT仅用于无DOI单篇、结束后的实际公开候选，必须说明依据。通用crawl动作不允许绕过关联申请控制。

详情返回claimState/claimVersion、scope、precheck、processingState、processingVersion、tasks摘要、resultCount及前50条results。完整结果GET `/results?page=0&size=20`，size1–100；两接口均仅本人或管理员。执行状态明确区分WAITING/RUNNING/RETRYING/COMPLETED/NO_DATA/FAILED/STOPPED/PARTIAL/REVIEW_REQUIRED/NEEDS_SELECTION，不将APPROVED等同收录成功。预算耗尽、来源错误和冲突不标全部完成。未确认多候选保持待核对。

DOI/来源键最大300字符，公开检索关键词上限相应提高为500字符以便精确查找长DOI；词项预算仍受40个限制。详细范围及证据见[补采验证](verification/index-requests-2026-12-02.md)。

## 纠错与冲突治理（V13）

纠错请求`{workId,baseRevision,proposal:WorkInput,evidenceUrl,evidence}`，编辑`{version,details:{上述字段}}`。申请人仅科研角色且只能修改本人草稿/待补充；不能更换目标或真实/模拟标志和类型。基于当前成果修订提交，过期必须核对最新资料并补充，不能覆盖已有新修订。状态仍沿用claims。

管理员直接修订`{baseRevision,work:WorkInput,reason,evidenceUrl,locked}`；变更类型与已确认角色冲突、新强标识占用、资料无效、旧版本均拒绝。审核/直接修订沿用原始来源身份及源更新时间，另存治理来源及完整前后快照；公共发布与索引/关系/目录指针同事务。批准纠错默认锁定，私有申请证据不写入公开来源。

冲突详情返回current/candidate、currentRevision/observedWorkRevision、source、locked等。裁决`{version,baseRevision,action:ADOPT/KEEP/REJECT,reason,locked}`；已处理或版本过期409。提案基于旧成果时拒绝ADOPT，强标识冲突须先走明确修订/归并治理。KEEP/REJECT不改公开内容修订；锁定/解除和裁决均审计。

## 公众反馈（V14）

创建`{targetKind:WORK/PORTAL,targetId,issueType:METADATA/IDENTITY/DUPLICATE/BROKEN_LINK/OTHER,description,evidenceUrl,challengeId,answer}`。描述最多4000、证据URL2048字符；匿名challengeId/answer必需，登录账号可免算术校验。每客户端每分钟最多5条提交、10次挑战；挑战一次性且5分钟有效。返回id/receipt/state；receipt仅本次返回，数据库只存哈希。

本人/管理员GET详情，匿名用POST status携带receipt；凭据或账号对象授权失败403。反馈列表不包含凭据、客户端哈希。材料和处理历史私有。管理员先TAKE（10分钟），再RESOLVE/REJECT/NEED_MORE_INFO/RELEASE；携带最新version，终态不可覆盖。处理意见必填；relatedChangeId可关联目标成果的真实治理修订，不会因受理自动修改公开字段。待补充时本人或凭据持有人提交version/description/evidenceUrl，匿名再带receipt，返回PENDING并保留原材料。

## 公开个人与本人统计

GET `/api/scholars/{id}/portal?section=confirmed&page=0&size=20&revision=版本`，无需登录。section只接受confirmed/candidates，分页沿用目录限制；人物ID不存在404、非法参数400、不可用版本410。返回scholar、works（items/total/page/size/revision）、statistics（仅有效确认集合）、candidateTotal、confirmationAsOf及notes。候选为来源署名排除有效确认；确认要求当前科研身份、同账号门户和成果关联均有效。目录使用所选历史版本，确认关系始终当前，不恢复已撤销的授权。私有申请、标签和说明不进入公开结果。

GET `/api/me/statistics?dataset=real|demo`，仅登录USER/RESEARCHER，访客401、ADMIN403。响应outcomes为本人有效确认集合的类型/年度/引用/OA等聚合；applications为本人kind/state/count、applicationTotal总数，feedback为本人state/count。成果按dataset分开，申请/反馈涵盖本人全部记录；作用域由会话固定，查询参数中的其他用户ID不能扩大权限。无确认时统计为零，未知引用不按零处理。

## 成果生命周期（V15）

V17重复成果归并接口、旧ID/标识解析和本人归档见[归并契约](design/work-merges.md)。公共目录分页上限现为100，桌面支持10/20/50/100，偏移深度仍限制10,000。WorkInput的contributors/institutionIds/fields最多200项以容纳归并关系，Crossref采集作者截取预算仍保留其来源规则。

关联授权纠正新增V16接口，详见[绑定版本、动作与私人归档契约](design/authorization-governance.md)。仅管理员可解除当前门户或单项确认；个人说明仅本人可从归档接口读取。

GET `/api/admin/lifecycle?q=&state=&page=0&size=20`，管理员按标题/ID与ACTIVE/RETRACTED/DELETED筛选，每页1–100、深度10,000。GET `/api/admin/works/{id}/lifecycle`查看完整变更和依据。POST同路径接收`{requestKey,baseRevision,action,reason,evidenceUrl}`，action为DELETE/RESTORE/RETRACT/REINSTATE；同键相同请求幂等，状态或基准冲突409，权限403。

软删除最新公开详情返回410 WORK_REMOVED，旧revision仍可读。公开works/statistics支持excludeRetracted=true；默认包含标记的撤稿记录，排除软删除。GET `/api/me/outcomes/inactive`仅本人USER/RESEARCHER可读取已删除或门户失效关联的私有说明，不能指定其他账号。软删除保留个人关系和说明，恢复回到删除前状态。历史补采结果全部下线时processingState为RESULT_UNAVAILABLE，保留执行历史。

## 论文访问及参考文献

GET `/api/papers/resolve?doi=DOI或doi.org链接&dataset=real|demo&revision=可选版本`，公共接口。返回规范doi、publisherUrl、同数据集同目录版本的local（未收录为null）、revision及dataset；不请求外站。格式/长度/数据集错误400，不存在的目录版本410。

论文GET works/{id}响应增加paperAccess：publisherUrl、OA状态/来源/核验/页面/PDF、references及每条local/publisherUrl、referenceTotal、referencesState（UNKNOWN/KNOWN_EMPTY/AVAILABLE/PARTIAL）、citationCheckedAt/oaCheckedAt/referencesCheckedAt及notes。所有时间为已接受匹配元数据的最近入库观测，不等于实时核查；没有证据则null。结构化输入和限制见[论文访问设计](design/paper-access.md)。参考内链固定同版，不按题名模糊匹配，私有原始响应不公开。

## 完整共著网络（E05）

GET /api/graph与/api/graph/path复用公开检索的完整筛选条件，固定dataset/revision，返回完整节点/边和口径指标；路径start/end为独立人物。无六跳截止，等长路径稳定选择并提示；2000节点或10000边超限返回422 GRAPH_LIMIT而非无路径。GET /api/graph/evidence接收source/target及同版完整条件，page从0开始、size为1–100；返回total/items，可分页查看全部共同论文并打开同版详情。规则见[设计](design/coauthor-network.md)。
