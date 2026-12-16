# 新服务器环境（2026-12-03）

本页记录用户新租用服务器的环境；此前 `49.233.93.248` 的部署记录属于旧主机。

| 项目 | 配置 |
| --- | --- |
| 主机 | `1.94.41.142`，Ubuntu 24.04.4 LTS，amd64，4 核、16GB 内存 |
| 容器运行时 | Docker 29.10.1、Compose v5.8.1，Docker 开机启动 |
| Docker 日志 | local 驱动，每文件 10MB、最多 3 个文件 |
| Docker Hub 加速 | `https://docker.m.daocloud.io`；项目镜像继续校验固定 SHA-256 摘要 |
| 项目目录 | `/opt/academic-platform`，root 管理 |
| CI 账户 | `academic-deploy`，专用 Ed25519 密钥、forced-command，禁止普通 shell 和端口转发 |
| 服务入口 | 计划使用 `https://1.94.41.142:8080`，仅代理 `/api/` |
| 数据库/管理端口 | PostgreSQL 无宿主端口；后端 18081 和管理 8081 只绑定回环 |
| TLS | 新主机专用 CA；客户端公有证书位于 `frontend/AcademicDesktop/Assets/server-ca.pem` |
| 证书维护 | `academic-api-cert.timer` 每日检查，剩余不足 30 天时续签叶证书 |

服务器部署脚本、Compose 和 Nginx 配置已安装；数据库密码、初始管理员密码自动生成在 `/opt/academic-platform/secrets.env`，权限 0600。CA 私钥仅在服务器，未下载。管理员可通过自己的 SSH 会话查看初始账号配置，不要将其复制到日志或 Git。修改 `ADMIN_PASSWORD` 不会重置已有数据库里的密码。

GitHub 仓库 `caw111/SoftwareAnalyse` 的 `DEPLOY_HOST`、`DEPLOY_KNOWN_HOSTS` 和 `DEPLOY_SSH_KEY` 已更新到新服务器，SSH 端口 22、用户 `academic-deploy`。按用户要求，生产发布分支改为 `main`：`Group2` 推送、PR 和手动运行只执行检查；只有 `main` 推送通过全部检查后才发布镜像并部署。GitHub `production` 环境仅允许 `main` 分支部署，仓库变量 `ENABLE_SERVER_DEPLOYMENT=true`。

工作流、新 IP、部署探针和客户端 CA 调整需要一并提交并合入 `main`，随后该次 main 推送才会触发首次自动部署；仅修改变量不会触发工作流。2026-12-03 配置时，远端 `main` 尚无这份工作流，不能将 GitHub 配置完成等同于业务已上线。

本轮是环境初始化，尚未发布业务 API 镜像、创建生产数据库或设置生产 `release.env`。首次部署由现有 CI 网关完成，不需要手写镜像摘要或在服务器编译项目。

## 验证结果

- PostgreSQL 和 Nginx 的项目固定摘要镜像已成功拉取。
- 临时 PostgreSQL 容器成功启动并执行 `SELECT 1`，随后删除；没有创建生产业务数据。
- 临时 Nginx 容器在回环路径通过专用 CA 和 `1.94.41.142` IP SAN 校验，访问 `/` 返回配置预期的 404；这只验证 TLS 入口，不代表业务 API 已部署。
- CI 专用密钥可以认证；执行 `id` 被 forced-command 拒绝，符合预期。
- 部署脚本语法检查及 9 项无真实容器的失败/回退回归全部通过。
- 客户端公有 CA 指纹与服务器一致：`5D6AD8DC3F0F7F08A0C0FA8867BC43297C15D82ABCF5C065087721CEEDD3850B`。
- 用户修正华为云入方向规则后，公网 8080 已通过 TLS 1.3、专用 CA、IP 和有效期校验；临时验证入口 `/` 返回预期的 404。主机上的临时验证容器均已删除，业务 API 发布前 8080 不提供持续服务。不要开放数据库 5432 或管理端口 8081。

