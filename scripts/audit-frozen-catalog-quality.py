"""Audit field coverage and provenance in explicitly frozen public catalogs; no HTTP or database writes.

Uses only the JDK, cached H2 JDBC driver and Python standard library. Outputs belong to a new
audit directory; existing human-review material and evidence databases are never rewritten.
"""
from __future__ import annotations
import argparse
from collections import Counter, defaultdict
from datetime import date as calendar_date
import hashlib
import html
import json
from pathlib import Path
import re
import subprocess
import uuid
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
SNAPSHOTS = [
    ("simulation", "catalog-10k", 50, "demo", 10000),
    ("Crossref", "crossref-quality-0fc7a4c3fa", 6, "real", 270),
    ("NSFC-CNIPA", "projects-patents-2643183347", 8, "real", 145),
    ("MOST", "most-batches-34d280486a", 6, "real", 95),
    ("OpenAlex", "openalex-live-04cf269782f8", 2, "real", 4),
]
COMMON = ["id", "type", "title", "simulated", "lifecycleState", "sourceLocator", "businessDate", "dateKind", "datePrecision"]
CORE = {
    "PAPER": COMMON + ["doi", "venue", "orderedAuthors"],
    "PATENT": COMMON + ["identifier", "identifierType", "authority", "grantEvidence", "orderedInventors"],
    "PROJECT": COMMON + ["identifier", "identifierType", "authority", "projectLead", "hostInstitution", "projectCategory"],
    "AWARD": COMMON + ["identifier", "identifierType", "authority", "awardName", "awardLevel", "awardContributionObject"],
}
DATE_KINDS = {"PAPER": "publication_date", "PATENT": "grant_date", "PROJECT": "funding_year", "AWARD": "award_year"}

def dump(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

def digest(path):
    result = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""): result.update(block)
    return result.hexdigest()

def present(value):
    if value is None: return False
    if isinstance(value, str): return bool(value.strip())
    if isinstance(value, (list, dict)): return any(present(v) for v in (value.values() if isinstance(value, dict) else value))
    return True  # Numeric zero is a value, not a missing citation.

def parse(value, fallback):
    try: return json.loads(value) if isinstance(value, str) else value
    except (ValueError, TypeError): return fallback

def doi(value):
    value = (value or "").strip().lower()
    return re.sub(r"^(https?://(dx\.)?doi\.org/|doi:\s*)", "", value)

def web_url(value):
    try:
        parsed = urlsplit(value or "")
        return parsed.scheme in ("http", "https") and bool(parsed.hostname) and not parsed.username
    except ValueError: return False

def uuid_value(value):
    try: return str(uuid.UUID(value)) == value.lower()
    except (ValueError, TypeError, AttributeError): return False

def source_locator(source):
    return uuid_value(source.get("id")) and all(present(source.get(k)) for k in ("name", "key")) and web_url(source.get("url"))

def source_evidence(source):
    return source_locator(source) and bool(re.fullmatch(r"[0-9a-fA-F]{64}", source.get("checksum") or "")) and (source.get("rawLength") or 0) > 0 and (source.get("fetchedAt") or 0) > 0

def valid_date(value):
    if not isinstance(value, str) or not re.fullmatch(r"\d{4}(-\d{2}(-\d{2})?)?", value): return False
    try:
        calendar_date.fromisoformat(value + {4: "-01-01", 7: "-01", 10: ""}[len(value)])
        return True
    except ValueError: return False

