# Unity Scene Diff

[Türkçe](README.tr.md)

A Rider plugin that makes git diffs of Unity `.unity` and `.prefab` files readable. Instead of YAML lines it shows which objects, components and Inspector fields changed. The interface is in Turkish.

- **Diff a scene or prefab** (Git log, Local Changes, pull requests, Compare with Branch) and pick **Unity scene** in the diff window's viewer list. The text viewer stays available.
- **By change** ("Değişikliğe göre"): the same edit on many objects is one row, such as "Intensity 10 → 1, 16 objects". Click the count to select those objects in the hierarchy.
- **By hierarchy** ("Hiyerarşiye göre"): the changed objects in their tree, next to an Inspector-like panel with a before and an after column.
- **Real names:** assets, scripts and prefab values are read at each side's own commit, so a reference shows the asset's name instead of a guid.
- **Deleted script fields** are shown in red and struck through; renamed fields show their old name.
- **Unchanged fields** ("Değişmeyen alanlar") adds the other fields of the changed components for context, on prefab instances too.
- **Unimportant differences** ("Önemsiz farklar"), such as float noise or overrides equal to the prefab, are folded and counted.
- **Nothing is dropped silently:** a line the plugin cannot interpret is listed as it is.

Everything runs locally.

## Install

Needs Rider 2026.3 (build 263) or later, a Unity project, and `git` on the PATH if the project is in git. Scenes can be saved as text or as binary (Asset Serialization: Force Text, Mixed or Force Binary).

### From the plugin repository (recommended)

Updates arrive automatically through the IDE.

1. Rider → **Settings → Plugins → ⚙ → Manage Plugin Repositories… → +**, then add:
   ```
   https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest/download/updatePlugins.xml
   ```
2. Search for *Unity Scene Diff* in the **Marketplace** tab → **Install** → restart Rider.

### From disk

1. Download `UnitySceneDiff-<version>.zip` from [Releases](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases). Do not unzip it.
2. **Settings → Plugins → ⚙ → Install Plugin from Disk…** → pick the zip → restart.

Updates do not arrive automatically this way.

## Build

```powershell
./build.ps1                                     # run the tests, build build/distributions/UnitySceneDiff-<ver>.zip
./build.ps1 -History C:\path\to\UnityProject    # also compare the project's whole git history
./release.ps1                                   # GitHub release with the zip and updatePlugins.xml
```

The build compiles with Rider's own JBR against its `lib` folder, without Gradle.

## Command line

The comparison has no IDE dependencies. After a build:

```
java -cp build/classes com.bytelab.unitydiff.core.Cli show <repo> <commit>:<path>   # add --quiet to see folded rows
```

It needs Java 21 or later; Rider's own is in `%LOCALAPPDATA%\Programs\Rider\jbr\bin`.

## How it works

- **Reader** (`UnityFile`, `Parser`): splits the file into its `--- !u!` documents and parses only the ones that differ.
  It handles just the YAML Unity writes and never throws on odd input.
- **Binary files** (`BinaryAsset`): writes a binary asset as the text Unity would have saved, using the type descriptions
  inside the file, so everything after it works the same. An object that does not match its description is kept as raw bytes.
- **Comparison** (`SceneDiff`): turns differences into rows. Each row claims the lines it explains. What remains of a
  document must then read the same on both sides; if not, the rest is reported as raw lines. A gap in the rules
  is therefore visible in the result, never silently dropped.
- **Project lookup** (`Source`, `git/GitSource`): asset names, prefab values and scripts are read at each side's own
  commit. Package sources are not in git and come from `Library/PackageCache`. Without git, `git/DiskSource` reads names from the
  `.meta` files on disk.
- **Folded rows** (`Change.Quiet`): derived values, float noise, overrides equal to the prefab, bookkeeping.
  They are always counted.

A field is reported as deleted from its script only if the script and all its base classes could be read and none
of them serializes it. Partial classes, package scripts and unknown base classes give a plain "removed" instead.

## Viewer

`src/plugin` holds the Rider side; `src/main` must stay free of Rider classes.

- `SceneDiffTool`, `SceneDiffViewer`, `SceneSide`, `Repo`: the diff extension, which commit each side is, background loading.
- `ui/ScenePanel`: header, the two views and the footer. Knows nothing about Rider's diff API, so it can be painted offscreen.
- `ui/ChangeView` (same edit on many objects is one row), `ui/HierarchyTree` with `ui/InspectorView` (before and after columns).
- `ui/Words` holds the Turkish wording; the core only reports enums and Unity's own English names.

The comparison reads git lazily through one pipe, so everything that touches it runs on the viewer's single worker thread.

## Limits

- Unchanged fields of a prefab instance come from the prefab; for a model only the overrides in the scene are known.
- Values and child names inside model files (FBX) are unknown, because they are not stored in the project as text.
- Binary scenes: files saved by the editor since Unity 5 are read, whatever the project's Unity version. Files from a player build
  are not, because they carry no field names. A binary scene that git or an editor once treated as text is damaged for good.
- Outside git, asset, script and prefab names come from the project as it is on disk now: a renamed asset shows its new name,
  a deleted one its guid. Prefab values and script fields are not guessed for old versions; they are only used on the working copy's side.
  Binary scenes also need the version control plugin to hand out bytes. Unity Version Control (Plastic) is supported.
- Rider does not load revisions larger than 20 MB from git, so no viewer opens for them. To raise the limit, add
  `idea.max.vcs.loaded.size.kb=204800` (for 200 MB) under **Help → Edit Custom Properties** and restart.
- Git LFS files have to be downloaded (`git lfs pull`).
- The text view of a converted binary scene is limited to 40 million characters; the scene view is not.
- Script defaults are only compared when they are simple literals.
- The guid index is built from the whole git history on first use and kept in `~/.cache/unity-diff`
  (command line) or in Rider's system folder (viewer). Without git it is built from the `.meta` files on disk.
- The Unity project has to be the root of its git repository for package assets to get their names.
