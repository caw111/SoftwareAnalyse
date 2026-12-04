# E03 人物机构管理验收

设计见[人物机构治理](../design/institution-directory.md)。本批完成机构公开分页、原ID资料与规范去向、编辑、启停、带证据的重复登记归并、来源别名、人物机构/两类领域筛选及固定版分页。V20/V21保留来源、授权与旧库基线边界。

## 最终功能验证

[PR #4运行47276572560](https://github.com/caw111/SoftwareAnalyse/actions/runs/47276572560)全部成功，head为210539317676432eb29c539f5f39ec73851dd01b，对应Group2源码3f79368；CI合成合并SHA为b0edf60cfab52185c341202157f4dba91827c6a1。已下载核对JUnit：H2/PostgreSQL各295项，失败/错误/跳过均0，含18项机构专项。两份79组固定模拟查询的状态、结果集合及指定排序逐项符合预期，明确humanRelevanceAssessment=false，不代表人工相关度或质量抽样。

专项覆盖105机构分页、名称/域名候选与显式独立登记、当前/历史ROR冲突与空ROR中转、旧目录名称和统计、链式归并、同成果规范机构计数、原贡献/多署名映射/来源/门户/确认关系保留、停用新关系拦截及审批重查、已识别同名人替换拦截、竞争版本和失败回滚；同时验证人物创建发布版、登记领域与成果主题分开、已确认姓名别名不公开私有理由。

原生JSON为ok=true，27项具名检查、112张PNG。institution-native-governance-history-and-scholar-fields实际操作登记/编辑/取消、停用/恢复、双边预览并明确归并、旧ID查询、领域来源登记，以及机构/人物分页和两范围筛选。关键PNG已复核；首轮截图发现的长人物ID裁切已改为自适应行高与标题换行，最终截图和原生行内容高度断言通过。详情可滚动到底部查看来源和成果按钮，截图分别保留顶部与底部。

本机完整H2、JAR构建及WPF Release通过，WPF零警告、零错误；本机未启动原生EXE，真实原生和解压连通证据来自GitHub Windows作业。

[最终完整Windows运行包](https://github.com/caw111/SoftwareAnalyse/actions/runs/47276572560/artifacts/15814012965)已下载，外层/内层CRC和SHA-256核对通过，内层227项，SHA-256为4cd7eca52b164cef03cc5aa3aab28701210b3d82a46251b4e71b56cfa0ba251c。解压后的EXE/API/打包Java连通ok=true，地址127.0.0.1:18082。原生、JUnit、PNG和包证据在忽略目录artifacts/verification/institution-directory-final，不提交合成私人材料或凭据。

## 集成与上线状态

首轮[PR #3运行47273782852](https://github.com/caw111/SoftwareAnalyse/actions/runs/47273782852)也全部成功，源8444cae、head9811776、合成SHA bde0e2ae07d427c6ced46375eb18549562289a29；其295项H2/PG、27项原生/111张截图与包校验保留在institution-directory-pr。首轮包SHA-256为745dd73f514940f0bf427ab92c8d6c173f7d65a8959f840ec48ab014a66234cb。

用户已将PR #3实际合入main，合并提交5c587c3a65eb081a4d89fa6d15093e6741d1e134。[main运行47276062043](https://github.com/caw111/SoftwareAnalyse/actions/runs/47276062043)全部测试和镜像发布成功。部署作业144852792072在镜像下载期间约25分钟后取消；仅重试部署作业144864255018，因旧远端进程仍持有锁而以75退出。未取得最终公网API成功证据，也未通过删除锁文件绕过串行保护。受限CI账户不能执行运维shell，root免密SSH被拒绝；服务器进程核查和新版部署脚本安装仍需可用的管理员SSH访问。PR #4仅包含长ID显示修订、原生断言/截图及验收记录，尚待合并；PR运行本身不发布镜像或部署。

集成分支codex/core-business-main保留main课程归档，运行目录与Group2源逐字节一致；main←Group2比较页仍有历史分歧，实际以对应集成PR状态为准。最终证据补记在Group2及PR说明，保持已验证PR运行代码不变。

E03功能自动验收通过。完整目标仍有E05共著交互网络、E06经许可来源扩展、E08版本保留/恢复，以及最终数据规模、人工质量/相关度、覆盖率和性能门槛。