def checks(row, dataset):
    kind = row["type"]; details = parse(row.get("detailsJson"), {}) or {}; people = row.get("contributors", [])
    date = row.get("dateValue") or ""; precision = {4: "year", 7: "month", 10: "day"}.get(len(date))
    date_present = valid_date(date)
    def contributors(role):
        selected = [person for person in people if person.get("role") == role]
        positions = [person.get("position") for person in people]
        return bool(selected) and all(person.get("namePresent") for person in selected) and positions == sorted(set(positions))
    affiliation = bool(row.get("institutions")) or any(present(parse(person.get("rawAffiliationsJson"), [])) or present(person.get("institutionId")) for person in people)
    award_units = present(details.get("completionUnitsRaw")) or bool(row.get("institutions"))
    unit_only = not any(person.get("role") == "AWARDEE" for person in people) and award_units
    source_locator_ok = any(source_locator(source) for source in row.get("sources", []))
    flags = {"id": uuid_value(row.get("id")), "type": kind in CORE, "title": present(row.get("title")),
        "simulated": type(row.get("simulated")) is bool and row["simulated"] == (dataset == "demo"),
        "lifecycleState": row.get("lifecycleState") in ("ACTIVE", "RETRACTED"), "sourceLocator": source_locator_ok,
        "businessDate": date_present, "dateKind": row.get("dateKind") == DATE_KINDS.get(kind),
        "datePrecision": date_present and row.get("datePrecision") == precision,
        "doi": bool(re.fullmatch(r"10\.\d{4,9}/\S+", doi(row.get("doi")))), "venue": present(row.get("venue")),
        "orderedAuthors": contributors("AUTHOR"), "identifier": present(row.get("identifier")),
        "identifierType": present(row.get("identifierType")), "authority": present(row.get("authority")),
        "grantEvidence": present(details.get("grantEvidence")), "orderedInventors": contributors("INVENTOR"),
        "projectLead": contributors("PI"), "hostInstitution": bool(row.get("institutions")) or present(details.get("hostInstitution")) or present(details.get("hostInstitutionName")),
        "projectCategory": present(details.get("projectCategory")), "awardName": present(details.get("awardName")),
        "awardLevel": present(details.get("awardLevel")),
        "awardContributionObject": contributors("AWARDEE") or award_units,
    }
    supplemental = {"sourceEvidenceFields": any(source_evidence(s) for s in row.get("sources", [])),
        "sourceUpdatedAt": (row.get("sourceUpdatedAt") or 0) > 0, "workFieldLabels": bool(row.get("fields")),
        "sourcePublicationDate": valid_date(details.get("sourcePublicationDate")),
        "canonicalInstitutionLinks": bool(row.get("institutions")) or any(present(person.get("institutionId")) for person in people), "affiliationTextOrLink": affiliation}
    if kind == "PAPER":
        access = details.get("paperAccess", {})
        supplemental.update(abstract=(row.get("abstractLength") or 0) > 0,
            citationKnown=row.get("citationCount") is not None,
            citationSourceWhenKnown=present(row.get("citationSource")) if row.get("citationCount") is not None else None,
            oaKnown=row.get("oaStatus") in ("OPEN", "NOT_FOUND"),
            oaEvidenceWhenOpen=web_url(access.get("oaEvidenceUrl")) if row.get("oaStatus") == "OPEN" else None,
            volume=present(details.get("volume")), issue=present(details.get("issue")), pages=any(present(details.get(k)) for k in ("pages", "page", "articleNumber")),
            authorOrcidAny=any(present(person.get("orcid")) for person in people))
    elif kind == "PATENT":
        supplemental.update(applicationDate=present(details.get("applicationDate")), publicationNumber=present(details.get("publicationNumber")),
            grantPublicationNumber=present(details.get("grantPublicationNumber")), ownerInformation=any(present(details.get(key)) for key in ("applicants", "patentees", "patentee", "patenteesRaw", "patenteeRaw", "patentHoldersRaw")),
            ipc=present(details.get("ipc")), legalStatusCheckedAt=present(details.get("legalStatusCheckedAt")))
    elif kind == "PROJECT":
        supplemental.update(officialApprovalNumber=row.get("identifierType") == "approval_number", startDate=present(details.get("startDate")), endDate=present(details.get("endDate")))
    elif kind == "AWARD":
        supplemental.update(completionUnits=award_units,
            personalAwardees=contributors("AWARDEE") if details.get("recipientType") != "ORGANIZATION" and not unit_only else None)
    return flags, supplemental

def metric(available, applicable):
    return {"present": available, "applicable": applicable, "missing": applicable - available, "percent": round(100 * available / applicable, 4) if applicable else None}