安装参考：[Docker Ubuntu 安装说明](https://docs.docker.com/engine/install/ubuntu/)、[DaoCloud 镜像加速说明](https://github.com/DaoCloud/public-image-mirror)。

客户端当前默认连接本机。连接远程服务时，在登录页服务器设置填写新 HTTPS 地址，或使用 `ACADEMIC_API_URL`；使用旧 CA 的已发布 EXE 需要更新为重新打包的版本。

## 维护

### 从 2024 年开始补采论文

在生产机的 root 终端运行。先从已核对的发布提交取得脚本，在同一份仓库目录中安装。

```bash
install -d -m 700 /root/academic-paper-backfill
install -m 600 scripts/backfill-papers.py scripts/configure-paper-schedules.py /root/academic-paper-backfill/
```

进入脚本目录，读取生产数据库卷容量，然后启动 Crossref。截止日期固定，包含当天。

```bash
cd /root/academic-paper-backfill
python3 ./backfill-papers.py --source openalex --until-date 2026-12-05 --preflight-only
systemd-run --collect --unit=academic-backfill-crossref /usr/bin/python3 -u "$PWD/backfill-papers.py" --source crossref --until-date 2026-12-05 --min-free-gib 2
```

Crossref 按 ISSN `0098-5589` 补采期刊论文。OpenAlex 沿用 `software engineering` 搜索，包含来源标记为 `article` 或 `conference-paper` 的全部匹配。2026 年 12 月 5 日查询时，两个来源分别返回 680 和 1,218,348 条候选。候选会经过现有的查重和公开目录校验。

OpenAlex 容量估算取自一次独立 PostgreSQL 17 实测。2024、2025、2026 年各入库 100 条，数据库从 11,335,347 增至 36,984,499 字节。按候选量线性外推约增长 97 GiB。对这一范围，示例以 150 GiB 可用空间开工，包含样本差异的余量与 15 GiB 运行保留空间。若备份也写入同一个卷，请额外预留备份容量。核实生产卷可用空间后再运行：

```bash
cd /root/academic-paper-backfill
systemd-run --collect --unit=academic-backfill-openalex /usr/bin/python3 -u "$PWD/backfill-papers.py" --source openalex --until-date 2026-12-05 --required-free-gib 150 --min-free-gib 15
journalctl -u academic-backfill-openalex -n 15 --no-pager
```

每个来源按出版月份运行。OpenAlex 的开机续采服务使用 `--newest-first`，先处理 2026 年、再处理 2025 年，然后回到 2024 年未完成的月份，原有窗口、断点和容量核验记录可直接复用。日志和网页的管理员采集记录显示实际入库、更新和排除数。OpenAlex 每批开始前核对免费额度，为每日计划和重试预留额度。余额不足时等到来源重置再继续。首次启动核对全量所需空间，运行中空间低于保留值时暂停。

新版脚本遇到 OpenAlex 游标失效、查询超时返回部分结果或末页计数变化时，会将日期区间二分。子区间均通过末页核对后才记录原月份通过。请求重试耗尽时从已提交页自动接续，连续耗尽达到脚本上限后暂停。脚本会读取数据库中的任务链，跳过已完成的区间。处理单日核对异常或反复故障后，可按日志提示用原命令附加 `--resume-failed`。全部月份通过后，最后一行汇总实际处理次数，包含重扫。

需要主机重启后自动接续时，在维护窗口将已发布的 `backfill-papers.py` 更新到 `/root/academic-paper-backfill/`，并安装同一发布中的 systemd 单元。模板沿用本次范围和 150/15 GiB 两个空间门槛。

```bash
if systemctl is-active --quiet academic-backfill-openalex.service; then
  systemctl stop academic-backfill-openalex.service
fi
install -m 644 deploy/server/academic-backfill-openalex@.service /etc/systemd/system/
systemctl daemon-reload
systemctl enable academic-backfill-openalex@2026-12-05.service
systemctl restart academic-backfill-openalex@2026-12-05.service
journalctl -u academic-backfill-openalex@2026-12-05.service -n 20 --no-pager
```

### 网页入口与现有服务器升级

展示数据可以通过正式业务接口发布。在服务器上从已检出的发布版本执行 `python3 scripts/publish-showcase.py`。脚本读取本机管理员登录配置，依次核对或采集 5 篇软件工程论文、5 项专利、5 个科研项目、5 项获奖成果。已存在且出处匹配的记录会跳过。成功后从公网网页的真实目录按类型查询，或搜索 DOI `10.1109/tse.2019.2945020`。任务状态、未收录记录和来源错误会在终端显示。

含网页版的镜像在 `/api/web/` 提供首页，在 `/api/web/account.html` 提供工作台。现有网关已转发 `/api/`，常规 main 发布成功后即可使用这两个地址。新版网关还支持直接从根路径进入。网页使用现有账号、角色、申请和 PostgreSQL 卷。

镜像暂时无法从 GHCR 拉取时，已运行本项目 API 的主机也可仅更新网关和网页。下载对应 CI 运行中的 `academic-web-<提交号>` 附件并解压，或在该提交的仓库中执行 `python scripts/package-web.py` 生成同样的 `artifacts/academic-web.tar.gz`。将 tar.gz 通过已核对主机指纹的 SSH 连接上传到服务器 `/root/`。在管理员终端执行以下命令。

```bash
stage=$(mktemp -d /root/academic-web.XXXXXX) &&
tar -xzf /root/academic-web.tar.gz -C "$stage" &&
python3 "$stage/install-web.py"
```

安装器验证原有 HTTPS API、网关配置及更新后的首页。它只重建网关容器并沿用已安装的镜像，验证失败会尝试恢复上一份网关配置和网页。使用离线方式且 API 仍是旧版时，从 [服务器根路径](https://1.94.41.142:8080/) 进入，账号入口位于 `/account.html`。使用普通浏览器访问该 IP 时，需通过可信渠道核对上文的 CA 指纹并建立证书信任，或为域名配置浏览器已信任的 HTTPS 证书。

```sh
systemctl status docker academic-api-cert.timer
sudo journalctl -u academic-api-cert.service --since yesterday
sudo openssl x509 -in /opt/academic-platform/tls/edge/server.pem -noout -dates -ext subjectAltName
```

业务首次发布后：

```sh
sudo docker compose --env-file /opt/academic-platform/secrets.env --env-file /opt/academic-platform/release.env -f /opt/academic-platform/compose.yml ps
curl --fail http://127.0.0.1:8081/actuator/health/readiness
```

常规更新不删除数据卷。部署失败时只回退应用镜像，不自动恢复数据库；后续数据库迁移需要保持旧应用兼容。服务器重建时应保留并加密备份 CA、数据库和服务器配置，CA 私钥不得提交到 Git。

## 当前发布和备份策略

PR 仍跑 H2、PostgreSQL 和 Windows 检查。纯文档、报告、图表推送按工作流中的 `paths-ignore` 跳过。只有原仓库的 `main` 推送通过检查且开启生产部署时才会走 SSH。临近部署时再次比对主分支的发布文件，跳过已经过时的构建。正在执行的生产部署不会被下一次推送取消。

CI 将后端目录、Flyway 的 Java 和 SQL 迁移目录、同一次测试的网页压缩包摘要写入镜像标签。服务器按镜像摘要拉取并核对提交号和网页包，使用上一次成功发布的 `release.env` 判断变更。首次升级没有历史摘要时会执行一次完整发布。CI 不会远程覆盖服务器脚本、Compose 或 Nginx 配置。

| 触发条件 | 服务器动作 |
| --- | --- |
| 后端和迁移摘要均相同 | 原子切换网关静态目录，校验 HTTPS 首页，失败恢复原目录。保留 API 镜像和数据库，不触发备份 |
| 普通后端升级 | 复用北京时间当天最近一份校验通过的完整备份。没有可复用备份时先做全量导出 |
| 迁移变化或缺少上次发布的摘要 | 已有数据库的部署强制新建完整备份，再启动候选 API。健康检查或网页切换失败会回退应用，数据库保持迁移后的状态 |
| 每天北京时间 03:00 | `academic-backup.timer` 启动独立全量备份，与部署共用 `deploy.lock`，错过的定时任务在启动后补跑 |

备份仅存放在本机 `/opt/academic-platform/backups`。导出前按最大历史备份估算空间，预留 12 GiB 并限制本次文件大小。`pg_dump -Fc` 先写临时文件，校验关键表目录和整份归档可读后才转正。校验凭据记录文件设备、inode、大小和修改时间，文件发生变化后需复验。按完成时间合并轮换定时和部署前备份，只保留最近 **3 份**。多次迁移可在一天内占用多个名额。校验失败会停止清理并保留旧备份。完整读取不能替代隔离恢复演练，也无法防范整机磁盘损坏。

更新旧服务器时先核对部署锁及本机配置，保留已有密钥和卷。按 `bootstrap.sh` 的安装路径同步 `backup.sh`、`web-release.py`、两个 `academic-backup.*` 单元和 `deploy.sh`。网关须挂载 `./web:/srv/academic-web:ro` 并加载本版 `serve.conf`，先做 `nginx -t` 再单独重建网关。脚本和网关应先于新工作流生效。用以下命令核对定时器与归档。

```sh
sudo systemctl daemon-reload
sudo systemctl enable --now academic-backup.timer
systemctl list-timers --all academic-backup.timer
sudo journalctl -u academic-backup.service -n 30 --no-pager
sudo find /opt/academic-platform/backups -maxdepth 1 -type f -name '*.dump' -printf '%T+ %s %f\n' | sort -r
```

## 首次部署失败与脚本更新（历史记录）

2026 年 12 月 4 日 21:04（北京时间），从工作站使用项目 CA 直连 `https://1.94.41.142:8080/api/reference`，TCP 连接失败，未取得 HTTP 响应。PR #4 仍在等待合入 main。此探针只记录公网入口状态，服务器内的旧任务和锁状态需要在主机上核实。

2026-12-04，PR #3合入main的提交为5c587c3a65eb081a4d89fa6d15093e6741d1e134。[运行47276062043](https://github.com/caw111/SoftwareAnalyse/actions/runs/47276062043)完成全部检查并发布固定摘要镜像sha256:fa54ffa12c97029398a05bc87a8f775ccf9cbef0c3bad1e3492b2853fd305bb5。初次部署在GHCR大层下载阶段被CI超时取消；一次仅部署重试因旧远端进程仍持有deploy.lock而退出75。业务首次上线仍未通过，前文初始化结果不构成API上线证据。

仓库修订为登录60秒、拉取600秒、标签检查30秒，TERM后10秒强制结束；registry子进程关闭锁描述符，退出清理包含部分写入文件的临时认证目录。本机WSL的15项纯mock回归通过；没有连接真实Docker或数据库。尚未安装到服务器，旧进程也尚未核查。普通CI发布只能执行受限部署命令，不能执行管理员shell。

管理员取得SSH访问后，先以进程信息、启动时间和父子关系核对仍在执行的部署及docker pull，再决定停止目标进程；不要删除锁文件或并行启动另一部署。确认旧进程结束且锁已释放后，从已检出的受信任代码更新：

```sh
sudo bash -n deploy/server/deploy.sh
sudo install -o root -g root -m 755 deploy/server/deploy.sh /usr/local/sbin/academic-deploy.next
sudo mv -T /usr/local/sbin/academic-deploy.next /usr/local/sbin/academic-deploy
```

此安装保留secrets.env、release.env和数据卷；不会自动终止旧进程。安装后再从GitHub重试目标main运行的部署作业，并取得readiness和专用CA校验的公共API成功结果，才能记为上线。

本批 OpenAlex 实采通过的是工作站的服务端配置。正式主机启用该来源时，需确认已安装的 Compose 将 `OPENALEX_API_KEY` 传给后端，并由主机管理员在受限的服务端环境中配置凭据。管理员登录业务系统后可在采集来源页核对“已配置”状态。工作流产物和桌面分发包中均不应携带服务端密钥。
