"""Package the reviewed policy and generated Summary Profile for Java validation.

Run from the repository root. Python/LinkML are build tools, not server dependencies.
"""
import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
import yaml
from schema.scripts.generate_summary_profiles import json_schema

OUTPUT = ROOT / "src/main/resources/search-contract"


def artifacts():
    policy = yaml.safe_load((ROOT / "policy/disclosure-policy.yaml").read_text(encoding="utf-8"))
    model = yaml.safe_load((ROOT / "schema/bdchm/bdchm.yaml").read_text(encoding="utf-8"))
    observations = model["enums"]["MeasurementObservationTypeEnum"]["permissible_values"]
    aliases = {name: name for name in observations}
    ambiguous = set()
    for name, value in observations.items():
        if value and value.get("meaning"):
            curie = value["meaning"]
            if curie in aliases and aliases[curie] != name:
                ambiguous.add(curie)
            aliases[curie] = name
    for curie in ambiguous:
        del aliases[curie]
    return {"observation-types.json": aliases, "policy.json": policy, "TotalsSummaryResponse.json": json_schema("TotalsSummaryResponse"), "BreakdownSummaryResponse.json": json_schema("BreakdownSummaryResponse")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    stale = []
    for name, data in artifacts().items():
        text = json.dumps(data, sort_keys=True, indent=2, ensure_ascii=False) + "\n"
        path = OUTPUT / name
        if args.check:
            if not path.exists() or path.read_text(encoding="utf-8") != text:
                stale.append(name)
        else:
            path.write_text(text, encoding="utf-8")
    if stale:
        raise SystemExit("Stale search contracts: " + ", ".join(stale) +
                         ". Run python scripts/export_search_profiles.py")


if __name__ == "__main__":
    main()