def summarize(rows, dataset):
    result = {"records": len(rows), "types": dict(Counter(row["type"] for row in rows)), "sourceTraceability": metric(sum(any(source_locator(s) for s in row["sources"]) for row in rows), len(rows)), "byType": {}}
    for kind in sorted(result["types"]):
        selected = [row for row in rows if row["type"] == kind]; values = [checks(row, dataset) for row in selected]
        fields = {key: metric(sum(flags[key] for flags, _ in values), len(selected)) for key in CORE[kind]}
        additional = {}
        for key in sorted({key for _, extra in values for key in extra}):
            applicable = [extra[key] for _, extra in values if extra.get(key) is not None]
            additional[key] = metric(sum(applicable), len(applicable)); additional[key]["notApplicable"] = len(selected) - len(applicable)
        filled = sum(value["present"] for value in fields.values()); slots = len(CORE[kind]) * len(selected)
        result["byType"][kind] = {"records": len(selected), "businessProfileFieldSlots": metric(filled, slots), "allProfileFieldsPresent": metric(sum(all(flags[k] for k in CORE[kind]) for flags, _ in values), len(selected)), "fields": fields, "additionalCoverage": additional}
    return result

def identity(row):
    kind = row["type"]; value = doi(row.get("doi"))
    if kind == "PAPER" and value: return (kind, "doi", value)
    identifier = (row.get("identifier") or "").strip(); authority = (row.get("authority") or "").strip()
    if identifier and authority:
        if kind == "PATENT" and row.get("identifierType") == "application_number": return (kind, authority, identifier)
        if kind == "PROJECT" and row.get("identifierType") == "approval_number": return (kind, authority, identifier)
        if kind == "AWARD" and row.get("identifierType") == "award_project_number" and row.get("dateKind") == "award_year" and row.get("year") is not None: return (kind, authority, row["year"], identifier)
    sources = row.get("sources", [])
    if sources: return (kind, "source-key", sources[0].get("name"), sources[0].get("key"))
    return (kind, "unresolved", row["snapshot"], row["id"])

def self_check():
    assert present(0) and not present(None) and not present("  ")
    assert valid_date("2024-02-29") and valid_date("2024-02") and valid_date("2024")
    assert not valid_date("2023-02-29") and not valid_date("2024-13") and not valid_date(None)
    source = {"id": "00000000-0000-0000-0000-000000000001", "name": "source", "key": "key", "url": "https://example.org/source"}
    assert source_locator(source) and not source_locator(source | {"url": "javascript:alert(1)"})
    award = {"id": source["id"], "type": "AWARD", "title": "Unit award", "simulated": False, "lifecycleState": "ACTIVE",
        "dateValue": "2020", "dateKind": "award_year", "datePrecision": "year", "year": 2020,
        "identifier": "001", "identifierType": "award_project_number", "authority": "A", "sources": [source], "institutions": [{"id": "unit"}], "contributors": []}
    flags, extra = checks(award, "real")
    assert flags["awardContributionObject"] and extra["personalAwardees"] is None and extra["completionUnits"]
    summary = summarize([award], "real")["byType"]["AWARD"]
    assert summary["additionalCoverage"]["personalAwardees"]["applicable"] == 0
    assert summary["fields"]["awardName"]["missing"] == 1
    assert identity(award) != identity(award | {"year": 2023})
    paper = award | {"type": "PAPER", "doi": " HTTPS://DOI.ORG/10.1234/ABC ", "citationCount": 0, "citationSource": "source", "oaStatus": "UNKNOWN"}
    flags, extra = checks(paper, "real")
    assert flags["doi"] and extra["citationKnown"] and extra["citationSourceWhenKnown"] and not extra["oaKnown"]
    assert identity(paper) == ("PAPER", "doi", "10.1234/abc")
    patent = award | {"type": "PATENT", "dateValue": None, "datePrecision": None, "year": None, "dateKind": "grant_date",
        "detailsJson": {"grantEvidence": "award list", "patentHoldersRaw": ["owner"]}}
    flags, extra = checks(patent, "real")
    assert flags["grantEvidence"] and not flags["businessDate"] and not flags["datePrecision"] and extra["ownerInformation"]
    print("self-check: zero/unknown, calendar date, locator, unit contribution, denominators and strong identities passed")

