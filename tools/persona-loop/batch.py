"""把样本切成若干批，交给 reviewer 逐条看。

    python tools/persona-loop/batch.py --samples work/samples.jsonl --size 60 --out work/batches

每批 40~60 条是最稳的量：再多，评委会开始套模子；再少，评审的成本就浪费了。
只保留 id / user / reply —— category 会提示这条属于哪一类，等于把答案递给评审。
"""

import argparse
import json
import os


def main():
    parser = argparse.ArgumentParser(description="切批判词文件")
    parser.add_argument("--samples", required=True, help="sample.py 产出的 JSONL")
    parser.add_argument("--size", type=int, default=60)
    parser.add_argument("--out", required=True, help="批次输出目录")
    args = parser.parse_args()

    rows = [json.loads(line) for line in open(args.samples, encoding="utf-8") if line.strip()]
    rows.sort(key=lambda r: r["id"])

    os.makedirs(args.out, exist_ok=True)
    for stale in os.listdir(args.out):
        if stale.endswith(".json"):
            os.remove(os.path.join(args.out, stale))

    batches = [rows[i : i + args.size] for i in range(0, len(rows), args.size)]
    for index, batch in enumerate(batches, start=1):
        path = os.path.join(args.out, f"b{index}.json")
        payload = [{"id": r["id"], "user": r["user"], "reply": r["reply"]} for r in batch]
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=1)
        print(f"{path}: {len(batch)} 条（id {batch[0]['id']}–{batch[-1]['id']}）")
    print(f"共 {len(batches)} 批")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
