"""Publish the online catalogue's 20 real showcase records using the installed server API."""

import getpass
import http.client
import json
from pathlib import Path
import re
import sys
import time
from urllib.parse import quote, urlencode, urlsplit


SERVER = Path("/opt/academic-platform")
PAPERS = (
    "10.1109/tse.2019.2945020", "10.1109/tse.2018.2836450",
    "10.1109/tse.2018.2838131", "10.1109/tse.2018.2842201", "10.1109/tse.2018.2842781",
)
# These identifiers are the first five rows of each registered official notice.
BATCHES = (
    ("cnipa-patents", "cnipa-25-gold-2025", "PATENT",
     ("CN202111257655.3", "CN202110511353.8", "CN202110480787.6", "CN202010520559.2", "CN202010510899.7")),
    ("nsfc-projects", "nsfc-life-key-2019", "PROJECT",
     ("3193000529", "3193000060", "3193000164", "3193000836", "3193000264")),
    ("most-awards", "most-natural-science-2023", "AWARD",
     ("Z-102-1-01", "Z-101-2-01", "Z-101-2-02", "Z-101-2-03", "Z-102-2-01")),
)


class ApiError(Exception):
    def __init__(self, status, path):
        self.status = status
        super().__init__(f"HTTP {status} {path.split('?')[0]}")


class Api:
    def __init__(self, port=18081):
        self.port = port
        self.token = None

    def call(self, path, body=None, *, public=False):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=20)
        headers = {"Accept": "application/json"}
        if self.token and not public:
            headers["Authorization"] = "Bearer " + self.token
        if body is not None:
            headers["Content-Type"] = "application/json"
        try:
            conn.request("GET" if body is None else "POST", "/api/" + path,
                         None if body is None else json.dumps(body).encode(), headers)
            response = conn.getresponse()
            if not 200 <= response.status < 300:
                raise ApiError(response.status, path)
            return json.loads(response.read())
        finally:
            conn.close()


def login(api):
    # The bootstrap script writes an unquoted URL-safe token. A custom password can be entered privately below.
    password = None
    try:
        with (SERVER / "secrets.env").open(encoding="utf-8") as stream:
            for line in stream:
                match = re.fullmatch(r"ADMIN_PASSWORD=([A-Za-z0-9_-]+)", line.rstrip("\r\n"))
                if match:
                    password = match[1]
                    break
    except FileNotFoundError:
        pass
    if password:
        try:
            api.token = api.call("auth/login", {"username": "admin", "password": password})["token"]
            return
        except ApiError as err:
            if err.status != 401:
                raise
    if not sys.stdin.isatty():
        raise RuntimeError("请在主机管理员终端运行，使用现有业务管理员登录。")
    username = input("业务管理员用户名 [admin]：").strip() or "admin"
    api.token = api.call("auth/login", {"username": username, "password": getpass.getpass("业务管理员密码：")})["token"]


def locate(api, kind, identifier, source, revision):
    query = urlencode(dict(q=identifier, type=kind, dataset="real", size=20, revision=revision))
    for item in api.call("works?" + query, public=True)["items"]:
        key = item.get("doi" if kind == "PAPER" else "identifier") or ""
        if key.casefold() != identifier.casefold():
            continue
        work = api.call("works/" + quote(item["id"], safe="") + "?revision=" + str(revision), public=True)
        if work["type"] == kind and work["simulated"] is False and any(
            row.get("sourceName") == source and urlsplit(row.get("sourceUrl") or "").scheme in ("http", "https")
            for row in work["sources"]
        ):
            return True
    return False


def matching_task(api, params):
    page = 0
    while True:
        result = api.call(f"admin/crawl/tasks?page={page}&size=100")
        for task in result["items"]:
            if all(task.get(k) == v for k, v in params.items()) and task.get("directScopeJson") in (None, "", "{}"):
                return task
        if (page + 1) * 100 >= result["total"]:
            return None
        page += 1


