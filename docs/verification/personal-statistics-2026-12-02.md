# 门户分区、确认统计和人员导航

对应C07/C08/C10。实现设计见[个人统计设计](../design/personal-statistics.md)。5c3ceff的[完整流水线](https://github.com/caw111/SoftwareAnalyse/actions/runs/46882208235)已成功，H2和PostgreSQL各139项、具名原生16项通过。

新增专项覆盖：来源候选与确认互斥、无来源署名但独立审核的确认成果、有效身份/门户授权、撤销即时更新、私有资料不外泄、双合著者个人计数而公共总量不增、四业务类型、未知年份与引用、真实/模拟分开、分页/非法参数、旧目录题录保持、本人HTTP作用域和普通账号/管理员权限。

桌面已编译通过（Release，零警告/零错误）。新增原生具名检查scholar-native-author-portal-partitions-and-return及personal-native-private-statistics通过，已下载核对JSON、确认/候选/统计/本人统计PNG。首次验收暴露异步窗口等待、标签切换后布局等待两处脚本问题，修正后完整原生路径成功。截图右下边缘存在控件margin导致的裁剪，后续论文访问验收同步修正捕获方法并重新检查完整PNG。模拟资料与本地原生验收不替代最终10,000条数据、500条人工质量抽样及50组检索评估。
