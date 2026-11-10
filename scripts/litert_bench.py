#!/usr/bin/env python3
"""LiteRT-LM benchmark logs to records, and one table for three engines.

    scripts/litert_bench.py parse LOG [LOG ...] > litert.json
    scripts/litert_bench.py table OUT > summary.md

`parse` reads the output of `litert_lm_main --benchmark` (one file per run)
and writes one record per test, in llama-bench's columns: a run with a
P-token prompt and N decode tokens gives pp<P> and tg<N> at depth P. The
first iteration of every run is a warm-up and is dropped (llama-bench and
aether bench run theirs outside the samples). The file name says the
backend and the speculative-decoding mode: <backend>-spec<mode>-p<P>-r<R>.log.

`table` reads OUT/<backend>/round*-{llama.cpp,aether}-*.json (from the
engine's bench/compare.sh) and OUT/<backend>/litert-*.log, and prints one
table per backend: the median tokens per second with min-max, pooled over
every repetition of every round, as bench/compare.py reports them. The files
differ (GGUF for two engines, .litertlm for LiteRT-LM), so rows are matched
on the test alone. LiteRT-LM's decode after a 32-token prompt goes in the
depth-0 row, and is marked so.

Only the standard library.
"""

import glob
import json
import os
import re
import statistics
import sys

SHORT_PROMPT = 32  # LiteRT-LM decode after a prompt this short counts as depth 0.
NAME = re.compile(r"(?P<backend>[a-z]+)-spec(?P<spec>[a-z]+)-p(?P<p>\d+)-r\d+\.log$")
NUM = r"([0-9]+(?:\.[0-9]+)?)"


def parse_log(path):
    """One run's per-iteration numbers; the aggregated block is skipped."""
    text = open(path, errors="replace").read()
    text = text.split("Aggregated BenchmarkInfo")[0]
    found = {
        "prefill": [float(x) for x in re.findall(r"Prefill Speed: " + NUM + r" tokens/sec", text)],
        "decode": [float(x) for x in re.findall(r"Decode Speed: " + NUM + r" tokens/sec", text)],
        "ttft_s": [float(x) for x in re.findall(r"Time to first token: " + NUM + r" s", text)],
    }
    # Drop the warm-up iteration when there is more than one.
    for k, v in found.items():
        if len(v) > 1:
            found[k] = v[1:]
    peak = re.findall(r"Peak system ram usage: " + NUM + r" ?MB", text)
    private = re.findall(r"Peak private footprint: " + NUM + r" ?MB", text)
    found["peak_mb"] = max(map(float, peak)) if peak else None
    found["private_mb"] = max(map(float, private)) if private else None
    return found


def records(path, n_gen):
    m = NAME.search(os.path.basename(path))
    if not m:
        sys.exit(f"{path}: expected <backend>-spec<mode>-p<P>-r<R>.log")
    p = int(m["p"])
    got = parse_log(path)
    # A runner that ignores --benchmark_prefill_tokens runs its own prompt:
    # its numbers are not for this test.
    sizes = {int(x) for x in re.findall(r"Prefill Turn \d+: Processed (\d+) tokens", open(path, errors="replace").read())}
    if sizes and sizes != {p}:
        sys.exit(f"{path}: prefilled {sorted(sizes)} tokens, not {p}: the runner ignored the benchmark flags")
    base = {"model_filename": "litert", "backend": m["backend"], "spec": m["spec"], "n_threads": 0}
    out = []
    if got["prefill"]:
        out.append({**base, "n_prompt": p, "n_gen": 0, "n_depth": 0, "samples_ts": got["prefill"]})
    if got["decode"]:
        out.append({**base, "n_prompt": 0, "n_gen": n_gen, "n_depth": 0 if p <= SHORT_PROMPT else p,
                    "after_prompt": p, "samples_ts": got["decode"]})
    for r in out:
        r["ttft_s"] = got["ttft_s"]
        r["peak_mb"] = got["peak_mb"]
        r["private_mb"] = got["private_mb"]
    return out


