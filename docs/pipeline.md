# 系统运行流水线

2026-12-04 的 PR 已配置 H2、PostgreSQL 17 和 Windows 桌面三项回归，完整安装包使用内置 Java 验证连通。Gradle 构建遇到官方 Maven Central 下载依赖返回 HTTP 429 时，流水线分别等待 30 秒、60 秒再次运行，连续失败后保留原退出码。测试断言失败直接使作业失败。H2 作业同时保存离线重试用例报告。[本批功能及运行包](../README.md) · [部署状态](server-setup.md)

服务端使用 Java 21、PostgreSQL 17 和 Docker Compose，客户端为 .NET 9 WPF。Group2 用于开发协作，main 用于发布 [Windows 完整运行包](https://github.com/caw111/SoftwareAnalyse/releases/latest)和部署[生产服务](server-setup.md)。

## 下载后的本地运行

下载 Release 的 `AcademicPlatform-local-windows-x64.zip`，完整解压后双击 `Start.cmd`。它使用包内 Java 运行时启动 API，再打开自带 .NET 运行时的桌面客户端。无需安装开发工具、Java 或 Docker。默认端口为18082/18083，数据保存在包内 `backend/data`。退出桌面后双击 `Stop.cmd` 停止后端。

## 源码开发

在仓库根目录执行以下命令。

```powershell
# 编译前后端并执行后端功能测试
.\scripts\build.ps1

# 启动本机 H2 演示 API 和桌面窗口
.\scripts\start-local.ps1 -NoBuild

# 生成自带运行时的 Windows x64 EXE
.\scripts\publish-desktop.ps1 -IsolateNuGetSettings

# 对本机演示环境执行 public/login/workspace/crawl 四组桌面验收
.\scripts\verify-desktop-workspace.ps1

# 停止启动脚本登记的本机 API
.\scripts\stop-local.ps1
```

Java 按 `-JavaHome` 显式参数、`JAVA_HOME`、PATH 和原有 `D:/tool/java21` 兼容目录寻找，验证主版本为 21。构建统一使用仓库 Gradle Wrapper，可通过 `-Gradle` 指定已有发行版。桌面构建按 PATH、`DOTNET_ROOT`、项目 `.dotnet-home/sdk-*/dotnet.exe` 寻找含 .NET 9 SDK 的工具。仅安装运行时会给出缺少 SDK 的错误。

`.NET` 发布沿用现有 NuGet 隔离与离线参数，见 [发布脚本](../scripts/publish-desktop.ps1)。首次 Wrapper、Maven 和 NuGet 还原需要可用网络，后续复用缓存。`start-local.ps1 -NoBuild -NoDesktop` 仅要求后端 JAR，可用于后端及 CI 场景。

已有程序占用默认端口时，可用 `./scripts/start-local.ps1 -NoBuild -ApiUrl http://127.0.0.1:18082 -ManagementPort 18083` 启动另一组本机端口。脚本会提前报告端口占用。本机四组写入型桌面验收仍使用默认8080演示地址，自定义端口可通过 EXE 的只读 `--connection-check` 检查连接。

本机默认演示账号为 `admin`、`researcher`、`reader`，密码 `DemoPass2026!`。桌面验收会创建明确标记的合成账号和审核记录，目标限定为本机演示 API。正式服务器使用独立数据库与管理员凭据。

## GitHub 流程

[工作流](../.github/workflows/ci.yml)在向 Group2/main 推送、向 Group2/main 提交 PR 或手动触发时运行检查。只有 main 推送才会在全部检查通过后发布和部署。

```mermaid
flowchart LR
    A[提交或 PR] --> B[Java 21 H2 测试与 JAR]
    A --> C[PostgreSQL 17 测试]
    B --> D[Windows 编译与 EXE 打包]
    D --> E[打包 EXE 连接同次测试 JAR]
    B --> F[main 推送通过全部检查]
    C --> F
    E --> F
    F --> J[发布 Windows 本地 ZIP 与 SHA-256 到 GitHub Releases]
    F --> G[GHCR 镜像摘要发布]
    G --> H[部署到新服务器]
    H --> I[容器 健康状态与 HTTPS 检查]
```

| 作业 | 检查及产物 |
| --- | --- |
| backend-h2 | H2 功能测试、部署失败/回滚模拟、JAR 与 SHA-256、JUnit/HTML 报告 |
| backend-postgres | 同一测试集在独立 PostgreSQL 17 数据库运行、JUnit/HTML 报告 |
| windows-desktop | Release 编译、自带运行时 EXE 及校验值、下载同次 H2 作业 JAR 启动 API、执行 EXE `--connection-check` |
| local-release | main 推送通过三项检查后，校验同次构建的本地 ZIP 和连通报告，发布 ZIP 和 SHA-256 到 GitHub Releases |
| publish | 三个检查作业均成功后，用同次 JAR 构建镜像，按提交 SHA 推送 GHCR，取得不可变摘要 |
| deploy | 根据摘要和提交号部署，升级前备份，核对容器/readiness/后端/API TLS；失败恢复上一应用镜像 |

Group2 推送、PR 和手动运行只执行检查。合并到 main 的代码触发本地包发布和镜像发布，两项并行执行。仅涉及工作流忽略路径的文档更新跳过构建。Release 标签采用 `local-运行编号-提交短哈希`。上传中断时可重跑失败作业，继续完成草稿。旧构建重跑会检查最新 main 推送，避免把下载入口退回旧版。

GitHub 已配置服务器凭据，`ENABLE_SERVER_DEPLOYMENT=true`，`production` 环境仅允许 main 分支。部署通过服务器受限 SSH 网关执行，凭据由 GitHub Secrets 提供。生产配置见[服务器环境](server-setup.md)，回滚边界见[部署说明](deployment.md)。

Windows 集成探测使用最终 EXE 的实际 `ApiClient`，通过公开接口读取本机 API，失败会阻断镜像发布。JSON 结果和 API 日志保存在 `desktop-api-integration` artifact。交互式完整桌面验收通过本机脚本执行。

## 查看结果和下载

在 GitHub 仓库的 Actions 中打开对应运行，查看作业和 Artifacts。`api-jar-<SHA>` 与 `windows-x64-<SHA>` 分别包含后端和桌面产物，保留 14 天。日常使用下载本地启动 ZIP，解压后运行 Start.cmd。独立 EXE 用于已经启动了 API 的环境。

运行链接、提交 SHA、产物校验值和测试报告应一起保留到验收记录。部署记录以镜像摘要与提交标签关联同次 CI 的 JAR。工作流通过表示其实际检查通过，最终业务范围继续按 [验收映射](acceptance.md)逐项验证。

## 部署耗时排查

main 上的不同提交可以并行检查。Windows Release 和生产部署各有独立的串行队列。部署拿到执行权后会重新读取 main 的发布文件指纹，跳过已被替代的版本。已经开始的服务器升级会继续完成健康检查或回滚。

在 Actions 摘要查看 `Release layer`。其中 payload 是待打包的应用文件大小，未计算压缩、基础层、镜像元数据和单独上传的网页包。

| 模式 | 如何判断 |
| --- | --- |
| web | 基准 JAR 与本次 JAR 的后端内容一致，且没有删除网页文件。仅增加网页层。 |
| jar-delta | 复用字节完全相同的依赖区段。启动时在 tmpfs 还原测试 JAR，校验 SHA-256 后启动。 |
| full | 基准镜像拉取失败、运行配方变化、依赖区段变化或 JAR 超过 40 MiB 等情况触发全量构建。 |

如果连续出现 full，检查构建日志和 JAR 大小。依赖已升级时，在新完整镜像通过生产健康检查后，把 [基准镜像](../backend/Dockerfile.web-runtime) 的 FROM 更新为这次完整镜像的不可变摘要，并记录运行编号。确认它直接从 [运行配方](../backend/Dockerfile.runtime) 构建，不能选 web 或 jar-delta 镜像。若运行配方已经变化，先检查用户、目录、入口和运行参数兼容性，再更新工作流中的配方校验值。保留基准镜像以供 CI 读取。

镜像传输和数据库备份分开计时。检查部署日志中拉取开始、下载完成、备份和容器就绪的时间。服务器仍按实际运行版本的后端及迁移指纹决定是否重启和备份。数据库迁移前必须完成新备份，普通后端更新允许复用当天已验证的备份。

## 2026 年 11 月 25 日历史验证

2026 年 11 月 25 日同步远端 Group2 `9b77cb7` 后，H2 后端功能测试 83 项全部通过，重新发布 Windows x64 EXE。Java 17 拒绝、Java 21 自动发现、系统仅有 .NET 运行时而回退到项目 SDK 的检查通过。PowerShell 语法和工作流依赖结构检查通过。

正式服务器通过受信任 CA 的只读 HTTPS 探测，`/api/reference` 和公开目录为 200，匿名管理员接口为 401，公网管理端点为 404。当前正式真实目录数量为 0，功能数据建设按后续迭代实施。

已有完整五作业发布部署证据为 [Group2 运行 44227567298](https://github.com/caw111/SoftwareAnalyse/actions/runs/44227567298)，日期为 2026 年 11 月 18 日。本轮新增 Windows EXE/API 集成检查的运行结果在 PR 检查及后续验收记录中补充。性能、真实故障回滚和数据库恢复演练各按独立计划验收。

## 2026 年 11 月 27 日无服务器交付

PR #2 已合入 Group2。首次合并运行的测试、EXE集成和镜像发布通过，远程部署在拉取GHCR镜像层时重试并超时。根据用户确认暂未配置云服务器，已停止远程重试并关闭自动服务器部署；原服务器记录仅作为历史证据。

新增 `scripts/package-local.ps1` 使用 jlink 创建 Java 运行时，将同次测试JAR、最终EXE、运行时和启动/停止脚本打成ZIP。Windows CI会解压实际ZIP、使用包内Java启动API，再用包内EXE读取公开接口，结果保存在 `local-package-connection.json`。测试通过后的制品上传GitHub Release。

[2026年11月27日最终验证](verification/pipeline-2026-11-27.md)记录本地完整包的实际运行结果、制品校验值和[通过的流水线](https://github.com/caw111/SoftwareAnalyse/actions/runs/45956179972)。