def write_html(path, report):
    esc = lambda value: html.escape(str(value))
    pieces = ['<!doctype html><html lang="zh"><meta charset="utf-8"><title>冻结目录机械质量审计</title><style>body{font:15px system-ui;max-width:1100px;margin:32px auto;color:#17333d}table{border-collapse:collapse;width:100%;margin:14px 0}th,td{border:1px solid #cbd6da;padding:7px;text-align:left}th{background:#e9f2f3}small{color:#526c76}summary{cursor:pointer;font-weight:bold}code{overflow-wrap:anywhere}</style><h1>冻结目录机械质量审计</h1><p>只核对公开字段、固定版本及来源定位。字段存在／格式符合不等于来源事实正确、人工清洗正确率或身份匹配准确率；缺失记录全部保留在分母。</p><p>核心业务覆盖字段按SRS §5.5透明声明，见各表；95%目标仅可在确认该字段口径后判定。推荐／可空字段另列，未知引用不计作0，单位奖不要求伪造个人。</p><table><tr><th>冻结目录</th><th>版本</th><th>记录</th><th>来源可定位</th><th>结构身份/类型/标题/标记/状态/来源</th></tr>']
    for name, snapshot in report['snapshots'].items():
        summary = snapshot['summary']; trace = summary['sourceTraceability']; structure = snapshot['structuralFields']
        pieces.append(f'<tr><td>{esc(name)} · {esc(snapshot["dataset"])}</td><td>{snapshot["revision"]}</td><td>{summary["records"]}</td><td>{trace["present"]}/{trace["applicable"]} ({trace["percent"]}%)</td><td>{structure["present"]}/{structure["applicable"]} ({structure["percent"]}%)</td></tr>')
    pieces.append('</table><p>真实目录记录合计 '+str(report['union']['realRecordOccurrences'])+' 条；声明键共 '+str(report['union']['realDeclaredIdentityKeyCount'])+' 个，其中强标识 '+str(report['union']['realStrongIdentityRecords'])+' 条、仅来源键 '+str(report['union']['realSourceKeyOnlyRecords'])+' 条。未见跨库内部ID/DOI重合；来源键不证明跨源实体唯一性。模拟10000条独立报告。</p>')
    for name, snapshot in report['snapshots'].items():
        pieces.append('<details><summary>'+esc(name)+'：类型字段与缺失</summary>')
        for kind, table in snapshot['summary']['byType'].items():
            pieces.append(f'<h3>{esc(kind)} · {table["records"]} 条</h3><p>声明业务字段槽位完整率 {table["businessProfileFieldSlots"]["percent"]}%；全部字段齐全记录 {table["allProfileFieldsPresent"]["present"]}/{table["records"]}。</p><table><tr><th>业务覆盖字段</th><th>存在/适用</th><th>缺失</th></tr>')
            for key, value in table['fields'].items(): pieces.append(f'<tr><td>{esc(key)}</td><td>{value["present"]}/{value["applicable"]}</td><td>{value["missing"]}</td></tr>')
            pieces.append('</table><details><summary>补充/可空字段覆盖（不用于替代业务字段）</summary><table><tr><th>字段</th><th>存在/适用</th><th>缺失</th><th>不适用</th></tr>')
            for key, value in table['additionalCoverage'].items(): pieces.append(f'<tr><td>{esc(key)}</td><td>{value["present"]}/{value["applicable"]}</td><td>{value["missing"]}</td><td>{value["notApplicable"]}</td></tr>')
            pieces.append('</table></details>')
        pieces.append('</details>')
    pieces.append('<h2>范围与复验</h2><p>完整缺失记录在missing.ndjson，逐行公开投影在exports/。report.json记录输入/输出SHA256、来源分组、字段定义及跨库重复。数据库以ACCESS_MODE_DATA=r只读打开，导出前后文件哈希必须相同。未联网核查远程链接、未重算逐条原文校验和、未判断论文体裁或人工正确率。</p><p>复验命令：<code>python scripts/audit-frozen-catalog-quality.py --java D:/tool/java21/bin/java.exe</code></p></html>')
    path.write_text(''.join(pieces), encoding='utf-8')

