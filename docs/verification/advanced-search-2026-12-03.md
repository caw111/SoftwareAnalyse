# E01高级检索验收

范围见[设计](../design/advanced-search.md)。新增多选、字段投影和分类树版本，默认分页对齐SRS为10；原四档分页、稳定目录和取消登录恢复继续回归。

本机完整H2回归277项通过，失败/错误/跳过均0，JAR构建成功；79组固定模拟查询全部通过。新增分类树权限/旧版/竞争、投影回滚/重建、候选105人分页、实时冲突刷新与高级条件传入论文共著的测试。

最终[PR运行47092596999](https://github.com/caw111/SoftwareAnalyse/actions/runs/47092596999)成功，head为9fd47289b3db26ac4ae96fdd7cab683cbc58e6f8，对应Group2源2ff52e4；CI合成合并SHA为7a0a871ab8026f5e5119fbcb640ccba744690bad，不表示main已真实合并。已下载并核对JUnit：H2/PostgreSQL各277项，失败/错误/跳过均0，两份固定评估报告各79组，状态、结果集合与要求排序均符合预期；报告明确humanRelevanceAssessment=false。

原生JSON为ok=true，26项具名检查、93张截图。已复核多类型/多机构、S1/S2独立ID、带来源的父子领域与树外标签、含逗号载体/出版商、OA、结果DOI/摘要/来源时间、专利号/授权依据、类型切换清不适用字段、取消和恢复，以及分类树当前/旧版读取与明确发布。未发现关键控件裁切；部分滚动截图不包含顶部版本栏或子树开关，相关状态结合原生断言及API旧版/发布结果核对，不由单图推断。

[完整Windows运行包](https://github.com/caw111/SoftwareAnalyse/actions/runs/47092596999/artifacts/15711238277)已下载，内部运行ZIP有227项，CRC及SHA-256校验通过：f1e7cd6b2f2a2debfbdbe541ab9370fbd29ea93df7544fb03e083c61678be43c。解压后的EXE/API/打包Java连通报告为ok=true，地址http://127.0.0.1:18082。原生与报告在忽略目录artifacts/verification/advanced-search-pr，不提交合成私人材料或凭据。

本批E01功能自动验收通过。固定集为自动模拟验收，真实人工相关度与最终数据质量/规模/性能门槛仍未完成，不用自动用例数替代。E03/E05/E06/E08继续保留缺口。main PR仍待合并；该PR运行中镜像发布与部署均跳过，服务器上线须取得main合入后的真实部署结果。最终补记在Group2和PR说明同步，保持已验证PR运行代码不变。
