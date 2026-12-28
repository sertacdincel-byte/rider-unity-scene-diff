# Unity Scene Diff: development

[← Back to the README](../README.md)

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
java -cp build/classes com.byteplugins.unitydiff.core.Cli show <repo> <commit>:<path>   # add --quiet to see folded rows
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
