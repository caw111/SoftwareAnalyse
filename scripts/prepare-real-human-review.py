"""Create a new all-real 500-case version without changing the mixed/503 baseline.

Uses only frozen local public outcome exports and source evidence. Human labels remain empty.
Abstract/full-text fields are omitted from the deliverable; original local paths and SHA remain.
"""
import argparse
from collections import Counter
import copy
import hashlib
import json
from pathlib import Path
import shutil

ROOT = Path(__file__).resolve().parents[1]
BASE = ROOT / "artifacts/review-materials/final-human-review"
INPUTS = ROOT / "artifacts/review-materials/source-inputs"
PROJECTS = ROOT / "artifacts/verification/projects-patents-2643183347"
CROSSREF = ROOT / "artifacts/verification/crossref-quality-0fc7a4c3fa"
SEED = "human-quality-real500-v3-2026-12-04"
FIELDS = ["title", "identifier", "business_date_precision", "contributors_roles_affiliations", "institution_and_field", "citation_zero_unknown", "oa_status", "provenance", "identity_and_duplicates"]
OMITTED = {"abstract", "abstracttext", "abstractsnippet", "abstractinvertedindex", "fulltext", "fulltextcontent", "rawbody", "references", "reference"}

def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()
def load(path): return json.loads(path.read_text(encoding="utf-8"))
def lines(path): return [json.loads(row) for row in path.read_text(encoding="utf-8").splitlines() if row.strip()]
def save(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

def public_metadata(value):
    if isinstance(value, list): return [public_metadata(item) for item in value]
    if not isinstance(value, dict): return value
    result = {}
    for key, item in value.items():
        normalized = key.lower().replace("_", "").replace("-", "")
        if normalized in OMITTED: continue
        if normalized in {"rawjson", "sourcerawjson", "normalizedinputjson"} and isinstance(item, str):
            item = json.loads(item)
        result[key] = public_metadata(item)
    return result

def blank(): return {"reviewer": "", "reviewedOn": "", "verdict": "", "notes": "", "fields": {key: "" for key in FIELDS}}

def exported_case(row, pool, snapshot, input_path):
    canonical = {key: value for key, value in row.items() if key not in {"sourceRawJson", "normalizedInputJson", "checksum", "detailsJson"}}
    canonical["details"] = json.loads(row["detailsJson"])
    for person in canonical["contributors"]:
        if "rawAffiliationsJson" in person: person["rawAffiliations"] = json.loads(person.pop("rawAffiliationsJson"))
    return {"id": "", "pool": pool, "type": row["type"], "reality": "real", "sourceKind": "saved-real-source-plus-public-database", "canonical": public_metadata(canonical),
        "source": public_metadata({"snapshot": snapshot, "sourceUrl": row["sourceUrl"], "sourceKey": row["sourceKey"], "sourceRecordChecksum": row["checksum"], "rawSourceMetadata": json.loads(row["sourceRawJson"]), "normalizedImportInput": json.loads(row["normalizedInputJson"]),
            "originalLocalExport": str(input_path.relative_to(ROOT)), "originalLocalExportSha256": sha(input_path), "distributionOmissions": sorted(OMITTED), "actualImportInputAvailable": True}), "labels": blank()}

def main(capture_name, destination):
    if destination.exists(): raise FileExistsError("Sample set version already exists; choose another output directory instead of overwriting labels or evidence")
    baseline = load(BASE / "review-data.json")
    assert len(baseline["quality"]) == 500 and len(baseline["queries"]) == 50
    capture_dir = BASE / "evidence/captures" / capture_name
    capture = {row["queryId"]: row for row in lines(capture_dir / "system-query-responses.jsonl")}
    assert len(capture) == 50
    evidence = destination / "evidence"; evidence.mkdir(parents=True)
    sources = {}
    def copy_public(original, name=None):
        name = name or original.name; target = evidence / name
        if original.suffix.lower() in {".json", ".ndjson", ".jsonl"}:
            if original.suffix.lower() in {".ndjson", ".jsonl"}:
                rows = [public_metadata(row) for row in lines(original)]
                target.write_text("\n".join(json.dumps(row, ensure_ascii=False) for row in rows) + "\n", encoding="utf-8")
            else: save(target, public_metadata(load(original)))
        else: shutil.copyfile(original, target)
        sources[str(original.relative_to(ROOT))] = {"originalSha256": sha(original), "packagedPath": "evidence/" + name, "packagedSha256": sha(target), "metadataRedactionApplied": original.suffix.lower() in {".json", ".jsonl", ".ndjson"}}
        return "evidence/" + name
    for name in ("most-natural-science-2020.html", "most-natural-science-2023.html", "most-verification.json", "openalex-source-page-1.json", "openalex-source-page-2.json", "openalex-public-outcomes.ndjson", "openalex-verification.json", "most-public-outcomes.ndjson"):
        copy_public(BASE / "evidence" / name)
    copy_public(PROJECTS / "nsfc-life-key-2019.html")
    copy_public(PROJECTS / "cnipa-25-gold-2025.pdf")
    copy_public(PROJECTS / "report.json", "projects-patents-report.json")
    copy_public(CROSSREF / "report.json", "crossref-report.json")
    for page in range(1, 7): copy_public(CROSSREF / f"crossref-page-{page}.json")
    extra_path = INPUTS / "projects-patents-public-outcomes.ndjson"
    extra = lines(extra_path)
    assert Counter(row["type"] for row in extra) == {"PROJECT": 115, "PATENT": 30}
    extra_snapshot = copy_public(extra_path)
    crossref_path = INPUTS / "crossref-public-outcomes.ndjson"
    crossref = lines(crossref_path)
    assert len(crossref) == 270 and all(row["type"] == "PAPER" and row["simulated"] is False for row in crossref)
    ordered = sorted(crossref, key=lambda row: (hashlib.sha256((SEED + "\0" + row["sourceKey"]).encode("utf-8")).hexdigest(), row["sourceKey"]))
    selection = [{"id": row["id"], "sourceKey": row["sourceKey"], "sha256Order": hashlib.sha256((SEED + "\0" + row["sourceKey"]).encode("utf-8")).hexdigest(), "selected": index < 256} for index, row in enumerate(ordered)]
    save(destination / "crossref-selection-270-to-256.json", {"seed": SEED, "rule": "ascending SHA256(seed + NUL + sourceKey), keep first 256; no correctness/score-based exclusion", "population": 270, "selected": 256, "rows": selection})
    crossref_snapshot = copy_public(crossref_path)
    cases = [exported_case(copy.deepcopy(row), "Crossref TSE 2020–2025", crossref_snapshot, crossref_path) for row in ordered[:256]]
    cases += [public_metadata(copy.deepcopy(case)) for case in baseline["quality"] if case["pool"].startswith("OpenAlex")]
    for row in extra:
        pool = "NSFC 生命科学部重点项目 2019" if row["type"] == "PROJECT" else "CNIPA 第25届专利金奖名单 2025"
        case = exported_case(copy.deepcopy(row), pool, extra_snapshot, extra_path)
        case["source"]["originalDocument"] = "evidence/nsfc-life-key-2019.html" if row["type"] == "PROJECT" else "evidence/cnipa-25-gold-2025.pdf"
        case["source"]["interpretationBoundary"] = "科学部编号按来源保留，不自动称NSFC批准号；资助年度2019不由网页发布日期替代。" if row["type"] == "PROJECT" else "这是专利金奖清单；未知授权日期/当前法律状态保持未知，名单发布日期不等于授权日期。"
        cases.append(case)
    cases += [public_metadata(copy.deepcopy(case)) for case in baseline["quality"] if case["pool"].startswith("MOST")]
    for index, case in enumerate(cases, 1): case["id"] = f"V3-Q{index:03d}"; case["labels"] = blank()
    assert len(cases) == len({case["canonical"]["id"] for case in cases}) == 500
    assert all(case["reality"] == "real" and case["canonical"]["simulated"] is False for case in cases)
    queries = public_metadata(copy.deepcopy(baseline["queries"]))
    exact_cases = []
    for query in queries:
        observation = capture[query["id"]]
        assert observation["requestParameters"] == dict(query["parameters"], page=0, size=10), "Frozen request changed"
        supplemental = query["candidates"]
        query["candidates"] = [{"document": public_metadata(row), "systemRank": rank, "labels": {"observedSystemRank": "", "relevance": "", "reason": ""}} for rank, row in enumerate(observation["response"].get("items", []), 1)]
        present = set(observation["orderedIds"])
        for candidate in supplemental:
            if candidate["document"]["id"] not in present: query["candidates"].append({"document": candidate["document"], "systemRank": None, "labels": {"observedSystemRank": "", "relevance": "", "reason": ""}})
        query["systemResponse"] = public_metadata(observation); query["rankingEvidenceAvailable"] = observation["httpStatus"] == 200
        query["labels"] = {"reviewer": "", "reviewedOn": "", "verdict": "", "notes": "", "observedHttpStatus": "", "observedSystemIds": "", "observedTotal": ""}
        if query.get("exactIdentifierOracle"):
            expected = query["exactIdentifierOracle"]["expectedTargetIds"]; ids = observation["orderedIds"]
            ranks = {target: ids.index(target) + 1 if target in ids else None for target in expected}
            exact_cases.append({"queryId": query["id"], "databaseScope": observation["databaseScope"], "dataset": query["parameters"]["dataset"], "query": query["parameters"]["q"], "expectedTargetIds": expected, "httpStatus": observation["httpStatus"], "orderedIds": ids, "targetRanks": ranks, "hitAt1": observation["httpStatus"] == 200 and all(rank == 1 for rank in ranks.values())})
    def summary(rows):
        n = len(rows); successes = sum(row["httpStatus"] == 200 for row in rows); hits = sum(row["hitAt1"] for row in rows)
        return {"denominatorAllFrozenExistingTargets": n, "http200Denominator": successes, "non200Count": n-successes, "hitAt1Numerator": hits, "hitAt1IncludingErrors": hits/n if n else None, "hitAt1ConditionalOn200": hits/successes if successes else None}
    exact = {"captureName": capture_name, "kind": "mechanical ID comparison, separate from human cleaning/relevance", "all": summary(exact_cases), "byScope": {scope: summary([row for row in exact_cases if row["databaseScope"] == scope]) for scope in ("simulation", "MOST", "OpenAlex")}, "cases": exact_cases}
    assert len(exact_cases) == 12
    comparison = destination / "comparison"; comparison.mkdir()
    save(comparison / "baseline-503-automatic-exact-id-audit.json", load(BASE / "automatic-exact-id-audit.json"))
    save(comparison / "baseline-503-query-responses-metadata-only.json", public_metadata(lines(BASE / "evidence/captures/baseline-503/system-query-responses.jsonl")))
    save(comparison / "baseline-mixed500-manifest.json", load(BASE / "manifest.json"))
    request_equal = all(a["parameters"] == b["parameters"] for a,b in zip(queries, baseline["queries"]))
    assert request_equal
    packaged_responses = copy_public(capture_dir / "system-query-responses.jsonl", "system-query-responses-metadata-only.jsonl")
    copy_public(capture_dir / "query-capture-manifest.json", "query-capture-manifest.json")
    manifest = {"schema": "human-review-v3-real500", "sampleSet": "real500-v3", "captureName": capture_name, "seed": SEED, "catalogSha256": baseline["manifest"]["catalogSha256"], "sourceFiles": sources,
        "quality": {"total": 500, "real": 500, "synthetic": 0, "sourceStrata": dict(Counter(case["pool"] for case in cases)), "typeStrata": dict(Counter(case["type"] for case in cases)), "allHumanLabelsBlank": True},
        "relevance": {"queries": 50, "candidates": sum(len(query["candidates"]) for query in queries), "requestsIdenticalToBaseline": request_equal, "httpStatuses": dict(Counter(str(row["httpStatus"]) for row in capture.values())), "allHumanLabelsBlank": True},
        "automaticExactIdentifierAudit": exact["all"], "distributionPolicy": {"omittedFields": sorted(OMITTED), "noDatabaseOrCredentials": True, "originalsRemainAtLocalPathsWithHashes": True},
        "limitations": ["SRS要求分类型/来源抽样500条人工标注，未强制全部真实；此新版恰好全真实，不自动代表人工正确率已达99%。", "Crossref来自单一期刊/限定年份270条中固定种子取256；各类来源为便利样本/现存清单，不外推所有期刊、来源或异常情况。", "五个提供方/六个来源层分母分别报告：Crossref256、OpenAlex4、MOST2020 46、MOST2023 49、NSFC115、CNIPA30。", "50查询数据范围仍是原模拟版本50/MOST版本6/OpenAlex版本2三个冻结库，未为新增质量样本改查询。", "摘要、全文及参考列表从分发版剔除，本机原始证据与SHA保留；本次人工字段不据剔除内容评阅摘要/全文正确性。", "机器精确标识命中核对与人工清洗正确率/相关度分别报告；所有人工人名、日期、评分和判定仍空白。"]}
    data = {"manifest": manifest, "quality": cases, "queries": queries}
    save(destination / "manifest.json", manifest); save(destination / "review-data.json", data); save(destination / "queries-50.json", queries); save(destination / "automatic-exact-id-audit.json", exact)
    (destination / "quality-500.jsonl").write_text("\n".join(json.dumps(case, ensure_ascii=False) for case in cases)+"\n", encoding="utf-8")
    save(destination / "labels-template.json", {"schema": manifest["schema"], "captureName": capture_name, "catalogSha256": manifest["catalogSha256"], "quality": {case["id"]: case["labels"] for case in cases}, "queries": {query["id"]: {**query["labels"], "candidates": {candidate["document"]["id"]: candidate["labels"] for candidate in query["candidates"]}} for query in queries}})
    template = (ROOT / "scripts/human-review-template.html").read_text(encoding="utf-8").replace("真实 99 例 + 模拟 401 例", "真实 500 例 + 模拟 0 例").replace("完整真实HTTP响应（含错误）", "真实HTTP响应题录版（含错误；摘要/全文未分发）")
    (destination / "index.html").write_text(template.replace("/* REVIEW_DATA */", "const DATA = " + json.dumps(data, ensure_ascii=False).replace("</", "<\\/") + ";"), encoding="utf-8")
    readme = f"""# 全真实500例人工评阅 · 新样本集 real500-v3

打开index.html离线填写，或使用JSONL/标签模板。所有人工标签、人名和日期为空；页面可保存本机草稿、导入/导出JSON，进度不等于通过率。旧混合500和503运行保持原目录/ZIP，不覆盖。

## 质量分母与证据
真实500、模拟0：Crossref256 + OpenAlex4 = 论文260；CNIPA专利30；NSFC项目115；MOST获奖95（2020年度46，2023年度49）。Crossref为单一期刊2020–2025现有270条中按SHA256(seed+NUL+sourceKey)排序，固定种子{SEED}取前256，全部270的选择序列与未入选14条在crossref-selection-270-to-256.json；不按正确/错误筛掉记录。

各例有原始来源元数据、实际保存的导入输入、规范化输入/公开成果与贡献者。NSFC原HTML和CNIPA名单PDF原字节均随包；MOST保存HTML、OpenAlex两页JSON、Crossref6页JSON及各来源报告随包。为遵守题录用途，分发JSON移除摘要/全文/参考列表，保留原本机文件路径、原SHA及裁剪后SHA；JSON标注为metadata-only，不冒称与原始响应字节一致。没有下载论文全文、读凭据、外采或分发数据库。

重点核对：日期含义/精度与0/未知；NSFC科学部编号不能自动称批准号，2019资助年不等于2020网页日期；CNIPA金奖清单不能补造授权日或推断当前法律状态；MOST奖项年度不由公告日期代替；来源作者/机构没有匹配证据时保留未识别，不猜人物ID。

## 查询及自动机械核对
50组请求参数与旧基线逐一相等，仍对模拟目录版本50、MOST隔离目录版本6、OpenAlex隔离目录版本2执行，未改为新增质量样本。当前运行{capture_name}，状态统计{json.dumps(manifest['relevance']['httpStatuses'],ensure_ascii=False)}；实际顺序、状态及错误保存在{packaged_responses}，人工相关度空白。机器精确标识核对：{json.dumps(exact['all'],ensure_ascii=False)}，分来源/数据集分母和12组预期ID/实际顺序/目标排名详见automatic-exact-id-audit.json。错误在全体分母中，不用只统计200的条件比例替代总体。

comparison/保留503基线响应的元数据版、原混合样本分布和原精确ID结果供对比。原始未裁剪字节在本机既有基线目录，历史ZIP保持原样；此包不公开分发可能的摘要/全文。

## 人工结论仍待填写
SRS要求分类型/来源抽样500条人工标注≥99%，没有强制500条全真实。本次恰好准备全真实500，但没有替人评判，不能据采集成功或机器ID命中称人工质量已达标。按每来源/类型报告适用分母，证据不足和不适用单列；本包便利样本不代表全部来源、期刊、年份或异常输入。不删除坏样本制造比例。

## 复现与冻结
只读导出脚本scripts/ReviewEvidenceExport.java（public work/source_record/source_head/contributor白名单，ACCESS_MODE_DATA=r）；Crossref270用--crossref-270，项目专利用--projects-patents。50请求复验用scripts/capture-review-system-results.py --capture-name NEW_NAME（拒绝覆盖）；新包用python scripts/prepare-real-human-review.py --capture-name {capture_name} --output NEW_DIRECTORY（拒绝覆盖）。源文件SHA、JAR SHA、数据库前后SHA均在manifest及query-capture-manifest中。runtime测试数据库和JAR不属于交付包。
"""
    (destination / "README.md").write_text(readme, encoding="utf-8")
    print(json.dumps({"output": str(destination), "quality": manifest["quality"], "relevance": manifest["relevance"], "exactIds": exact["all"]}, ensure_ascii=True))

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--capture-name", required=True)
    parser.add_argument("--output", type=Path, default=ROOT / "artifacts/review-materials/final-human-review-real500-v3")
    args = parser.parse_args(); main(args.capture_name, args.output.resolve())
