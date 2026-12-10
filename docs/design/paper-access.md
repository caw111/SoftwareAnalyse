# 论文访问、参考文献及观测来源

对应C09、FR-PAPER-002～006。扩展现有WorkInput.details.paperAccess，沿用work/work_revision.details_json持久化和不可变修订，不另建重复的题录表。

## 结构和边界

paperAccess包含开放状态证据和参考文献清单。清单最多100条，每条可包含题名、引文以及 DOI 或 OpenAlex 编号。字段、长度和地址由 `ImportService.normalize` 统一校验。开放版本地址只有在论文状态为 `OPEN` 且有来源证据时才可登记。

参考DOI规范化并查重；无DOI保留来源引文，不按题名或姓名猜测对应论文。未知清单、来源已知空清单、可用清单和部分清单明确区分。referenceTotal保留来源报告数量，截断/去重/无效条目不会被宣称完整。

公开paperAccess响应增加DOI出版社地址、每条参考的local（同real/demo及所选catalog revision的规范DOI匹配）、referencesState，以及citationCheckedAt/oaCheckedAt/referencesCheckedAt。它们表示匹配当前值的已接受source_record/source_observation/import_task最近入库观测，不是外站实时连通或链接永久有效承诺。拒绝的来源提案不能改变当前值的观测来源；未知观测时间明确显示缺失。公共历史版本不链接之后才出现的参考论文。

## Crossref映射

Crossref参考元数据映射DOI、article-title和unstructured；缺完整引文时仅组合来源已有author/journal-title/year。保留原始响应，参考清单最多100条且规范JSON预算11,000字符，超限/无效/重复后的缺口通过referenceTotal和PARTIAL公开。整条details仍受16,000字符原限制。crossref-v2-references规则版本明确新映射；既有原始响应重解析若规范内容改变，沿用REPROCESS_REVIEW_REQUIRED进入人工复核，不静默覆盖旧接受元数据。

Crossref的全文/TDM链接与许可元数据并不保证可直接公开访问，所以不会据此自动设置OPEN或OA PDF。来源说明参考[Crossref元数据格式](https://github.com/CrossRef/rest-api-doc/blob/master/api_format.md)及[全文访问说明](https://www.crossref.org/documentation/retrieve-metadata/rest-api/text-and-data-mining-for-researchers/)。以后接入其他许可来源时仍需明确OA证据与来源。

## 桌面和验证

成果详情及门户/补采公开查看器共用访问展示；独立“解析 DOI”入口提供出版社和可用库内目标，未收录也可获得规范解析地址。参考窗口显示来源/观测时间/缺失与部分提示，可返回同版库内参考论文；引用方向不参与共著图。纠错/管理员修订表单允许逐项维护OA来源/地址和逐行参考文本，完整清单状态由操作者明确勾选。

PaperAccessTest覆盖来源/地址校验、公开HTTP解析、旧目录内链、real/demo隔离、拒绝来源、未知与空清单、解析预算及TDM不等于OA。原生桌面检查保存参考窗口、库内返回及DOI解析截图，点击外站的真实可用性不由合成URL验收替代。

## 网页精确检索与全文采集

网页版优先查完整题名、DOI 和成果编号。结果提示精确匹配，并提供关键词检索入口。详情按同一目录版本批量查询来源观测和参考文献。OpenAlex 采集从原响应保存引用方向和外部编号，新采集或更新成功后可在网页详情查看。已有 OpenAlex 题录只在后续采集收到引用清单时获得对应数据。

管理员在「来源采集」的「开放论文全文」输入库内论文 DOI 或 ID，选择 HTML 或 PDF。采集 worker 通过数据库租约领取任务，从登记为开放获取的论文识别 arXiv 版本。下载按 [arXiv 的 robots 规则](https://arxiv.org/robots.txt) 限速。勾选每天检查后，系统使用条件请求更新同一个文件。每个文件上限 8 MiB，最多登记 256 个文件。系统提取文件已有的题名、作者、出版日期或页数并供管理员核验。规范题录变更沿用既有治理流程。
