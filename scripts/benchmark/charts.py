"""Draws the benchmark charts in docs/ from docs/benchmark-results.json.

Usage: python3 scripts/benchmark/charts.py
Writes a light and a dark variant of each chart, for <picture> in the README.
"""
import json
import os
from html import escape

ROOT = os.path.join(os.path.dirname(__file__), "..", "..")
DOCS = os.path.join(ROOT, "docs")
data = json.load(open(os.path.join(DOCS, "benchmark-results.json")))

LIBRARIES = [
    ("react-native-image-encoder", "react-native-image-encoder"),
    ("react-native-compressor", "react-native-compressor 2.0.6"),
    ("@bam.tech/react-native-image-resizer", "@bam.tech/react-native-image-resizer 3.0.11"),
]
INPUTS = ["12 MP JPEG", "12 MP HEIC", "48 MP JPEG"]
CAPTION = (
    "iPhone 17 simulator, iOS 26.5, Release build, Apple M4. Longest side 2560, quality 80. "
    "Median of 5 runs after 1 warm-up."
)
FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', Helvetica, Arial, sans-serif"

THEMES = {
    "light": {
        "text": "#1f2328",
        "muted": "#59636e",
        "grid": "#d1d9e0",
        "bars": ["#0969da", "#818b98", "#c8d1da"],
    },
    "dark": {
        "text": "#f0f6fc",
        "muted": "#9198a1",
        "grid": "#3d444d",
        "bars": ["#4493f8", "#9198a1", "#3d444d"],
    },
}

WIDTH = 760
LABEL_W = 110
VALUE_W = 70
BAR_H = 16
BAR_GAP = 4
GROUP_GAP = 16


def speed(library, input_name):
    for s in data["summary"]:
        if s["kind"] == "speed" and s["library"] == library and s["input"] == input_name:
            return s
    raise KeyError((library, input_name))


def text(x, y, value, theme, size=13, weight="normal", fill=None, anchor="start"):
    return (
        f'<text x="{x}" y="{y}" font-family="{FONT}" font-size="{size}" font-weight="{weight}" '
        f'fill="{fill or theme["text"]}" text-anchor="{anchor}">{escape(value)}</text>'
    )


def legend(y, theme, names):
    parts, x = [], 0
    for i, name in enumerate(names):
        parts.append(f'<rect x="{x}" y="{y - 10}" width="12" height="12" rx="2" fill="{theme["bars"][i]}"/>')
        parts.append(text(x + 18, y, name, theme, size=12, fill=theme["muted"] if i else theme["text"]))
        x += 18 + len(name) * 6.6 + 22
    return parts


def panel(y, title, unit, values, theme):
    """values: {group label: [value per library]}, in display order."""
    parts = [text(0, y, title, theme, size=14, weight="600")]
    y += 14
    top = y
    peak = max(v for row in values.values() for v in row)
    plot_w = WIDTH - LABEL_W - VALUE_W
    for input_name, row in values.items():
        group_h = len(row) * BAR_H + (len(row) - 1) * BAR_GAP
        parts.append(text(0, y + group_h / 2 + 4, input_name, theme, size=12, fill=theme["muted"]))
        for i, value in enumerate(row):
            w = max(2, plot_w * value / peak)
            parts.append(
                f'<rect x="{LABEL_W}" y="{y}" width="{w:.1f}" height="{BAR_H}" rx="3" fill="{theme["bars"][i]}"/>'
            )
            parts.append(
                text(LABEL_W + w + 6, y + BAR_H - 4, f"{value:,.0f} {unit}", theme, size=12,
                     weight="600" if i == 0 else "normal", fill=theme["text"] if i == 0 else theme["muted"])
            )
            y += BAR_H + BAR_GAP
        y += GROUP_GAP - BAR_GAP
    parts.insert(1, f'<line x1="{LABEL_W}" y1="{top - 4}" x2="{LABEL_W}" y2="{y - GROUP_GAP + 4}" stroke="{theme["grid"]}"/>')
    return parts, y


def svg(parts, height):
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{WIDTH}" height="{height:.0f}" '
        f'viewBox="0 0 {WIDTH} {height:.0f}">\n' + "\n".join(parts) + "\n</svg>\n"
    )


def benchmark_chart(theme):
    parts = legend(14, theme, [label for _, label in LIBRARIES])
    y = 48
    time_values = {i: [speed(lib, i)["ms_median"] for lib, _ in LIBRARIES] for i in INPUTS}
    p, y = panel(y, "Time per image", "ms", time_values, theme)
    parts += p
    y += 18
    memory_values = {i: [speed(lib, i)["peak_delta_mb_median"] for lib, _ in LIBRARIES] for i in INPUTS}
    p, y = panel(y, "Peak memory added during the call", "MB", memory_values, theme)
    parts += p
    y += 8
    parts.append(text(0, y, CAPTION, theme, size=11, fill=theme["muted"]))
    return svg(parts, y + 8)


def quality_chart(theme):
    sizes = {}
    for s in data["summary"]:
        if s["kind"] == "quality":
            sizes[(s["library"], s["input"], s["quality"])] = s["size"] / 1024
    libs = LIBRARIES[:2]
    parts = legend(14, theme, [label for _, label in libs])
    y = 48
    for input_name in INPUTS[:2]:
        values = {f"quality {q}": [sizes[(lib, input_name, q)] for lib, _ in libs] for q in (50, 80, 92)}
        p, y = panel(y, f"Output size, {input_name}", "KB", values, theme)
        parts += p
        y += 18
    parts.append(
        text(0, y - 10, "iPhone 17 simulator, iOS 26.5, Release build. Longest side 2560, one run per quality.",
             theme, size=11, fill=theme["muted"])
    )
    return svg(parts, y - 2)


for name, theme in THEMES.items():
    with open(os.path.join(DOCS, f"benchmark-{name}.svg"), "w") as f:
        f.write(benchmark_chart(theme))
    with open(os.path.join(DOCS, f"benchmark-quality-{name}.svg"), "w") as f:
        f.write(quality_chart(theme))
print("written")
