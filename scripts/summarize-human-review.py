"""Summarize an exported review against its original offline packet (SRS 8.9)."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path


VERDICTS = {"", "accept", "reject", "insufficient", "not_applicable"}


def quality_rates(counts):
    total = sum(counts.values())
    judged = counts["accept"] + counts["reject"]
    return {
        "sample": total,
        "accepted": counts["accept"],
        "rejected": counts["reject"],
        "pending": counts[""],
        "insufficient": counts["insufficient"],
        "notApplicable": counts["not_applicable"],
        "judgedDenominator": judged,
        "percentOnJudged": round(100 * counts["accept"] / judged, 3) if judged else None,
    }


def summarize(packet, review):
    for key in ("schema", "captureName", "catalogSha256"):
        if packet["manifest"][key] != review[key]:
            raise ValueError(f"Review and packet disagree on {key}")
    for section in ("quality", "queries"):
        ids = [case["id"] for case in packet[section]]
        if len(set(ids)) != len(ids) or set(ids) != set(review[section]):
            raise ValueError(f"Review and packet have different {section} IDs")

    counts, by_type, by_pool = Counter(), defaultdict(Counter), defaultdict(Counter)
    field_errors = Counter()
    for case in packet["quality"]:
        label = review["quality"][case["id"]]
        verdict = label["verdict"]
        if verdict not in VERDICTS or set(label["fields"]) != set(case["labels"]["fields"]):
            raise ValueError(f"Invalid quality label for {case['id']}")
        counts[verdict] += 1
        by_type[case["type"]][verdict] += 1
        by_pool[case["pool"]][verdict] += 1
        for field, value in label["fields"].items():
            if value not in {"", "correct", "incorrect", "insufficient", "not_applicable"}:
                raise ValueError(f"Invalid label for {case['id']}/{field}")
            if value == "incorrect":
                field_errors[field] += 1

    query_counts = Counter()
    relevance = Counter()
    for query in packet["queries"]:
        label = review["queries"][query["id"]]
        candidate_ids = {c["document"]["id"] for c in query["candidates"]}
        if label["verdict"] not in VERDICTS or set(label["candidates"]) != candidate_ids:
            raise ValueError(f"Invalid query labels for {query['id']}")
        query_counts[label["verdict"] or "pending"] += 1
        for candidate in label["candidates"].values():
            value = candidate["relevance"]
            if value not in {"", "0", "1", "2", "3", "insufficient", "not_applicable"}:
                raise ValueError(f"Invalid relevance label for {query['id']}")
            relevance[value or "pending"] += 1

    overall = quality_rates(counts)
    fully_judged = overall["judgedDenominator"] == overall["sample"] == 500
    return {
        "sampleSet": packet["manifest"]["schema"],
        "captureName": review["captureName"],
        "quality": overall,
        "quality99PercentOn500": counts["accept"] >= 495 if fully_judged else None,
        "byType": {name: quality_rates(counter) for name, counter in sorted(by_type.items())},
        "bySourceBatch": {name: quality_rates(counter) for name, counter in sorted(by_pool.items())},
        "incorrectFieldCounts": dict(field_errors),
        "humanQueryJudgments": dict(query_counts),
        "humanCandidateRatings": dict(relevance),
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("packet", type=Path, help="review-data.json from the frozen packet")
    parser.add_argument("review", type=Path, help="human-review-labels.json exported by a reviewer")
    args = parser.parse_args()
    data = json.loads(args.packet.read_text(encoding="utf-8"))
    labels = json.loads(args.review.read_text(encoding="utf-8"))
    print(json.dumps(summarize(data, labels), ensure_ascii=True, indent=2))
