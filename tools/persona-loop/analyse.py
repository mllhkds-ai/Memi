"""通过率跟回复长度、分句数、开头有什么关系。

    python tools/persona-loop/analyse.py --samples work/samples.jsonl --reviews work/reviews/r1

这一张表决定了下一轮该改哪里。某一次运行的实测（300 条，3 位评审）：

    按字数      ≤15 字 99%    16–30 字 91%    31–50 字 64%    51–80 字 21%
    按分句数    1 个标点 98%   2–3 个 85%      4 个以上 39%

也就是说「像不像人」最大的一个变量是这句有多长，不是它的措辞。
先看这张表，再去改提示词里的禁词清单——顺序反过来，就会一直改不到点上。
"""

import argparse
import json
import os
from collections import Counter, defaultdict

MARK_SET = "，。！？；"


def main():
    parser = argparse.ArgumentParser(description="长度/标点与通过率的关系")
    parser.add_argument("--samples", required=True)
    parser.add_argument("--reviews", required=True)
    args = parser.parse_args()

    samples = {r["id"]: r for r in map(json.loads, open(args.samples, encoding="utf-8"))}
    votes = defaultdict(list)
    for name in os.listdir(args.reviews):
        if not name.endswith(".json"):
            continue
        for row in json.load(open(os.path.join(args.reviews, name), encoding="utf-8")):
            votes[row["id"]].append(row["human"])

    verdict = {i: Counter(v).most_common(1)[0][0] for i, v in votes.items() if i in samples}

    def rate(key_of, buckets):
        table = defaultdict(lambda: [0, 0])
        for item_id, sample in samples.items():
            if item_id not in verdict:
                continue
            key = key_of(sample["reply"].replace("\n", ""))
            table[key][1] += 1
            table[key][0] += verdict[item_id] == "pass"
        for key in buckets:
            ok, total = table[key]
            if total:
                print(f"  {key:>8}：{ok}/{total}（{ok * 100 // total}%）")

    def by_length(reply):
        n = len(reply)
        if n <= 15:
            return "≤15 字"
        if n <= 30:
            return "16–30 字"
        if n <= 50:
            return "31–50 字"
        if n <= 80:
            return "51–80 字"
        return ">80 字"

    def by_marks(reply):
        n = sum(reply.count(ch) for ch in MARK_SET)
        if n <= 1:
            return "1 个标点"
        if n <= 3:
            return "2–3 个"
        return "4 个以上"

    print("按字数分档：")
    rate(by_length, ["≤15 字", "16–30 字", "31–50 字", "51–80 字", ">80 字"])
    print("\n按分句多少分档：")
    rate(by_marks, ["1 个标点", "2–3 个", "4 个以上"])

    openers = defaultdict(lambda: [0, 0])
    for item_id, sample in samples.items():
        if item_id not in verdict:
            continue
        key = sample["reply"].replace("\n", "")[:2]
        openers[key][1] += 1
        openers[key][0] += verdict[item_id] == "pass"
    print("\n开头两字（至少 5 条，按通过率排序）：")
    for key, (ok, total) in sorted(
        [(k, v) for k, v in openers.items() if v[1] >= 5],
        key=lambda kv: kv[1][0] / kv[1][1],
        reverse=True,
    )[:10]:
        print(f"  「{key}」{ok}/{total}（{ok * 100 // total}%）")

    repeated = Counter(sample["reply"].replace("\n", "") for sample in samples.values())
    dupes = [(text, n) for text, n in repeated.items() if n > 1]
    print(f"\n逐字重复的回复：{len(dupes)} 组")
    for text, n in sorted(dupes, key=lambda kv: -kv[1])[:5]:
        print(f"  ×{n} {text[:40]}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
