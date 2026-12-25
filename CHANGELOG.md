# Changelog

## 1.0.1 — 2026-12-25

First public release. A "Unity scene" viewer in the diff window for `.unity` and `.prefab` files, with a view by change and a view by hierarchy.

Changes since the 1.0.0 test build:

- **Unchanged fields** ("Değişmeyen alanlar") work on prefab instances: the fields are read from the prefab at each side's own commit.
- A field that differs only because the prefab file changed says so.
- References that went back to the prefab's value are no longer shown as missing.
- With several objects selected, fields on which they disagree are marked.

## 1.0.0 — 2026-12-25

- Test build, not published.
