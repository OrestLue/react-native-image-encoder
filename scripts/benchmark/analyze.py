"""Turns events.jsonl and samples.txt into results.json and a Markdown table.

Usage: python3 analyze.py <output dir>
Needs exiftool on PATH. Output files are read from the simulator's file system while it still
has them, so run this right after the benchmark.
"""
import bisect
import json
import os
import statistics
import subprocess
import sys
import urllib.parse

OUT = sys.argv[1]
events = [json.loads(line) for line in open(os.path.join(OUT, "events.jsonl"))]
samples = []
for line in open(os.path.join(OUT, "samples.txt")):
    parts = line.split()
    if len(parts) == 2:
        samples.append((float(parts[0]), int(parts[1])))
times = [t for t, _ in samples]


def footprint_between(start, end):
    i = bisect.bisect_left(times, start)
    j = bisect.bisect_right(times, end)
    return [b for _, b in samples[i:j]]


def describe(uri):
    path = urllib.parse.unquote(uri[len("file://"):] if uri.startswith("file://") else uri)
    info = json.loads(
        subprocess.run(
            ["exiftool", "-j", "-n", "-ImageWidth", "-ImageHeight", "-Orientation", "-GPSLatitude", path],
            capture_output=True,
            text=True,
        ).stdout
    )[0]
    width, height = info["ImageWidth"], info["ImageHeight"]
    orientation = info.get("Orientation", 1)
    shown = (height, width) if orientation in (5, 6, 7, 8) else (width, height)
    return {
        "size": os.path.getsize(path),
        "width": width,
        "height": height,
        "exif_orientation": orientation,
        "displayed": f"{shown[0]}x{shown[1]}",
        # Every input is a landscape image stored with orientation 6, so it must display portrait.
        "orientation_ok": shown[1] > shown[0],
        "gps": "GPSLatitude" in info,
    }


starts = {}
runs = []
for e in events:
    key = (e.get("kind"), e.get("library"), e.get("input"), e.get("quality"), e.get("run"))
    if e["event"] == "start":
        starts[key] = e
    elif e["event"] in ("end", "error"):
        s = starts[key]
        before = footprint_between(s["host_ms"] - 300, s["host_ms"])
        during = footprint_between(s["host_ms"], e["host_ms"])
        baseline = statistics.median(before) if before else None
        peak = max(during) if during else None
        run = {
            "kind": key[0],
            "library": key[1],
            "input": key[2],
            "quality": key[3],
            "run": key[4],
            "ms": e.get("ms"),
            "error": e.get("error"),
            "baseline_mb": baseline / 2**20 if baseline else None,
            "peak_mb": peak / 2**20 if peak else None,
            "peak_delta_mb": (peak - baseline) / 2**20 if peak and baseline else None,
            "samples": len(during),
        }
        if e["event"] == "end":
            run.update(describe(e["uri"]))
        runs.append(run)

summary = []
for kind in ("speed", "quality"):
    groups = {}
    for r in runs:
        if r["kind"] == kind and not (kind == "speed" and r["run"] == 0):
            groups.setdefault((r["library"], r["input"], r["quality"]), []).append(r)
    for (library, input_name, quality), rs in groups.items():
        ok = [r for r in rs if not r["error"]]
        if not ok:
            summary.append({"kind": kind, "library": library, "input": input_name, "quality": quality, "error": rs[0]["error"]})
            continue
        summary.append(
            {
                "kind": kind,
                "library": library,
                "input": input_name,
                "quality": quality,
                "runs": len(ok),
                "ms_median": statistics.median(r["ms"] for r in ok),
                "ms_all": [r["ms"] for r in ok],
                "peak_delta_mb_median": statistics.median(r["peak_delta_mb"] for r in ok),
                "peak_delta_mb_all": [round(r["peak_delta_mb"], 1) for r in ok],
                "size": ok[-1]["size"],
                "dimensions": f'{ok[-1]["width"]}x{ok[-1]["height"]}',
                "exif_orientation": ok[-1]["exif_orientation"],
                "displayed": ok[-1]["displayed"],
                "orientation_ok": all(r["orientation_ok"] for r in ok),
                "gps": ok[-1]["gps"],
            }
        )

json.dump({"runs": runs, "summary": summary}, open(os.path.join(OUT, "results.json"), "w"), indent=2)

print("| Input | Library | Time, median ms | Peak memory, median MB | Output | Size | Orientation | GPS |")
print("| --- | --- | --- | --- | --- | --- | --- | --- |")
for s in summary:
    if s["kind"] != "speed":
        continue
    if "error" in s:
        print(f'| {s["input"]} | {s["library"]} | error: {s["error"]} | | | | | |')
        continue
    print(
        f'| {s["input"]} | {s["library"]} | {s["ms_median"]:.0f} | {s["peak_delta_mb_median"]:.0f} | '
        f'{s["dimensions"]} (EXIF {s["exif_orientation"]}) | {s["size"] / 1024:.0f} KB | '
        f'{"correct" if s["orientation_ok"] else "wrong"} | {"kept" if s["gps"] else "removed"} |'
    )
print()
print("| Input | Library | q50 | q80 | q92 |")
print("| --- | --- | --- | --- | --- |")
sweep = {}
for s in summary:
    if s["kind"] == "quality" and "error" not in s:
        sweep.setdefault((s["input"], s["library"]), {})[s["quality"]] = s["size"]
for (input_name, library), sizes in sweep.items():
    cells = " | ".join(f"{sizes.get(q, 0) / 1024:.0f} KB" for q in (50, 80, 92))
    print(f"| {input_name} | {library} | {cells} |")
