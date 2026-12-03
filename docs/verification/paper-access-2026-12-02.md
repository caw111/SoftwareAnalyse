# 论文访问验收

对应C09。3257442已通过[完整流水线](https://github.com/caw111/SoftwareAnalyse/actions/runs/46883227049)：H2/PostgreSQL各146项、原生18项、打包JRE/EXE解包连通全部成功。已下载核对原生JSON及参考/解析PNG。[该提交完整本地包](https://github.com/caw111/SoftwareAnalyse/actions/runs/46883227049/artifacts/15604023731)。设计与边界见[论文访问设计](../design/paper-access.md)。

新增七项专项：OA来源/地址及同版参考目标、未知/空/部分清单、后出现目标不泄漏到旧版本、拒绝来源不改变观测、非法地址/类型/重复DOI、公共DOI解析HTTP、Crossref稳定映射及预算/TDM负例。桌面Release编译零警告/零错误。

原生检查paper-native-access-references-and-local-link、paper-native-doi-resolver使用本地合成记录验证真实WPF/API路径，保存PNG。外站地址为明确合成资料，不将此流程写成真实OA链接可访问证明；已有真实Crossref采集/预检查的证据仍仅覆盖其各自范围。
