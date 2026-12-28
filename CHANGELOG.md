# Changelog

## 1.2.0 — 2026-12-28

- New plugin id, under the BYTE name. Rider sees this version as a new plugin and does not offer it as an update: install it once, then restart Rider. It takes the place of the older version.

## 1.1.2 — 2026-12-28

- The vendor is now shown as BYTE.

## 1.1.1 — 2026-12-28

- Plugin icon in the same style as the other BYTE plugins.
- Clearer description, with links to the documentation.

## 1.1.0 — 2026-12-26

- Scenes and prefabs saved in Unity's binary format are read, on either side of a diff, without needing Unity.
- "Go to line" on a binary scene opens the same scene as Unity text.
- Old versions of binary scenes are also read from Unity Version Control (Plastic).
- Without git, asset, script and prefab names come from the project on disk.
- Git LFS files that have been downloaded are read.
- Very large scenes need far less memory.

## 1.0.1 — 2026-12-25

First public release. A "Unity scene" viewer in the diff window for `.unity` and `.prefab` files, with a view by change and a view by hierarchy.

Changes since the 1.0.0 test build:

- **Unchanged fields** ("Değişmeyen alanlar") work on prefab instances: the fields are read from the prefab at each side's own commit.
- A field that differs only because the prefab file changed says so.
- References that went back to the prefab's value are no longer shown as missing.
- With several objects selected, fields on which they disagree are marked.

## 1.0.0 — 2026-12-25

- Test build, not published.
