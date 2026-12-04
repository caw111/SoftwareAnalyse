# E03 人物机构管理验收

设计见[人物机构治理](../design/institution-directory.md)。本批包含机构公开分页、原ID资料与规范去向、资料修订、启停、重复登记双边归并、来源别名、学者机构/两类领域筛选及固定版分页。V20/V21保留历史来源和旧库基线边界。

本机最终完整H2回归295项通过，失败/错误/跳过均0，含18项InstitutionDirectoryIntegrationTest。JAR构建成功；WPF Release重新构建零警告、零错误。此前发现的未知机构映射状态码、不同已识别同名人复用停用关系、空ROR中转以及旧申请静默改选问题已修复。

机构专项覆盖105机构分页、名称/域名只作候选、ROR强冲突与历史别名、旧目录名称/统计、链式去向、同成果规范机构整计数、原贡献/多署名映射/来源/门户/确认关系保留、停用新引用拦截、审批重查、竞争版本和失败回滚；另验证人物创建发布版、登记研究领域与成果主题分开、已确认姓名别名不泄露私有理由。

本机原生EXE未运行；Windows原生在GitHub以具名institution-native-governance-history-and-scholar-fields检查实际操作表单和目录。PostgreSQL、原生JSON/PNG及完整运行包尚待本批PR运行验证，未把本机通过作为全系统完成或服务器已部署。

整体仍有E05/E06/E08及最终规模/人工质量/相关度/性能门槛。PR不部署，首次服务器上线以main实际合入后的部署结果为准。

首轮[PR运行47273782852](https://github.com/caw111/SoftwareAnalyse/actions/runs/47273782852)全部成功，PR head9811776对应Group2源8444cae，合成合并SHA为bde0e2ae07d427c6ced46375eb18549562289a29，未表示main实际合并。已下载核对JUnit：H2/PostgreSQL各295项、18项机构专项，失败/错误/跳过全0；两份79组固定模拟报告逐项状态/集合/指定顺序符合预期，明确非人工相关度评估。

原生报告ok=true，27项具名检查、111张PNG；18张新增机构/人物PNG已复核。业务流程通过，截图发现长人物ID在固定42行高及单行标题中裁切，已改自适应行高和标题换行，并增加原生行内容高度断言及详情底部来源截图；此显示修订待新一轮Windows核验后才记最终通过。

首轮[完整运行包](https://github.com/caw111/SoftwareAnalyse/actions/runs/47273782852/artifacts/15812657491)CRC与内层SHA-256通过：745dd73f514940f0bf427ab92c8d6c173f7d65a8959f840ec48ab014a66234cb；227项，解压连通ok=true，地址127.0.0.1:18082。证据留在忽略目录artifacts/verification/institution-directory-pr。PR镜像发布/部署跳过。

当前集成入口为[PR #3](https://github.com/caw111/SoftwareAnalyse/pull/3)，方向codex/core-business-main→main；main←Group2比较页仍涉及历史分歧，不能据此判断本集成PR冲突。集成保留main课程归档，运行目录与源Group2逐字节一致。
