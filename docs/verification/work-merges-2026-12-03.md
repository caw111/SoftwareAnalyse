# 归并与分页整合验收

V17及E02实现范围见[归并设计](../design/work-merges.md)和[分页恢复](../design/search-pagination-recovery.md)。本机完整169项已通过，失败/错误/跳过均0；WPF Release零警告/零错误。

十项归并专项覆盖：原始证据及关系保留、80名未知贡献者不按姓名丢弃且仍可编辑、两位贡献者和同人双确认两份4000字符说明、来源复采及旧DOI检索、链式逐版本旧ID、DOI解析/参考内链、类型/范围/删除/旧版本拒绝、索引失败全回滚/幂等重试、竞争目标、HTTP越权及本人归档隔离。分页专项以123条资料验证四种页尺寸、固定版本、无重叠遗漏和非法参数。

新增两项原生门禁：merge-native-compare-redirect-recollect-and-private-archives、search-native-page-sizes-return-failure-and-login-cancel。已修正上一轮授权流程切页后等待布局的脚本问题。远端H2/PG、22项原生及PNG尚待完整复验，不能将本机169项当作全部业务最终通过。

用户已要求本批自动PR到main，服务器条件已只读核对：生产main分支策略、部署开关与必要变量/secret存在，工作树新CA与目标匹配。只有main推送在全部门禁成功后才发布/部署；PR和Group2本身不部署。尚未把配置就绪计为已上线，需跟踪后续main实际运行。

[PR #3](https://github.com/caw111/SoftwareAnalyse/pull/3)首轮[run 47074199841](https://github.com/caw111/SoftwareAnalyse/actions/runs/47074199841)完整通过：H2/PG各169项、原生22项和完整包解包连通。已下载并复核归并双方资料、两份私人说明及分页/取消登录PNG。该轮只跳过PR不应执行的发布/部署。复查另发现从未检索的账号首次退出后访客目录空白，已修正并新增第23项原生检查；最新提交待重新核验。

最终发布候选[run 47077965924](https://github.com/caw111/SoftwareAnalyse/actions/runs/47077965924)已完整成功，对应PR head 0f68c4c、源Group2 292ae71：H2和PG各169项全通过，23项具名原生全通过，完整包解包连通通过。已核对归并/私人说明/分页/取消登录以及新首次退出PNG；退出用例从访客无权访问的本人管理页开始，符合自动返回公共目录的实际前提。PR保持可合并，发布/部署按PR条件跳过，main实际部署尚待合入触发。
