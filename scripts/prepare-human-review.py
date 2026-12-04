"""Build offline, unlabelled human-review material from explicitly listed local public evidence.

No HTTP, environment/credential reads, database writes, load tests or automatic human judgments.
MOST export: run ReviewEvidenceExport.java first against its fixed evidence database in read-only mode.
"""
from __future__ import annotations
import argparse
from collections import Counter
import hashlib
import html
from html.parser import HTMLParser
import json
from pathlib import Path
import re
import shutil
import unicodedata

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/review-materials/final-human-review"
CATALOG = ROOT / "artifacts/verification/catalog-10k/catalog.ndjson"
EXPECTED = "afd4d4f0ddc3e8e651bad98379064398f9fb1734ec410ec861d007c9dedc1c8d"
MOST = ROOT / "artifacts/verification/most-batches-34d280486a"
OPENALEX = ROOT / "artifacts/verification/openalex-live-04cf269782f8"
SEED = "final-human-review-v1-2026-12-04"
CAPTURE_NAME = "baseline-503"
FIELDS = ["title", "identifier", "business_date_precision", "contributors_roles_affiliations", "institution_and_field", "citation_zero_unknown", "oa_status", "provenance", "identity_and_duplicates"]
BLANK = {"reviewer": "", "reviewedOn": "", "verdict": "", "notes": ""}