def main(java, h2, out):
    if not out.is_relative_to(ROOT / 'artifacts/verification') or not out.name.startswith('frozen-catalog-quality-'):
        raise ValueError('Output must be a separate artifacts/verification/frozen-catalog-quality-* directory')
    out.mkdir(parents=True, exist_ok=True); exports = out / 'exports'; exports.mkdir(exist_ok=True)
    report = {'policy': {'basis': 'SRS 5.5/5.7/6.4/8.9; machine coverage only', 'coreProfiles': CORE, 'dateKinds': DATE_KINDS,
        'locatorRule': 'At least one accepted, same-version source record with UUID, nonblank name/key and http(s) URL with host',
        'fieldSlotDenominator': 'All selected records × declared per-type profile slots; missing values remain in the denominator',
        'profileStatus': 'Declared mechanical business-field profile, not an approved universal core-field definition or a semantic correctness claim. DOI is nullable in SRS 6.1; optional DOI absence does not invalidate a record. Per-field and supplementary counts remain authoritative.',
        'awardContributionRule': 'Named AWARDEE, explicit completionUnitsRaw, or stored work-institution relationship. Institution-only rows have no personal-awardee denominator and no invented personal names.',
        'sourceEvidenceRule': 'Presence and shape of stored checksum/raw length/fetched time only; no remote fetch or digest-of-source recomputation',
        'unprojectedMetadata': ['work_revision created_at is an ingest timestamp, not source publication/update time', 'sourcePublicationDate is counted only from an explicit details.sourcePublicationDate, never inferred from fetched_at or business year', 'canonical institution links do not imply verified ROR identity'],
        'identityRule': 'Dataset-separated DOI, patent authority+application ID, project authority+approval ID, award authority+award-year+project ID; otherwise exact source name+key; never infer by title/person name',
        'notMeasured': ['500-record human cleaning correctness', 'automatic merge precision', 'author association precision', 'ROR mapping correctness', 'remote URL availability', 'semantic truth of source fields', 'research-article eligibility', '>=95% abnormal-processing-state coverage']}, 'snapshots': {}}
    all_rows = []
    for name, folder, revision, dataset, expected in SNAPSHOTS:
        database = ROOT / 'artifacts/verification' / folder / 'catalog.mv.db'; destination = exports / (name + '.ndjson')
        before = digest(database)
        command = [str(java), '-Dfile.encoding=UTF-8', '-Xmx512m', '-cp', str(h2), str(ROOT / 'scripts/FrozenCatalogQualityExport.java'), str(database), str(revision), dataset, str(destination)]
        result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, encoding='utf-8', check=True)
        after = digest(database)
        if before != after: raise RuntimeError(f'Frozen source changed: {database}')
        rows = [json.loads(line) for line in destination.read_text(encoding='utf-8').splitlines() if line.strip()]
        if len(rows) != expected or len({r['id'] for r in rows}) != len(rows): raise RuntimeError(f'Frozen row denominator mismatch: {name}, {len(rows)}')
        for row in rows: row['snapshot'] = name
        structure = sum(sum(flags[k] for k in COMMON[:6]) for flags, _ in (checks(row, dataset) for row in rows))
        by_source = {}
        for source in sorted({s['name'] for row in rows for s in row['sources']}): by_source[source] = summarize([r for r in rows if any(s['name'] == source for s in r['sources'])], dataset)
        report['snapshots'][name] = {'dataset': dataset, 'revision': revision, 'expectedRecords': expected, 'database': str(database.relative_to(ROOT)), 'databaseBeforeSha256': before, 'databaseAfterSha256': after,
            'export': str(destination.relative_to(out)), 'exportSha256': digest(destination), 'summary': summarize(rows, dataset), 'bySource': by_source, 'structuralFields': metric(structure, len(rows) * 6), 'exportLog': result.stdout.strip()}
        all_rows.extend(rows); print(name, revision, len(rows), 'read-only hash unchanged', flush=True)
    missing = []
    for row in all_rows:
        flags, extra = checks(row, 'demo' if row['snapshot'] == 'simulation' else 'real')
        core = [key for key in CORE[row['type']] if not flags[key]]; additional = [key for key, value in extra.items() if value is False]
        if core or additional: missing.append({'snapshot': row['snapshot'], 'revision': row['revision'], 'id': row['id'], 'type': row['type'], 'coreMissing': core, 'additionalMissing': additional})
    (out / 'missing.ndjson').write_text(''.join(json.dumps(row, ensure_ascii=False) + '\n' for row in missing), encoding='utf-8')
    real = [r for r in all_rows if not r['simulated']]; identities = defaultdict(list); ids = defaultdict(list); dois = defaultdict(list)
    for row in real:
        location = {'snapshot': row['snapshot'], 'revision': row['revision'], 'id': row['id']}; identities[identity(row)].append(location); ids[row['id']].append(location)
        if row['type'] == 'PAPER' and doi(row.get('doi')): dois[doi(row['doi'])].append(location)
    report['union'] = {'simulationRecordOccurrences': sum(r['simulated'] for r in all_rows), 'realRecordOccurrences': len(real),
        'realDeclaredIdentityKeyCount': len(identities), 'realStrongIdentityRecords': sum(identity(r)[1] not in ('source-key', 'unresolved') for r in real),
        'realSourceKeyOnlyRecords': sum(identity(r)[1] == 'source-key' for r in real),
        'realTypeOccurrences': dict(Counter(row['type'] for row in real)), 'crossDatabaseIdDuplicates': [{'id': key, 'locations': values} for key, values in ids.items() if len({v['snapshot'] for v in values}) > 1],
        'crossDatabaseDoiDuplicates': [{'doi': key, 'locations': values} for key, values in dois.items() if len({v['snapshot'] for v in values}) > 1],
        'identityCollisions': [{'key': list(key), 'locations': values} for key, values in identities.items() if len(values) > 1],
        'reusedAwardNumbersAcrossYears': {},
        'sourceMembershipDenominator': 'Each snapshot counts canonical work IDs once. A work may belong to multiple source groups; source-group sums are not automatically the catalog total.'}
    award_years = defaultdict(set)
    for row in real:
        if row['type'] == 'AWARD' and row.get('identifier') and row.get('year') is not None:
            award_years[(row.get('authority'), row['identifier'])].add(row['year'])
    report['union']['reusedAwardNumbersAcrossYears'] = [{'authority': key[0], 'number': key[1], 'years': sorted(years)} for key, years in sorted(award_years.items()) if len(years) > 1]
    report['inputs'] = {'scriptSha256': digest(Path(__file__)), 'exporterSha256': digest(ROOT / 'scripts/FrozenCatalogQualityExport.java'), 'h2DriverSha256': digest(h2), 'missingRecordsFileSha256': digest(out / 'missing.ndjson')}
    dump(out / 'report.json', report); write_html(out / 'index.html', report)
    public = {'policy': report['policy'], 'inputs': report['inputs'], 'union': report['union'], 'snapshots': {}}
    for name, snapshot in report['snapshots'].items():
        public['snapshots'][name] = {key: snapshot[key] for key in ('dataset', 'revision', 'expectedRecords', 'database', 'databaseBeforeSha256', 'databaseAfterSha256', 'exportSha256')}
        public['snapshots'][name]['sources'] = {source: {'records': group['records'], 'types': group['types']} for source, group in snapshot['bySource'].items()}
        public['snapshots'][name]['sourceTraceability'] = snapshot['summary']['sourceTraceability']
        public['snapshots'][name]['byType'] = {}
        for kind, table in snapshot['summary']['byType'].items():
            public['snapshots'][name]['byType'][kind] = {key: table[key] for key in ('records', 'businessProfileFieldSlots', 'allProfileFieldsPresent', 'additionalCoverage')}
            public['snapshots'][name]['byType'][kind]['coreMissing'] = {key: value['missing'] for key, value in table['fields'].items() if value['missing']}
    public['policy']['compactCoreRule'] = 'Every profile field has the full per-type record denominator; fields omitted from coreMissing have zero missing values'
    dump(out / 'public-summary.json', public)
    print(json.dumps({'realRecords': len(real), 'declaredIdentityKeys': len(identities), 'sources': sorted({s['name'] for r in real for s in r['sources']}), 'report': str(out / 'index.html')}, ensure_ascii=True))

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java', type=Path, default=Path('D:/tool/java21/bin/java.exe'))
    parser.add_argument('--h2-jar', type=Path)
    parser.add_argument('--out', type=Path, default=ROOT / 'artifacts/verification/frozen-catalog-quality-2026-12-04')
    parser.add_argument('--self-test', action='store_true', help='Run assert checks without opening any catalog')
    args = parser.parse_args()
    self_check()
    if not args.self_test:
        driver = args.h2_jar or next((ROOT / '.gradle-user-home/caches/modules-2/files-2.1/com.h2database/h2').glob('*/*/h2-*.jar'), None)
        if driver is None: parser.error('Cached H2 driver not found; supply --h2-jar')
        main(args.java.resolve(), driver.resolve(), args.out.resolve())
