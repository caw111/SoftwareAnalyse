"""Check the 10,000-work course fixture with sequential public API requests."""
import argparse
import collections
import hashlib
import json
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import urlopen


def verify(base_url):
    def get(path, **parameters):
        url = f"{base_url.rstrip('/')}/api/{path}?{urlencode(parameters)}"
        with urlopen(url, timeout=60) as response:
            return json.load(response)

    first = get("works", dataset="demo", size=100)
    revision = first["revision"]
    if first["total"] != 10000:
        raise ValueError("Expected the isolated fixture initialized with DEMO_COUNT=10000")
    ids = set()
    types = collections.Counter()
    for page in range(100):
        data = first if page == 0 else get("works", dataset="demo", revision=revision, page=page, size=100)
        if (data["revision"], data["total"], len(data["items"])) != (revision, 10000, 100):
            raise ValueError(f"Inconsistent catalog response on page {page}")
        for item in data["items"]:
            if item["simulated"] is not True or item["id"] in ids:
                raise ValueError(f"Unexpected dataset or duplicate work on page {page}")
            ids.add(item["id"])
            types[item["type"]] += 1
    expected = {"PAPER": 6250, "PATENT": 1250, "PROJECT": 1250, "AWARD": 1250}
    stats = get("statistics", dataset="demo", revision=revision)
    if (stats["revision"], stats["metrics"]["total"], dict(types)) != (revision, len(ids), expected):
        raise ValueError("Statistics, public catalog or fixture composition disagrees")
    if {entry["type"]: entry["count"] for entry in stats["types"]} != expected:
        raise ValueError("Statistics type distribution disagrees with the public catalog")
    real = get("works", dataset="real", revision=revision, size=1)
    if real["total"] != 0:
        raise ValueError("Use a separate fixture database with no real records")
    return {"revision": revision, "simulated": len(ids), "real": real["total"], "types": dict(types),
            "statisticsTotal": stats["metrics"]["total"],
            "sortedIdsSha256": hashlib.sha256("\n".join(sorted(ids)).encode()).hexdigest()}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", required=True, help="Base URL of the isolated demo API")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = json.dumps(verify(args.api), indent=2, ensure_ascii=False)
    if args.output:
        args.output.write_text(report + "\n", encoding="utf-8")
    print(report)
