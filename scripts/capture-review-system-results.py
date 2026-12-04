"""Capture one ordinary loopback /api/works response per review query on isolated database copies.

No credential lookup, authorization header, source request, crawl START, concurrency or load test.
Only the supplied public queries run. Original evidence databases are byte-hashed before/after.
"""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import time
import re
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/review-materials/final-human-review"
RUNTIME = ROOT / "artifacts/review-materials/runtime"
SOURCES = {
    "simulation": ROOT / "artifacts/verification/catalog-10k/catalog.mv.db",
    "MOST": ROOT / "artifacts/verification/most-batches-34d280486a/catalog.mv.db",
    "OpenAlex": ROOT / "artifacts/verification/openalex-live-04cf269782f8/catalog.mv.db",
}

def digest(path):
    sha = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""): sha.update(block)
    return sha.hexdigest()

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args): return None

def main(java, jar, port, capture_name):
    if not re.fullmatch(r"[a-zA-Z0-9_-]{1,80}", capture_name): raise ValueError("Invalid capture name")
    capture_dir = OUT / "evidence/captures" / capture_name
    if capture_dir.exists(): raise FileExistsError("Capture already exists; choose a new run name, never overwrite earlier errors")
    capture_dir.mkdir(parents=True)
    queries = json.loads((OUT / "queries-50.json").read_text(encoding="utf-8"))
    assert len(queries) == 50
    for value in (port, port + 1):
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", value))
    RUNTIME.mkdir(parents=True, exist_ok=True)
    archive = RUNTIME / "capture-jars"; archive.mkdir(exist_ok=True)
    runtime_jar = archive / (capture_name + ".jar"); shutil.copyfile(jar, runtime_jar)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    response_file = capture_dir / "system-query-responses.jsonl"
    captured = []
    hashes = {scope: {"beforeSha256": digest(source), "file": str(source.relative_to(ROOT))} for scope, source in SOURCES.items()}
    safe_environment = {key: os.environ[key] for key in ("SYSTEMROOT", "WINDIR", "PATH", "TEMP", "TMP") if key in os.environ}
    for scope, source in SOURCES.items():
        folder = RUNTIME / scope; folder.mkdir(parents=True, exist_ok=True)
        db = folder / "catalog.mv.db"; shutil.copyfile(source, db)
        url = "jdbc:h2:file:" + str(db.with_suffix("").with_suffix("")).replace("\\", "/") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR"
        command = [str(java), "-Dfile.encoding=UTF-8", "-Xms128m", "-Xmx512m", "-jar", str(runtime_jar),
            "--spring.config.location=classpath:/application.yml", "--spring.main.banner-mode=off", "--logging.level.root=WARN",
            "--server.address=127.0.0.1", f"--server.port={port}", "--management.server.address=127.0.0.1", f"--management.server.port={port+1}",
            "--spring.datasource.url=" + url, "--spring.datasource.username=sa", "--spring.datasource.password=",
            "--app.demo=true", "--app.demo-count=0", "--app.admin-password=", "--app.crawl.openalex-api-key=", "--app.crawl.contact-email=",
            "--app.crawl.worker-enabled=false", "--app.crawl.precheck-enabled=false", "--app.statistics.worker-enabled=false"]
        with (folder / "api.log").open("wb") as log:
            process = subprocess.Popen(command, cwd=folder, stdout=log, stderr=subprocess.STDOUT, env=safe_environment, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            try:
                deadline = time.monotonic() + 70
                while True:
                    if process.poll() is not None: raise RuntimeError(f"Isolated {scope} API exited; see runtime/{scope}/api.log")
                    try:
                        with opener.open(f"http://127.0.0.1:{port}/api/reference", timeout=2) as response:
                            if response.status == 200: break
                    except (OSError, urllib.error.URLError): pass
                    if time.monotonic() > deadline: raise TimeoutError(f"Isolated {scope} API not ready")
                    time.sleep(.5)
                selected = [query for query in queries if ("simulation" if query["parameters"]["dataset"] == "demo" else "MOST" if query["parameters"]["revision"] == 6 else "OpenAlex") == scope]
                for query in selected:
                    parameters = dict(query["parameters"], page=0, size=10)
                    target = f"http://127.0.0.1:{port}/api/works?" + urllib.parse.urlencode(parameters, doseq=True)
                    request = urllib.request.Request(target, headers={"Accept": "application/json"})
                    try:
                        with opener.open(request, timeout=25) as response:
                            status, raw = response.status, response.read().decode("utf-8")
                    except urllib.error.HTTPError as error:
                        status, raw = error.code, error.read().decode("utf-8")
                    except (OSError, urllib.error.URLError) as error:
                        status, raw = None, json.dumps({"captureError": type(error).__name__, "message": str(error)})
                    try: body = json.loads(raw)
                    except ValueError: body = {"unparsedBody": raw}
                    captured.append({"queryId": query["id"], "databaseScope": scope, "requestParameters": parameters, "requestUrl": target,
                        "httpStatus": status, "capturedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(), "response": body,
                        "orderedIds": [item["id"] for item in body.get("items", [])], "runtimeJarSha256": digest(runtime_jar)})
                    response_file.write_text("\n".join(json.dumps(item, ensure_ascii=False) for item in captured) + "\n", encoding="utf-8")
                    print(query["id"], scope, status, len(body.get("items", [])), flush=True)
            finally:
                process.terminate()
                try: process.wait(timeout=25)
                except subprocess.TimeoutExpired: process.kill(); process.wait(timeout=5)
                log.flush(); shutil.copyfile(folder / "api.log", capture_dir / (scope + "-api.log"))
        hashes[scope]["afterSha256"] = digest(source)
        assert hashes[scope]["beforeSha256"] == hashes[scope]["afterSha256"], "Original evidence database changed"
    assert len(captured) == len({row["queryId"] for row in captured}) == 50
    (capture_dir / "query-capture-manifest.json").write_text(json.dumps({"captureName": capture_name, "api": "isolated loopback copies; no source access", "requests": 50, "concurrency": 1, "sourceDatabaseHashes": hashes, "runtimeJarSha256": digest(runtime_jar)}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, required=True)
    parser.add_argument("--jar", type=Path, default=ROOT / "backend/build/libs/academic-platform-api.jar")
    parser.add_argument("--port", type=int, default=18767)
    parser.add_argument("--capture-name", required=True)
    args = parser.parse_args(); main(args.java.resolve(), args.jar.resolve(), args.port, args.capture_name)
