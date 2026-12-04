"""Check the SRS 8.8 source-line threshold from one complete JaCoCo XML report."""

import argparse
from bisect import bisect_right
from collections import defaultdict
import json
from pathlib import Path
import xml.etree.ElementTree as ET


PACKAGE = "cn/edu/group2/academic"
MINIMUM_PERCENT = 80
SOURCES = {
    "cleaning_deduplication_disambiguation": """
        ImportService WorkIdentity WorkMergeService WorkMergeController GovernanceService GovernanceController
        MatchReviewService MatchReviewController InstitutionDirectoryService InstitutionDirectoryController InstitutionSql
        CrossrefClient CrossrefScope OpenAlexClient RegisteredHtmlParser CnipaPatentParser RegisteredSourceClient
        PaperAccessService
    """.split(),
    "search_ranking": """
        CatalogService CatalogController CatalogRevisionStore CatalogReleaseService CatalogRetentionController SearchIndexService SearchTerms
        AdvancedSearchIndex SearchCriteria FieldTaxonomyService FieldTaxonomyController
        ScholarDirectoryService ScholarDirectoryController
    """.split(),
    "statistics": """
        CatalogHotspots GraphService PersonalStatisticsService PersonalStatisticsController StatisticsTaskService StatisticsTaskRunner
        StatisticsTaskController QualityController AdminDashboardService AdminDashboardController
    """.split(),
}

# JaCoCo records each method's first executable line in the compiled top-level class.
# Classify source lines (including lambda code on those lines), not the sum of method counters.
METHOD_OWNERS = {
    "CatalogService": {name: "statistics" for name in ("stats", "freshStatistics", "aggregate")},
    "WorkflowController": {"statistics": "statistics", "ingest": "cleaning_deduplication_disambiguation"},
    "ProfileService": {"normalizeOrcid": "cleaning_deduplication_disambiguation"},
    "InstitutionService": {"key": "cleaning_deduplication_disambiguation"},
}


def method_boundaries(package, source):
    top = package.find(f"class[@name='{PACKAGE}/{source}']")
    if top is None:
        raise ValueError(f"Missing class {source}")
    methods = sorted((int(m.attrib["line"]), m.attrib["name"]) for m in top.findall("method")
                     if "line" in m.attrib and not m.attrib["name"].startswith("lambda$"))
    missing = METHOD_OWNERS[source].keys() - {name for _, name in methods}
    if missing:
        raise ValueError(f"Review module boundaries for {source}: missing methods {sorted(missing)}")
    return [start for start, _ in methods], [name for _, name in methods]


def count_lines(report):
    package = report.find(f"package[@name='{PACKAGE}']")
    if package is None:
        raise ValueError(f"Missing JaCoCo package {PACKAGE}")
    files = {s.attrib["name"]: s for s in package.findall("sourcefile")}
    owners = {}
    for module, sources in SOURCES.items():
        for source in sources:
            if source in owners:
                raise ValueError(f"Duplicate default owner for {source}")
            owners[source] = module

    modules = {module: defaultdict(lambda: {"covered": 0, "missed": 0, "missedLines": []}) for module in SOURCES}
    for source in sorted(set(owners) | METHOD_OWNERS.keys()):
        filename = source + ".java"
        if filename not in files:
            raise ValueError(f"Missing source in XML: {filename}")
        split = source in METHOD_OWNERS
        if split:
            starts, methods = method_boundaries(package, source)
        for line in files[filename].findall("line"):
            number = int(line.attrib["nr"])
            module = owners.get(source)
            if split:
                index = bisect_right(starts, number) - 1
                if index >= 0:
                    module = METHOD_OWNERS[source].get(methods[index], module)
            if module is None:
                continue
            entry = modules[module][filename]
            if int(line.attrib["ci"]) > 0:
                entry["covered"] += 1
            elif int(line.attrib["mi"]) > 0:
                entry["missed"] += 1
                entry["missedLines"].append(number)

    summary = {}
    for module, sources in modules.items():
        covered = sum(row["covered"] for row in sources.values())
        missed = sum(row["missed"] for row in sources.values())
        total = covered + missed
        if total == 0:
            raise ValueError(f"No executable lines in {module}")
        summary[module] = {"covered": covered, "missed": missed, "total": total,
                           "percent": round(100 * covered / total, 2),
                           "passed": 100 * covered >= MINIMUM_PERCENT * total, "sources": sources}
    return {"counter": "LINE", "minimumPercentPerModule": MINIMUM_PERCENT, "modules": summary,
            "passed": all(module["passed"] for module in summary.values())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("xml", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    result = count_lines(ET.parse(args.xml).getroot())
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    for name, values in result["modules"].items():
        print(f'{name}: {values["covered"]}/{values["total"]} = {values["percent"]:.2f}%')
    return 0 if result["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
