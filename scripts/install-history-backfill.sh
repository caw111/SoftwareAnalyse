#!/usr/bin/env bash
# Run on the existing production host, from this checkout or the offline bundle.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
unit=academic-backfill-openalex-million.service
home=/root/academic-paper-backfill
target=/etc/systemd/system/$unit
[[ $EUID == 0 ]] || { echo '需要在服务器使用 root 运行。' >&2; exit 1; }
[[ -f $target && -d $home && -f /opt/academic-platform/compose.yml ]] || {
  echo '未找到现有的历史补采服务或生产目录，未修改。' >&2; exit 1;
}
if [[ -n $(systemctl show "$unit" -p DropInPaths --value) ]]; then
  echo '发现额外的服务配置，请先核对 systemctl cat 的启动参数。' >&2
  exit 1
fi
state=$(systemctl show "$unit" -p ActiveState --value)
case "$state" in
  inactive|failed) ;;
  *) echo "服务状态为 $state，未覆盖运行中的补采任务。"; exit 1 ;;
esac
exec 9>/opt/academic-platform/backfill-openalex.lock
flock -n 9 || { echo '已有 OpenAlex 补采正在运行。'; exit 1; }

# Keep the preflight and service flags identical without executing unit text as shell code.
read -ra args <<<"$(sed -n 's/^ExecStart=//p' "deploy/server/$unit")"
[[ ${args[2]} == "$home/backfill-papers.py" ]]
python3 -u scripts/backfill-papers.py "${args[@]:3}" --preflight-only
archive=$(mktemp -d "$home/before-resume.XXXXXXXX")
cp -p "$target" "$home/backfill-papers.py" "$home/configure-paper-schedules.py" "$archive/"
echo "原服务配置和脚本已保留在 $archive"
install -m 600 scripts/{backfill-papers,configure-paper-schedules}.py "$home/"
install -m 644 "deploy/server/$unit" "$target"
systemctl daemon-reload
flock -u 9
systemctl enable --now "$unit"
sleep 4
systemctl show "$unit" -p ActiveState -p SubState -p Result -p ExecMainStatus
journalctl -u "$unit" -n 8 --no-pager
systemctl is-active --quiet "$unit" || { echo '服务当前未运行，请检查上方日志。' >&2; exit 1; }
echo "服务运行中。后续进度请查看 journalctl -fu $unit"