def dump(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def fixed_order(rows):
    return sorted(rows, key=lambda r: hashlib.sha256((SEED + r["id"]).encode()).hexdigest())

def norm(value):
    return re.sub(r"\s+", " ", unicodedata.normalize("NFC", value)).strip()

class TableRows(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.rows, self.row, self.cell = [], None, None
    def handle_starttag(self, tag, attrs):
        if tag == "tr": self.row = []
        if tag in ("td", "th") and self.row is not None: self.cell = []
        if tag == "br" and self.cell is not None: self.cell.append("\n")
    def handle_endtag(self, tag):
        if tag == "p" and self.cell is not None: self.cell.append("\n")
        if tag in ("td", "th") and self.cell is not None:
            self.row.append("".join(self.cell).strip()); self.cell = None
        if tag == "tr" and self.row is not None:
            self.rows.append(self.row); self.row = None
    def handle_data(self, data):
        if self.cell is not None: self.cell.append(data)

def build(expected):
    raw_catalog = CATALOG.read_bytes()
    if hashlib.sha256(raw_catalog).hexdigest() != expected:
        raise ValueError("Catalog hash differs; wait for the fixed export instead of sampling an in-progress file.")
    catalog = [json.loads(line) for line in raw_catalog.decode("utf-8").splitlines() if line.strip()]
    assert len(catalog) == len({r["id"] for r in catalog}) == 10000
    assert all(r.get("simulated") is True for r in catalog)
    assert Counter(r["type"] for r in catalog) == {"PAPER": 6250, "PATENT": 1250, "PROJECT": 1250, "AWARD": 1250}
    assert all(1 <= r["contentRevision"] <= 50 for r in catalog)
    evidence = OUT / "evidence"; evidence.mkdir(parents=True, exist_ok=True)
    simulated_inputs_path = evidence / "simulation-public-inputs.ndjson"
    simulated_inputs = {row["id"]: row for row in (json.loads(line) for line in simulated_inputs_path.read_text(encoding="utf-8").splitlines() if line.strip())}
    assert len(simulated_inputs) == 401
    most_path = evidence / "most-public-outcomes.ndjson"
    most = [json.loads(line) for line in most_path.read_text(encoding="utf-8").splitlines() if line.strip()]
    assert len(most) == len({r["id"] for r in most}) == 95 and all(not r["simulated"] for r in most)
    source_files = {str(CATALOG.relative_to(ROOT)): {"sha256": expected, "rows": 10000}, str(most_path.relative_to(ROOT)): {"sha256": digest(most_path), "rows": 95}, str(simulated_inputs_path.relative_to(ROOT)): {"sha256": digest(simulated_inputs_path), "rows": 401}}
    html_rows = {}
    for year in (2020, 2023):
        original = MOST / f"most-natural-science-{year}.html"
        destination = evidence / original.name; shutil.copyfile(original, destination)
        parser = TableRows(); parser.feed(original.read_text(encoding="utf-8"))
        html_rows[year] = {norm(row[1]): row for row in parser.rows if len(row) == 5 and re.fullmatch(r"Z-\d{3}-\d-\d{2}", norm(row[1]))}
        assert len(html_rows[year]) == (46 if year == 2020 else 49)
        source_files[str(original.relative_to(ROOT))] = {"sha256": digest(original), "rows": len(html_rows[year]), "kind": "saved HTML text; not asserted byte-identical to the network body"}
    for filename in ("verification.json", "public-catalog.json", "source-page-1.json", "source-page-2.json"):
        original = OPENALEX / filename; shutil.copyfile(original, evidence / ("openalex-" + filename))
        source_files[str(original.relative_to(ROOT))] = {"sha256": digest(original)}
    shutil.copyfile(MOST / "verification.json", evidence / "most-verification.json")
    oa = json.loads((OPENALEX / "public-catalog.json").read_text(encoding="utf-8"))["items"]
    assert len(oa) == 4 and all(r["simulated"] is False for r in oa)
    oa_output_path = evidence / "openalex-public-outcomes.ndjson"
    oa_outputs = {row["id"]: row for row in (json.loads(line) for line in oa_output_path.read_text(encoding="utf-8").splitlines() if line.strip())}
    assert len(oa_outputs) == 4
    source_files[str(oa_output_path.relative_to(ROOT))] = {"sha256": digest(oa_output_path), "rows": 4}
    oa_raw = {}
    for page in (1, 2):
        envelope = json.loads((OPENALEX / f"source-page-{page}.json").read_text(encoding="utf-8"))
        body = json.loads(envelope["rawJson"])
        assert len(body["results"]) == 2
        for row in body["results"]:
            key = (row.get("doi") or "").lower().removeprefix("https://doi.org/")
            oa_raw[key] = {"raw": row, "page": page, "requestUrl": envelope["requestUrl"], "responseChecksum": envelope["responseChecksum"]}
    cases = []
    for kind, n in (("PAPER", 101), ("PATENT", 100), ("PROJECT", 100), ("AWARD", 100)):
        for row in fixed_order([r for r in catalog if r["type"] == kind])[:n]:
            number = int(re.search(r" · (\d{5})$", row["title"])[1])
            imported = simulated_inputs[row["id"]]
            cases.append({"id": f"Q{len(cases)+1:03d}", "pool": "课程模拟数据 v1", "type": kind, "reality": "synthetic", "sourceKind": "actual-synthetic-import-input-plus-public-output", "canonical": row,
                "source": {"description": "source_record保存的实际模拟导入输入与公开输出；不是外部真实科研来源。Bootstrap未传rawPayload时raw_json保存当时WorkInput，并非本脚本重构。", "catalogFile": str(CATALOG.relative_to(ROOT)), "sha256": expected, "recordId": row["id"], "generatorOrdinal": number, "sourceKey": imported["sourceKey"], "sourceRecordChecksum": imported["checksum"], "snapshot": "evidence/simulation-public-inputs.ndjson", "rawImportInput": json.loads(imported["sourceRawJson"]), "normalizedImportInput": json.loads(imported["normalizedInputJson"]), "actualImportInputAvailable": True}, "labels": dict(BLANK, fields={field: "" for field in FIELDS})})
    for row in most:
        raw = json.loads(row["sourceRawJson"]); parsed = json.loads(row["normalizedInputJson"])
        year = int(raw["batchId"].rsplit("-", 1)[1]); original_cells = html_rows[year][row["identifier"]]
        canonical = {key: value for key, value in row.items() if key not in ("sourceRawJson", "normalizedInputJson", "checksum")}
        canonical["details"] = json.loads(canonical.pop("detailsJson"))
        for person in canonical["contributors"]: person["rawAffiliations"] = json.loads(person.pop("rawAffiliationsJson"))
        cases.append({"id": f"Q{len(cases)+1:03d}", "pool": f"MOST {year}", "type": "AWARD", "reality": "real", "sourceKind": "saved-html-plus-public-database",
            "canonical": canonical, "source": {"snapshot": f"evidence/most-natural-science-{year}.html", "sourceUrl": row["sourceUrl"], "batchId": raw["batchId"], "sourceKey": row["sourceKey"], "sourceRowIdentifier": row["identifier"], "independentlyReadHtmlCells": original_cells, "parserPreservedCells": raw["cells"], "parserPreservedRowHtml": raw.get("rowHtml", ""), "normalizedInput": parsed, "sourceRecordChecksum": row["checksum"], "independentRawInputAvailable": True}, "labels": dict(BLANK, fields={field: "" for field in FIELDS})})
    for row in sorted(oa, key=lambda row: row["doi"]):
        raw = oa_raw[row["doi"].lower().removeprefix("https://doi.org/")]
        exported = oa_outputs[row["id"]]
        canonical = {key: value for key, value in exported.items() if key not in ("sourceRawJson", "normalizedInputJson", "checksum")}
        canonical["details"] = json.loads(canonical.pop("detailsJson"))
        for person in canonical["contributors"]: person["rawAffiliations"] = json.loads(person.pop("rawAffiliationsJson"))
        cases.append({"id": f"Q{len(cases)+1:03d}", "pool": "OpenAlex 两页实采", "type": "PAPER", "reality": "real", "sourceKind": "saved-json-plus-public-database", "canonical": canonical,
            "source": {**raw, "snapshot": f"evidence/openalex-source-page-{raw['page']}.json", "publishedSearchOutput": row, "normalizedImportInput": json.loads(exported["normalizedInputJson"]), "publicOutputSnapshot": "evidence/openalex-public-outcomes.ndjson", "independentRawInputAvailable": True}, "labels": dict(BLANK, fields={field: "" for field in FIELDS})})
    assert len(cases) == 500 and len({case["canonical"]["id"] for case in cases}) == 500
    queries = []
    def add_query(pool, purpose, parameters, targets):
        ordered = targets + [row for row in fixed_order(pool) if row["id"] not in {t["id"] for t in targets}]
        candidates = ordered[:10]
        needle = str(parameters.get("q", "")).lower().removeprefix("https://doi.org/")
        expected_ids = [row["id"] for row in targets if needle and needle in {str(row.get("doi") or "").lower().removeprefix("https://doi.org/"), str(row.get("identifier") or "").lower()}]
        queries.append({"id": f"R{len(queries)+1:02d}", "purpose": purpose, "parameters": parameters, "candidateOrder": "offline target-enriched pool; not the product ranking", "rankingEvidenceAvailable": False,
            "exactIdentifierOracle": {"expectedTargetIds": expected_ids, "origin": "target IDs and identifiers from frozen local public outcome evidence, independent of the captured search result"} if expected_ids else None,
            "candidates": [{"document": row, "labels": {"observedSystemRank": "", "relevance": "", "reason": ""}} for row in candidates], "labels": dict(BLANK, observedHttpStatus="", observedSystemIds="", observedTotal="")})
    for kind in ("PAPER", "PATENT", "PROJECT", "AWARD"):
        pool = fixed_order([row for row in catalog if row["type"] == kind]); target = pool[0]
        identified = next(row for row in pool if row.get("contributors")); p = identified["contributors"][0]
        base = {"dataset": "demo", "revision": 50, "type": kind}
        ident = target.get("doi") or target.get("identifier")
        specialized = {"PAPER": {"oa": target["oaStatus"]}, "PATENT": {"patentNumber": ident}, "PROJECT": {"projectNumber": ident}, "AWARD": {"awardAuthority": target["authority"]}}[kind]
        configurations = [
            ("题名主题与近似题名区分", {"q": target["title"].split(" · ")[0]}, [target]),
            ("空关键词及类型范围", {"q": ""}, [target]),
            ("精确标识与前导零核对", {"q": ident}, [target]),
            ("姓名检索与同名独立人物辨认", {"q": p["name"]}, [identified]),
            ("同一贡献者的发生时机构", {"scholar": p["scholarId"], "institution": p["institutionId"], "institutionScope": "same_contribution"}, [identified]),
            ("任意贡献交集与多人条件", {"scholar": [person["scholarId"] for person in identified["contributors"]], "institution": p["institutionId"], "institutionScope": "any_contribution"}, [identified]),
            ("类型专属字段与业务年份/未知年份处理", {"from": 2021, "to": 2025, "sort": "year"} | specialized, [target]),
            ("不存在标识的处理（人工记录实际系统响应）", {"q": "manual-review-not-present-" + kind.lower()}, [target]),
            ("错误年份的校验（人工记录实际系统响应；不是相关度排名题）", {"from": 9999}, []),
        ]
        for purpose, parameters, targets in configurations: add_query(pool, purpose, base | parameters, targets)
    for year in (2020, 2023):
        pool = [case["canonical"] for case in cases if case["pool"] == f"MOST {year}"]
        for index in range(5):
            target = pool[index]
            parameters = {"dataset": "real", "revision": 6, "type": "AWARD", "q": target["title"] if index % 2 == 0 else target["identifier"], "from": year, "to": year}
            add_query(pool, f"MOST {year} 已保存公告的题名/编号及奖励年度核对", parameters, [target])
    for target in sorted(oa, key=lambda row: row["doi"]): add_query(oa, "OpenAlex 四条真实记录内的精确DOI和候选相关度", {"dataset": "real", "revision": 2, "type": "PAPER", "q": target["doi"]}, [target])
    assert len(queries) == 50
    capture_path = evidence / "captures" / CAPTURE_NAME / "system-query-responses.jsonl"
    captured = {row["queryId"]: row for row in (json.loads(line) for line in capture_path.read_text(encoding="utf-8").splitlines() if line.strip())}
    assert len(captured) == 50 and set(captured) == {query["id"] for query in queries}
    for query in queries:
        observation = captured[query["id"]]
        expected_parameters = dict(query["parameters"], page=0, size=10)
        assert observation["requestParameters"] == expected_parameters, "Query changed after actual response capture"
        actual = observation["response"].get("items", [])
        assert [row["id"] for row in actual] == observation["orderedIds"]
        supplemental = query["candidates"]
        query["candidates"] = [{"document": row, "systemRank": rank, "labels": {"observedSystemRank": "", "relevance": "", "reason": ""}} for rank, row in enumerate(actual, 1)]
        observed_ids = set(observation["orderedIds"])
        for candidate in supplemental:
            if candidate["document"]["id"] not in observed_ids:
                query["candidates"].append(dict(candidate, systemRank=None))
        query["systemResponse"] = observation
        query["candidateOrder"] = "actual product top-10 in observed order, followed by unreturned supplementary review documents"
        query["rankingEvidenceAvailable"] = observation["httpStatus"] == 200
    for path in (capture_path, capture_path.parent / "query-capture-manifest.json"):
        source_files[str(path.relative_to(ROOT))] = {"sha256": digest(path)}
    exact_cases = []
    for query in queries:
        if not query["exactIdentifierOracle"]: continue
        observation = query["systemResponse"]; ids = observation["orderedIds"]; expected_ids = query["exactIdentifierOracle"]["expectedTargetIds"]
        ranks = {target: ids.index(target) + 1 if target in ids else None for target in expected_ids}
        exact_cases.append({"queryId": query["id"], "dataset": query["parameters"]["dataset"], "databaseScope": observation["databaseScope"], "type": query["parameters"]["type"],
            "query": query["parameters"]["q"], "expectedTargetIds": expected_ids, "httpStatus": observation["httpStatus"], "orderedIds": ids, "targetRanks": ranks,
            "hitAt1": observation["httpStatus"] == 200 and bool(ids) and all(rank == 1 for rank in ranks.values()),
            "hitInReturnedTop10": observation["httpStatus"] == 200 and all(rank is not None for rank in ranks.values()),
            "responseRevision": observation["response"].get("revision"), "expectedRevision": query["parameters"]["revision"]})
    def exact_summary(rows):
        denominator = len(rows); successes = sum(row["httpStatus"] == 200 for row in rows); hits = sum(row["hitAt1"] for row in rows)
        return {"denominatorAllFrozenExistingTargets": denominator, "http200Denominator": successes, "non200Count": denominator - successes, "hitAt1Numerator": hits, "hitAt1IncludingErrors": hits / denominator if denominator else None, "hitAt1ConditionalOn200": hits / successes if successes else None}
    exact_audit = {"captureName": CAPTURE_NAME, "judgmentKind": "mechanical frozen-identifier/ID comparison; not human cleaning correctness or relevance judgment", "rawResponsesSha256": digest(capture_path), "all": exact_summary(exact_cases),
        "byScope": {scope: exact_summary([row for row in exact_cases if row["databaseScope"] == scope]) for scope in ("simulation", "MOST", "OpenAlex")}, "cases": exact_cases}
    assert len(exact_cases) == 12
    dump(OUT / "automatic-exact-id-audit.json", exact_audit)
    # The invalid-year cases still carry a review pool, never an invented API response or ranking.
    for query in queries:
        assert query["labels"]["verdict"] == ""
        assert len({item["document"]["id"] for item in query["candidates"]}) == len(query["candidates"])
        assert all(value == "" for candidate in query["candidates"] for value in candidate["labels"].values())
    manifest = {"schema": "human-review-v2-system-responses", "captureName": CAPTURE_NAME, "seed": SEED, "catalogSha256": expected, "sourceFiles": source_files,
        "population": {"simulation": 10000, "simulationTypes": dict(Counter(row["type"] for row in catalog)), "MOST2020": 46, "MOST2023": 49, "OpenAlex": 4},
        "quality": {"total": 500, "sourceStrata": dict(Counter(case["pool"] for case in cases)), "typeStrata": dict(Counter(case["type"] for case in cases)), "real": 99, "synthetic": 401},
        "relevance": {"queries": 50, "candidates": sum(len(query["candidates"]) for query in queries), "systemRequestsCaptured": 50, "rankingsCaptured": sum(query["rankingEvidenceAvailable"] for query in queries), "httpStatuses": dict(Counter(str(query["systemResponse"]["httpStatus"]) for query in queries)), "allHumanLabelsBlank": True},
        "automaticExactIdentifierAudit": exact_audit["all"],
        "limitations": ["SRS要求分类型/来源抽样500条人工标注，未规定全部真实；本包500例中401模拟/99真实，须分别报告分母和适用范围。", "本包真实配对为MOST奖励95条和OpenAlex论文4条，不含真实专利/项目；历史单条验收不自动并入本次样本，也不能由本包推断系统没有其他真实来源能力。", "50组已有真实系统响应/排序，错误状态原样保留；人工相关度和判断全空，自动精确ID核对与人工正确率分别报告。", "MOST HTML为保存文本，文件SHA与实采报告的网络响应摘要不同，二者分别保留，不冒称原始字节一致。", "固定范围采用来源便利样本；不是所有来源、年份、学科或异常输入的随机代表样本，不将模拟正确率外推真实数据。"]}
    dump(OUT / "manifest.json", manifest); dump(OUT / "review-data.json", {"manifest": manifest, "quality": cases, "queries": queries})
    (OUT / "quality-500.jsonl").write_text("\n".join(json.dumps(case, ensure_ascii=False) for case in cases) + "\n", encoding="utf-8")
    dump(OUT / "queries-50.json", queries)
    dump(OUT / "labels-template.json", {"schema": manifest["schema"], "captureName": CAPTURE_NAME, "catalogSha256": expected, "quality": {case["id"]: case["labels"] for case in cases}, "queries": {query["id"]: {**query["labels"], "candidates": {candidate["document"]["id"]: candidate["labels"] for candidate in query["candidates"]}} for query in queries}})
    template = (ROOT / "scripts/human-review-template.html").read_text(encoding="utf-8")
    encoded = json.dumps({"manifest": manifest, "quality": cases, "queries": queries}, ensure_ascii=False).replace("</", "<\\/")
    (OUT / "index.html").write_text(template.replace("/* REVIEW_DATA */", "const DATA = " + encoded + ";"), encoding="utf-8")
    readme = f"""# 最终人工评阅资料（全部标签待填）

打开 `index.html` 即可离线评阅。每例有独立来源证据、当前公开输出和空白标签；草稿保存在该浏览器本机。请定期点“下载评阅JSON”，在另一台机器用“载入评阅JSON”恢复。页面不请求网络、不加载外部资源。原HTML链接以下载方式提供；任何自行访问外部网址不属于本次构建。

## 本次范围

固定模拟底稿：10000个独立ID，全部simulated=true，公开版本50；SHA256 `{expected}`。构成6250论文、1250专利、1250项目、1250获奖。固定种子`{SEED}`按SHA256(seed+ID)排序抽取401例：论文101、其余各100。已只读导出401例对应source_record.raw_json/normalized_json，是真实执行模拟导入时保存的Input，不是后期重构；与公开输出并列。每条contentRevision是该成果自身内容修订，允许1–50，不等于本次查询固定目录版本50。

真实配对材料：MOST 2020年度46例、2023年度49例，共95条；从既有隔离H2库仅SELECT公共work/source_record/source_head/contributor，以ACCESS_MODE_DATA=r/IFEXISTS/FILE_LOCK=NO导出，未查询账号、配置、凭据或启动服务器。原HTML、保存的行、解析输入、当前规范成果与贡献者均在包内。OpenAlex为两页各2条，共4例；已补只读公共库完整输出（含恢复摘要和details），保留原JSON、解析输入、公开检索输出和来源声明。

500例总构成：论文105、专利100、项目100、获奖195。真实99、模拟401。MOST两批为现存便利样本的全量纳入；模拟为分层固定抽样，不按总体比例外推。

50组查询：四类模拟各9组（题名、空关键词、精确标识、姓名、同一贡献机构、多人物/任意贡献、类型专属字段/年份、无命中、错误年份），MOST每年度5组，OpenAlex四条各1组。每组已对相应原库的隔离副本执行一次真实 /api/works；仅环回、关闭采集/预检/统计worker，不访问外源、不START、不读取凭据，不作并发/压测。当前运行名`{CAPTURE_NAME}`；原始HTTP响应、生成时间、请求参数、系统顺序、算法说明及错误均保存在evidence/captures/{CAPTURE_NAME}/system-query-responses.jsonl。响应统计为 `{json.dumps(manifest['relevance']['httpStatuses'], ensure_ascii=False)}`。200共{manifest['relevance']['rankingsCaptured']}组；400/503等照实保留，不重试成好看结果。

候选共{manifest['relevance']['candidates']}条：先列该次系统实际返回的前10条（标真实systemRank），再列未返回的对照候选（不冒称排名）；人工评分与名字均空。页面已展示机器证据，无需人重跑机械步骤；如希望复测，可另填人工复测观察字段，不覆盖原响应。MOST隔离目录版本6、OpenAlex隔离目录版本2与模拟版本50属于三个独立数据库。

## 填写规则

质量字段选“正确/有误/证据不足/不适用”；总判定选“通过/有误/证据不足/不适用”。请记录复核人、日期、证据位置及修改建议；无依据不要默认正确。重点核对业务时间含义与精度、前导零、0与未知、人物角色/原署名、机构未匹配、奖励年度/单位奖、OA与来源。不要根据姓名猜测人物ID，也不要用公告发布日期替代奖励年度。

相关度：0不相关、1弱相关、2相关、3高度相关；证据不足单列。逐候选对照已捕获系统响应判定；错误年份等校验组据实际400响应评阅，不将缺失排名强行填0。所有初始人工标签为空，脚本没有替人判断。

## 自动精确标识命中核对（与人工评分分开）

`automatic-exact-id-audit.json`冻结12组合法已存在DOI/编号的预期目标ID，来源为对应公开底稿，不从系统实际返回结果倒推目标。逐组记录状态、完整返回顺序、目标排名与数据版号。当前总体为 `{json.dumps(exact_audit['all'], ensure_ascii=False)}`；按模拟/MOST/OpenAlex分别列分母。非200计入全体分母，不能用仅200条件下的比例代替全体命中率。该机械核对不等于人工题录正确率、相关度或去重判断；无人工金标时不计算/声称Precision或NDCG。

## 人工评阅范围与尚未完成的指标

SRS要求“分类型/来源抽样500条，人工标注正确率≥99%”，样本不足注明范围，没有500条必须全部真实的硬性条件。本包500例均可人工核对，当前标签全空，尚无人工正确率。最终应分别报告模拟401、真实99及每类/来源分母；本包真实仅MOST奖励/OpenAlex论文，不含真实专利/项目，不代表历史未做过其他来源单条验收，历史例也不自动算入本次500。模拟Input/Output的结论不得外推到所有真实来源、异常输入及学科。MOST保存HTML与网络响应字节SHA不同，不能当成同一原始字节证据。人工完成后据适用范围报告，不删除坏样本、不把模拟分子混入真实来源分母。

## 文件与复现

`manifest.json`列出范围和源SHA；`quality-500.jsonl`、`queries-50.json`、`labels-template.json`可交给其他本地标注工具；`review-data.json`是完整只读底稿。`evidence/`只含公共来源/输出，没有数据库副本或凭据。

在仓库根运行（只读取已固定文件，失败不改源NDJSON）：
`python scripts/prepare-human-review.py --capture-name {CAPTURE_NAME} --expected-catalog-sha {expected}`

MOST公共字段导出可先运行：`java --class-path H2_JAR scripts/ReviewEvidenceExport.java artifacts/verification/most-batches-34d280486a/catalog artifacts/review-materials/final-human-review/evidence/most-public-outcomes.ndjson`。需要已有本机H2依赖，不下载、不采集。重跑会重建底稿，不会读取或修改浏览器导出的人工评阅JSON；请另存人工文件。

模拟401例同样使用该只读导出器，第三参数为`evidence/simulation-sample-ids.txt`；源数据库改为catalog-10k/catalog，输出simulation-public-inputs.ndjson。OpenAlex第三参数为`--openalex`，输出openalex-public-outcomes.ndjson。实际查询复现：`python scripts/capture-review-system-results.py --java JAVA21_EXE --jar API_JAR --capture-name NEW_RUN_NAME`。新名称必须未存在，原始失败运行不会被覆盖。该脚本将DB复制至包外artifacts/review-materials/runtime，限定127.0.0.1且串行50个GET，逐库退出进程并验证原DB前后SHA一致。runtime目录含测试数据库副本，不属于交付包；不要分发。修改代码/JAR或输入后重跑时请另立评阅版本，不混用旧人工标签。
"""
    (OUT / "README.md").write_text(readme, encoding="utf-8")
    print(json.dumps({"quality": len(cases), "real": 99, "synthetic": 401, "queries": len(queries), "candidates": manifest["relevance"]["candidates"], "allLabelsBlank": True, "catalogSha256": expected}, ensure_ascii=True))

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--expected-catalog-sha", default=EXPECTED)
    parser.add_argument("--capture-name", default=CAPTURE_NAME)
    args = parser.parse_args()
    if not re.fullmatch(r"[a-zA-Z0-9_-]{1,80}", args.capture_name): raise ValueError("Invalid capture name")
    CAPTURE_NAME = args.capture_name; build(args.expected_catalog_sha)
