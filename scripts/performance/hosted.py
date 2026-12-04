"""Run the explicitly selected hosted-runner benchmark or its PostgreSQL restore check."""
import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, build_opener


ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "artifacts/hosted-performance"
JAR = ROOT / "backend/build/libs/academic-platform-api.jar"
API = "http://127.0.0.1:18087"
MANAGEMENT = "http://127.0.0.1:18088"
DATABASE = "academic_benchmark"
RESTORED = "academic_restored"
HTTP = build_opener(ProxyHandler({}))


def save(name, value):
    (OUT / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def output(*args):
    return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT).strip()


def docker(*args, interactive=False):
    return ["docker", "exec", *(["-i"] if interactive else []), os.environ["PG_CONTAINER"], *args]


def sql(statement, database=DATABASE):
    return output(*docker("psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "academic_test", "-d", database, "-c", statement))


def probe(url):
    start = time.monotonic()
    try:
        with HTTP.open(url, timeout=30) as reply:
            status, body = reply.status, json.load(reply)
    except HTTPError as exc:
        status, body = exc.code, {"error": exc.read(2048).decode(errors="replace")}
    except (OSError, URLError, ValueError) as exc:
        status, body = 0, {"error": str(exc)}
    return {"status": status, "milliseconds": round(1000 * (time.monotonic() - start), 2)}, body


@contextmanager
def server(label, timeout):
    args = ["java", "-Xms512m", "-Xmx2g", "-jar", str(JAR), "--server.port=18087", "--management.server.port=18088",
            "--server.address=127.0.0.1", "--management.server.address=127.0.0.1", "--app.statistics.worker-enabled=false"]
    with (OUT / (label + "-api.log")).open("w") as log:
        started = time.monotonic()
        proc = subprocess.Popen(args, stdout=log, stderr=subprocess.STDOUT)
        try:
            while proc.poll() is None and time.monotonic() - started < timeout:
                meta, body = probe(MANAGEMENT + "/actuator/health/readiness")
                if meta["status"] == 200 and body.get("status") == "UP":
                    yield round((time.monotonic() - started) * 1000), proc
                    return
                time.sleep(1)
            raise RuntimeError(f"{label} startup failed or timed out; see the API log")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(30)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()


def fingerprint(database):
    # Stable ordering and all column values. The active database has no writers during backup.
    tables = {"work": "id", "source_record": "id", "source_head": "source_name,source_key",
              "work_source_link": "work_id,source_id,revision", "audit_event": "id", "catalog_release": "id"}
    counts = {}
    for table, ordering in tables.items():
        row = sql(f"""SELECT count(*), encode(sha256(convert_to(COALESCE(string_agg(
                encode(sha256(convert_to(to_jsonb(t)::text,'UTF8')),'hex'),'' ORDER BY {ordering}),''),'UTF8')),'hex')
                FROM {table} t""", database)
        count, digest = row.split("|")
        counts[table] = {"rows": int(count), "sha256": digest}
    return {"revision": int(sql("SELECT revision FROM catalog_release WHERE id=1", database)), "tables": counts}


def restore():
    evidence = {"source": DATABASE, "destination": RESTORED, "passed": False}
    try:
        evidence["before"] = fingerprint(DATABASE)
        with tempfile.TemporaryFile() as dump:
            subprocess.run(docker("pg_dump", "-U", "academic_test", "-Fc", DATABASE), stdout=dump, check=True)
            evidence["archiveBytes"] = dump.tell()
            dump.seek(0)
            subprocess.run(docker("createdb", "-U", "academic_test", RESTORED), check=True)
            subprocess.run(docker("pg_restore", "-U", "academic_test", "--exit-on-error",
                                  "--single-transaction", "-d", RESTORED, interactive=True), stdin=dump, check=True)
        evidence["after"] = fingerprint(RESTORED)
        evidence["passed"] = evidence["before"] == evidence["after"] and evidence["before"]["tables"]["work"]["rows"] == 10000
        if not evidence["passed"]:
            raise RuntimeError("Restored version, row count or content digest mismatch")
    finally:
        save("restore.json", evidence)


def measure():
    environment = {
        "placement": "GitHub-hosted Ubuntu runner; load generator, JVM and PostgreSQL share CPU and RAM; loopback client",
        "sha": os.environ["GITHUB_SHA"], "runId": os.environ["GITHUB_RUN_ID"], "runAttempt": os.environ["GITHUB_RUN_ATTEMPT"],
        "runnerImage": os.getenv("ImageVersion"), "cpu": output("lscpu"), "memTotal": Path("/proc/meminfo").read_text().splitlines()[0],
        "os": Path("/etc/os-release").read_text(), "kernel": output("uname", "-r"), "java": output("java", "-version"),
        "postgres": sql("SELECT version()"), "k6": output("k6", "version"), "jarSha256": hashlib.sha256(JAR.read_bytes()).hexdigest(),
        "replicas": 1, "hikariPool": 8, "jvmHeap": "-Xms512m -Xmx2g",
        "concurrency": 20, "warmupSeconds": 300, "measuredSeconds": 300, "simulated": 10000, "real": 0,
    }
    save("environment.json", environment)
    with server("seed", 1800) as (seed_ms, _):
        sql("ANALYZE")
        revision = int(sql("SELECT revision FROM catalog_release WHERE id=1"))
        total, simulated = map(int, sql("SELECT count(*),count(*) FILTER (WHERE simulated) FROM work").split("|"))
        if total != 10000 or simulated != total:
            raise RuntimeError(f"Unexpected fixture population {total}/{simulated}")
        work_id = sql("SELECT id FROM work ORDER BY id LIMIT 1")
        save("fixture.json", {"simulated": simulated, "real": total - simulated, "revision": revision, "seedReadinessMs": seed_ms})

    with server("measure", 300) as (startup_ms, app):
        cold = {"readinessMs": startup_ms, "cacheState": "Restarted API JVM; PostgreSQL and operating-system caches retained from initialization",
                "revision": revision, "requests": {}}
        for name, path in [("search", f"works?dataset=demo&size=20&revision={revision}"),
                           ("detail", f"works/{work_id}?revision={revision}"),
                           ("statistics", f"statistics?dataset=demo&revision={revision}")]:
            meta, body = probe(API + "/api/" + path)
            meta["valid"] = (meta["status"] == 200 and body.get("revision") == revision and
                             (body.get("total") == total if name == "search" else body.get("id") == work_id if name == "detail"
                              else body.get("metrics", {}).get("total") == total))
            if not meta["valid"]:
                meta["error"] = str(body.get("error", body.get("code", "unexpected response")))[:2000]
            cold["requests"][name] = meta
        save("cold.json", cold)
        env = dict(os.environ, BASE_URL=API, DATASET="demo", CONFIRM_SERVER_TEST="yes", CONCURRENCY="20",
                   DURATION_SECONDS="300", ENVIRONMENT=environment["placement"], K6_NO_USAGE_REPORT="true")
        with (OUT / "k6.log").open("w") as log:
            run = subprocess.Popen(["k6", "run", "--quiet", str(ROOT / "scripts/performance/server-load.js")],
                                   cwd=OUT, env=env, stdout=log, stderr=subprocess.STDOUT)
            try:
                start = time.monotonic()
                with (OUT / "resources.ndjson").open("w") as resources:
                    while run.poll() is None:
                        sample = {"seconds": round(time.monotonic() - start), "load": Path("/proc/loadavg").read_text().strip(),
                                  "apiAndGenerator": output("ps", "-p", f"{app.pid},{run.pid}", "-o", "pid,comm,%cpu,rss"),
                                  "databaseConnections": sql("SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()")}
                        resources.write(json.dumps(sample) + "\n")
                        resources.flush()
                        if time.monotonic() - start > 720:
                            raise TimeoutError("k6 exceeded the benchmark deadline")
                        time.sleep(10)
            finally:
                if run.poll() is None:
                    run.kill()
                    run.wait()
        if run.returncode:
            raise RuntimeError(f"k6 exited {run.returncode}; inspect the per-endpoint measurements and errors")
        summary = json.loads((OUT / "server-load-results.json").read_text())
        metrics = summary["summary"]["metrics"]
        endpoints = ("search_latency_ms", "detail_latency_ms", "statistics_latency_ms")
        if summary["canonicalWorks"] != total or summary["revision"] != revision:
            raise RuntimeError("k6 setup used a different dataset or revision")
        if any(not metrics[name]["values"]["count"] for name in endpoints):
            raise RuntimeError("Missing measured requests for an endpoint")
        if not all(item["valid"] for item in cold["requests"].values()):
            raise RuntimeError("Cold request validation failed; warm results are recorded separately")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["measure", "restore"])
    action = parser.parse_args().action
    if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("DB_URL") != "jdbc:postgresql://127.0.0.1:5432/academic_benchmark":
        raise SystemExit("Requires the dedicated GitHub Actions benchmark database")
    OUT.mkdir(parents=True, exist_ok=True)
    (measure if action == "measure" else restore)()
