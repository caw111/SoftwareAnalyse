# OpenAlex 额度与百万篇补采

成员登录网页工作台，打开「我的 OpenAlex 额度」，填写本人密钥并确认授权后，管理员即可在「来源采集」使用「查询全部额度」查看各账号的日预算、已用、剩余、下次重置和最近查询时间。撤销授权会删除服务器保存的该成员密钥及额度记录。

项目补采使用 `OPENALEX_API_KEY`。成员密钥只发送至 OpenAlex 的 `/rate-limit` 端点查询额度。服务端用 AES-256-GCM 加密成员密钥，解密所需的 `OPENALEX_QUOTA_MASTER_KEY` 存在服务器的 `secrets.env`。请将这份文件与数据库分别妥善备份。已有成员绑定时应保留原主密钥。

## 安装和切换

1. 在现有服务器以 root 执行 `python3 deploy/server/prepare-openalex-quota.py`。它会为现有 Compose 配置接入主密钥，重复运行会保留已有密钥。随后通过项目发布流程上线包含本功能的 API 版本。
2. 把同一版本的 `scripts/backfill-papers.py` 和 `scripts/configure-paper-schedules.py` 放到 `/root/academic-paper-backfill/`，把 `academic-backfill-openalex-million.service` 放到 `/etc/systemd/system/`，执行 `systemctl daemon-reload`。
3. 先用 `backfill-papers.py --source openalex --field-id 17 --until-date 2026-11-30 --target-real-papers 1000000 --preflight-only` 从服务器检查数据库计数、可用磁盘和项目密钥的实际免费余额。
4. 切换前先让原关键词历史补采完成当前批次，停用其 systemd 实例，再执行 `systemctl enable --now academic-backfill-openalex-million.service`。新旧历史任务共用同一来源锁。Crossref 和 OpenAlex 的日常定时计划独立运行。

## 查看进度

在网页「管理员工作台 → 来源采集」查看每个任务的新增、更新、排除和冲突数量。服务器上执行 `journalctl -u academic-backfill-openalex-million.service -n 25 --no-pager` 可查看全库真实论文数、额度等待状态和最近批次。脚本从最近完整月份倒序读取固定出版日期窗口，数据库保存续采游标。额度不足会等官方重置时间后再查余额。

每个月优先采集 OpenAlex 的人工智能（1702）与软件（1712）子领域，再补其余计算机科学子领域。每组有独立游标。百万篇按数据库里独立的真实论文记录计数，排除已删除和已归并至其他成果的记录。下载的候选、重复记录和非论文成果不增加目标计数。脚本在批次边界检查总数，达到目标后正常退出。