def publish(api, sources, source_id, kind, identifiers, selector):
    source = sources[source_id]
    revision = api.call("works?dataset=real&size=1", public=True)["revision"]
    if all(locate(api, kind, identifier, source["sourceName"], revision) for identifier in identifiers):
        print(f"{source_id}：目录已有本批 {len(identifiers)} 条，来源已核验。", flush=True)
        return
    if not source["available"] or not source["enabled"]:
        raise RuntimeError(f"{source_id} 已停用，请在来源管理中核对。")
    size = len(identifiers)
    params = dict(sourceId=source_id, mode="BOUNDED", maxRecords=size, pageSize=size, maxPages=1, **selector)
    task = matching_task(api, params)
    if task is None or task["state"] == "STOPPED":
        task = api.call("admin/crawl/tasks", params)
    path = "admin/crawl/tasks/" + quote(task["id"], safe="")
    print(f"{source_id}：任务 {task['id']}", flush=True)
    action = None
    if task["state"] == "PENDING" and not task["runnable"] and not task["stopRequested"]:
        action = "START"
    elif task["state"] == "FAILED" and not task["stopRequested"]:
        action = "RETRY"
    if action:
        try:
            api.call(path + "/actions", {"action": action, "version": task["version"]})
        except ApiError as err:
            if err.status != 409:
                raise
            latest = api.call(path)
            if latest["state"] in {"FAILED", "STOPPED"} or (latest["state"] == "PENDING" and not latest["runnable"]):
                raise RuntimeError(f"服务器拒绝 {action}（409），任务 {task['id']} 状态 "
                                   f"{latest['state']} {latest['errorCode']}；请核对来源访问条件与重试预算。") from None
    deadline = time.monotonic() + 210
    while True:
        task = api.call(path)
        if task["state"] == "SUCCESS":
            break
        if task["state"] in {"FAILED", "STOPPED"}:
            raise RuntimeError(f"{source_id} {task['state']} {task['errorCode']}，请在来源采集任务详情核对。")
        if time.monotonic() >= deadline:
            raise RuntimeError(f"{source_id} 仍为 {task['state']}，再次运行会继续检查该任务。")
        time.sleep(3)
    print("  " + " ".join(f"{key}={task[key]}" for key in
                          ("received", "inserted", "updated", "unchanged", "excluded", "conflicts")), flush=True)
    revision = api.call("works?dataset=real&size=1", public=True)["revision"]
    missing = [i for i in identifiers if not locate(api, kind, i, source["sourceName"], revision)]
    if missing:
        raise RuntimeError("未查到带指定来源的公开成果：" + ", ".join(missing))
    print(f"  R{revision}：已逐条核验 {len(identifiers)} 条公开详情及来源。", flush=True)


def run(api):
    sources = {source["id"]: source for source in api.call("admin/crawl/sources")}
    plans = [("crossref", "PAPER", (doi,), {"doi": doi}) for doi in PAPERS]
    plans.extend((source, kind, ids, {"batchId": batch}) for source, batch, kind, ids in BATCHES)
    errors = []
    for source, kind, ids, selector in plans:
        try:
            publish(api, sources, source, kind, ids, selector)
        except (ApiError, OSError, http.client.HTTPException, ValueError, KeyError, RuntimeError) as err:
            errors.append(f"{source} {ids[0]}：{err}")
            print(errors[-1], file=sys.stderr, flush=True)
    catalog = api.call("works?dataset=real&size=1", public=True)
    stats = api.call(f"statistics?dataset=real&revision={catalog['revision']}", public=True)
    if catalog["total"] != stats["metrics"]["total"]:
        raise RuntimeError("同版公开检索与统计的总数不一致。")
    print(f"R{catalog['revision']} 正式目录共 {catalog['total']} 条，同版统计一致。")
    if errors:
        raise RuntimeError(f"有 {len(errors)} 项尚未完成，请依据上方记录处理后重新运行。")


def main():
    import fcntl
    with (SERVER / "showcase-publish.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("另一份展示数据发布脚本正在运行。") from None
        api = Api()
        login(api)
        try:
            run(api)
        finally:
            api.call("auth/logout", {})


if __name__ == "__main__":
    try:
        main()
    except (ApiError, OSError, http.client.HTTPException, ValueError, KeyError, RuntimeError) as error:
        sys.exit(str(error))
