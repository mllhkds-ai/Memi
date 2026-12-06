"""按场景清单批量取样：每条开一个独立会话，可断点续跑。

    python tools/persona-loop/sample.py --scenarios scenarios.json --out work/samples.jsonl

场景清单是一个 JSON 数组，每条至少要有 user，category 可选：

    [{"category": "feeling", "user": "今天好累啊"}, ...]

每个场景单独一个会话，是为了不让她拿上一轮的上下文加分——
评审看到的只有「这一句 + 这一条回复」。
中断了直接重跑同一条命令，已采到的 id 会跳过。
"""

import argparse
import json
import os
import subprocess
import sys
import threading
from concurrent.futures import ThreadPoolExecutor


def load_scenarios(path):
    with open(path, encoding="utf-8") as fh:
        raw = fh.read().strip()
    rows = json.loads(raw) if raw.startswith("[") else [json.loads(l) for l in raw.splitlines() if l.strip()]
    out = []
    for index, row in enumerate(rows, start=1):
        if isinstance(row, str):
            out.append((index, "unspecified", row))
        elif isinstance(row, (list, tuple)):
            out.append((index, row[0] if len(row) > 1 else "unspecified", row[-1]))
        else:
            out.append((index, row.get("category", "unspecified"), row["user"]))
    return out


def ask(memi, session, text, timeout):
    proc = subprocess.run(
        memi + ["chat", "send", text, "--session", session, "--json", "--timeout", str(timeout)],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    start = (proc.stdout or "").find("{")
    if start < 0:
        return None
    try:
        return json.loads(proc.stdout[start:])
    except json.JSONDecodeError:
        return None


def bubbles(payload):
    if not payload or not payload.get("ok"):
        return []
    return [
        e["message"].get("content", "")
        for e in payload["data"].get("events", [])
        if e.get("type") == "bubble_committed"
    ]


def main():
    parser = argparse.ArgumentParser(description="按场景清单取样")
    parser.add_argument("--scenarios", required=True, help="场景清单 JSON / JSONL")
    parser.add_argument("--out", required=True, help="输出 JSONL（可续跑）")
    parser.add_argument("--prefix", default="s-loop", help="会话 id 前缀，每轮换一个")
    parser.add_argument("--workers", type=int, default=3, help="并发数；真机上 3 比较稳")
    parser.add_argument("--memi", default="tools/memi/memi.py", help="memi CLI 路径")
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()

    scenarios = load_scenarios(args.scenarios)
    memi = [sys.executable, args.memi]

    done = set()
    if os.path.exists(args.out):
        with open(args.out, encoding="utf-8") as fh:
            done = {json.loads(line)["id"] for line in fh if line.strip()}
    todo = [s for s in scenarios if s[0] not in done]
    print(f"共 {len(scenarios)} 条，已完成 {len(done)}，待采 {len(todo)}，并发 {args.workers}", flush=True)

    lock = threading.Lock()
    failures = []

    def one(item):
        index, category, text = item
        for attempt in (1, 2):
            payload = ask(memi, f"{args.prefix}-{index}", text, args.timeout)
            got = bubbles(payload)
            if got:
                record = {"id": index, "category": category, "user": text, "reply": "\n".join(got)}
                with lock:
                    with open(args.out, "a", encoding="utf-8") as fh:
                        fh.write(json.dumps(record, ensure_ascii=False) + "\n")
                    print(f"[{index:03d}] {text[:16]} -> {record['reply'][:26]}", flush=True)
                return
            if attempt == 2:
                with lock:
                    failures.append(index)

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        list(pool.map(one, todo))

    total = sum(1 for _ in open(args.out, encoding="utf-8"))
    print(f"\n完成 {total}/{len(scenarios)}，失败 {len(failures)}")
    if failures:
        print(f"失败的 id：{failures}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
