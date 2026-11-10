"""Read-only evaluation of the shared retrieval path, separate from LLM generation quality."""
import argparse
import ast
import json
import time
import tempfile
import shutil
from pathlib import Path
from retrieval import WhoRetriever, collect_evidence


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.exists():
        parser.error("output already exists")
    base = Path(__file__).resolve().parent
    # Reuse the five existing search cases without executing the interactive/model-loading script.
    tree = ast.parse((base / "evaluate_search.py").read_text(encoding="utf-8-sig"))
    cases = next(ast.literal_eval(node.value) for node in tree.body if isinstance(node, ast.Assign)
                 and any(isinstance(target, ast.Name) and target.id == "TEST_CASES" for target in node.targets))
    # Chroma updates internal bookkeeping even on queries; evaluate a disposable copy.
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as directory:
        snapshot = Path(directory) / "index"
        shutil.copytree(base / "chroma_db", snapshot)
        retriever = WhoRetriever(snapshot)
        rows = []
        for case in cases:
            start = time.perf_counter()
            selected, ranking = retriever.search(case["query"])
            evidence = collect_evidence(retriever.chunks, selected)
            targets = case["target_ids"]
            rows.append({"caseId": case["id"], "top3": selected,
                         "hitAt3": int(any(key in selected for key in targets)),
                         "recallAt3": sum(key in selected for key in targets) / len(targets),
                         "evidenceIds": [x["id"] for x in evidence], "ranking": ranking,
                         "seconds": round(time.perf_counter() - start, 3)})
        output = {"scope": "retrieval_only_not_guidance_faithfulness", "cases": rows,
                  "meanHitAt3": sum(x["hitAt3"] for x in rows) / len(rows),
                  "meanRecallAt3": sum(x["recallAt3"] for x in rows) / len(rows)}
        args.output.write_text(json.dumps(output, ensure_ascii=False, indent=2), encoding="utf-8")
        print(json.dumps({key: value for key, value in output.items() if key != "cases"}))


if __name__ == "__main__":
    main()
