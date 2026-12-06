"""合并一轮判词，出分：通过率、一致率、分类别、标签、不合格清单。

    python tools/persona-loop/score.py --samples work/samples.jsonl --reviews work/reviews/r1 --gate 0.9

`--reviews` 目录里放 reviewer 写出来的判词文件（每份一个 JSON 数组）。
每条至少要有 3 票；多数票定这一条过不过。

`--holdout-from` 用来分开看「调过的场景」和「这一轮新加的、没见过的场景」：
只在前者上涨，说明是背下来了，不是学会了。
"""

import argparse
import json
import os
import sys
from collections import Counter, defaultdict
from itertools import combinations

ORDER = {"fail": 0, "meh": 1, "pass": 2}


def load_verdicts(review_dir):
    verdicts = defaultdict(list)
    for name in sorted(os.listdir(review_dir)):
        if not name.endswith(".json"):
            continue
        rows = json.load(open(os.path.join(review_dir, name), encoding="utf-8"))
        for row in rows:
            verdicts[row["id"]].append(row)
    return verdicts


def main():
    parser = argparse.ArgumentParser(description="合并盲审判词")
    parser.add_argument("--samples", required=True)
    parser.add_argument("--reviews", required=True)
    parser.add_argument("--gate", type=float, default=0.9, help="过线标准，默认 0.9")
    parser.add_argument("--holdout-from", type=int, default=None, help="从这个 id 起算没见过的场景")
    parser.add_argument("--show", type=int, default=40, help="最多列多少条不合格")
    args = parser.parse_args()

    samples = {r["id"]: r for r in map(json.loads, open(args.samples, encoding="utf-8"))}
    verdicts = load_verdicts(args.reviews)
    ids = sorted(set(samples) & set(verdicts))
    if not ids:
        print("没有可用的判词", file=sys.stderr)
        return 1

    missing = sorted(set(samples) - set(verdicts))
    thin = sorted(i for i in verdicts if len(verdicts[i]) < 3)
    if missing:
        print(f"!! 缺判词：{missing}")
    if thin:
        print(f"!! 不足 3 票：{thin}")

    per_rev = defaultdict(lambda: [0, 0])
    for item_id in ids:
        for index, row in enumerate(verdicts[item_id]):
            per_rev[index][1] += 1
            per_rev[index][0] += row["human"] == "pass"
    print(f"\n样本 {len(ids)} 条")
    for index, (ok, total) in sorted(per_rev.items()):
        print(f"  票位{index + 1}: {ok}/{total}（{ok * 100 // total}%）")

    per_item = {}
    for item_id in ids:
        votes = [row["human"] for row in verdicts[item_id]]
        personas = [row["persona"] for row in verdicts[item_id]]
        tags = sorted({t for row in verdicts[item_id] for t in row.get("tags", [])})
        per_item[item_id] = (Counter(votes).most_common(1)[0][0], votes, personas, tags)

    passed = [i for i, v in per_item.items() if v[0] == "pass"]
    rate = len(passed) / len(ids)
    print(f"\n多数票 pass：{len(passed)}/{len(ids)}（{rate * 100:.1f}%）　门槛 {args.gate * 100:.0f}%")

    if args.holdout_from:
        cut = args.holdout_from
        for label, group in (("调过的", [i for i in ids if i < cut]), ("没见过的", [i for i in ids if i >= cut])):
            if group:
                ok = sum(1 for i in group if per_item[i][0] == "pass")
                print(f"{label}：{ok}/{len(group)}（{ok * 100 / len(group):.1f}%）")

    persona_ok = sum(1 for i in ids if per_item[i][2].count("pass") >= 2)
    print(f"符合人设（多数票 pass）：{persona_ok}/{len(ids)}")
    print(f"判定：{'过线' if rate >= args.gate else '没过线'}")

    by_cat = defaultdict(lambda: [0, 0])
    for item_id in ids:
        cat = samples[item_id].get("category", "?")
        by_cat[cat][1] += 1
        by_cat[cat][0] += per_item[item_id][0] == "pass"
    print("\n分类别：")
    for cat, (ok, total) in sorted(by_cat.items(), key=lambda kv: kv[1][0] / kv[1][1]):
        print(f"  {cat:<16} {ok}/{total}（{ok * 100 // total}%）")

    tags = Counter(t for v in per_item.values() for t in v[3])
    print(f"\n标签：{dict(tags.most_common())}")

    failures = [i for i in ids if per_item[i][0] != "pass"]
    print(f"\n不合格 {len(failures)} 条（最多列 {args.show} 条）：")
    for item_id in failures[: args.show]:
        verdict, votes, personas, item_tags = per_item[item_id]
        sample = samples[item_id]
        print(f"  #{item_id} [{sample.get('category')}] {verdict} {votes} persona={personas} {item_tags}")
        print(f"      你：{sample['user']}")
        print(f"      她：{sample['reply']}")

    print("\n评审员两两一致率：")
    for a, b in combinations(range(min(3, len(per_rev))), 2):
        same = sum(
            1 for i in ids
            if len(verdicts[i]) > max(a, b) and verdicts[i][a]["human"] == verdicts[i][b]["human"]
        )
        print(f"  票位{a + 1}–{b + 1}: {same}/{len(ids)}（{same * 100 // len(ids)}%）")

    return 0 if rate >= args.gate else 2


if __name__ == "__main__":
    raise SystemExit(main())