def test_name(p, g, d):
    name = f"pp{p}" if g == 0 else f"tg{g}" if p == 0 else f"pp{p}+tg{g}"
    return name + (f" @ d{d}" if d else "")


def cell(samples):
    if not samples:
        return "—"
    return f"{statistics.median(samples):.1f} ({min(samples):.1f}–{max(samples):.1f})"


def table(out):
    n_gen = int(os.environ.get("N_GEN", "128"))
    lines = []
    for bdir in sorted(d for d in glob.glob(os.path.join(out, "*")) if os.path.isdir(d)):
        backend = os.path.basename(bdir)
        cells = {}  # (p, g, d) -> engine -> samples
        engines = []
        notes = set()

        def add(engine, rec):
            key = (rec["n_prompt"], rec["n_gen"], rec.get("n_depth", 0))
            cells.setdefault(key, {}).setdefault(engine, []).extend(rec["samples_ts"])
            if engine not in engines:
                engines.append(engine)

        for engine in ("llama.cpp", "aether"):
            for f in sorted(glob.glob(os.path.join(bdir, f"round*-{engine}-*.json"))):
                text = open(f).read().strip()
                if not text:
                    continue
                recs = json.loads(text) if text.startswith("[") else [json.loads(l) for l in text.splitlines() if l.strip()]
                for r in recs:
                    add(engine, r)
        extra = {}  # engine -> {ttft, peak, private}
        for f in sorted(glob.glob(os.path.join(bdir, "litert-*.log"))):
            for r in records(f, n_gen):
                engine = "LiteRT-LM" if r["spec"] == "off" else f"LiteRT-LM spec {r['spec']}"
                add(engine, r)
                if r["n_gen"] and r["n_depth"] == 0:
                    notes.add(r["after_prompt"])
                e = extra.setdefault(engine, {"ttft": {}, "peak": [], "private": []})
                if r["n_gen"] == 0:
                    e["ttft"].setdefault(r["n_prompt"], []).extend(r["ttft_s"])
                    if r["peak_mb"] is not None:
                        e["peak"].append(r["peak_mb"])
                    if r["private_mb"] is not None:
                        e["private"].append(r["private_mb"])
        if not cells:
            continue
        lines.append(f"## {backend}")
        lines.append("")
        head = ["test"] + [f"{e} t/s" for e in engines]
        lines.append("| " + " | ".join(head) + " |")
        lines.append("| --- |" + " ---: |" * len(engines))
        for key in sorted(cells, key=lambda k: (k[2], k[1] > 0, k[0], k[1])):
            p, g, d = key
            lines.append("| " + " | ".join([test_name(p, g, d)] + [cell(cells[key].get(e, [])) for e in engines]) + " |")
        lines.append("")
        lines.append("Median tokens per second (min–max over every repetition of every round).")
        if notes:
            ps = ", ".join(str(p) for p in sorted(notes))
            lines.append(f"LiteRT-LM's tg rows at depth 0 are its decode after a {ps}-token prompt "
                         "(its benchmark always prefills first).")
        if extra:
            lines.append("")
            lines.append("| LiteRT-LM | time to first token | peak RAM | peak private |")
            lines.append("| --- | --- | ---: | ---: |")
            for engine, e in extra.items():
                ttft = ", ".join(f"pp{p}: {statistics.median(v) * 1000:.0f} ms" for p, v in sorted(e["ttft"].items()) if v)
                peak = f"{max(e['peak']):.0f} MB" if e["peak"] else "—"
                private = f"{max(e['private']):.0f} MB" if e["private"] else "—"
                lines.append(f"| {engine} | {ttft or '—'} | {peak} | {private} |")
        lines.append("")
    print("\n".join(lines))


def main():
    if len(sys.argv) < 3 or sys.argv[1] not in ("parse", "table"):
        print(__doc__)
        sys.exit(2)
    if sys.argv[1] == "parse":
        n_gen = int(os.environ.get("N_GEN", "128"))
        print(json.dumps([r for f in sys.argv[2:] for r in records(f, n_gen)], indent=1))
    else:
        table(sys.argv[2])


if __name__ == "__main__":
    main()
