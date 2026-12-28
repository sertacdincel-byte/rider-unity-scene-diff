<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="src/plugin/resources/META-INF/pluginIcon_dark.svg">
  <img src="src/plugin/resources/META-INF/pluginIcon.svg" width="96" height="96" alt="Unity Scene Diff icon">
</picture>

# Unity Scene Diff

**Read diffs of Unity scenes and prefabs as objects and fields, not as YAML.**

[![Latest release](https://img.shields.io/github/v/release/sertacdincel-byte/rider-unity-scene-diff?label=release&color=3574F0)](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest) ![Rider 2026.3+](https://img.shields.io/badge/Rider-2026.3%2B-6C707E)

<b>English</b> · <a href="README.tr.md">Türkçe</a>

[Install](#install) · [Usage](#usage) · [Troubleshooting](#troubleshooting) · [Changelog](CHANGELOG.md)

</div>

<div align="center">
  <img src="docs/images/hierarchy.png" width="860" alt="Diff of a sample scene: changed objects on the left, before and after values on the right">
  <br>
  <sub>Diff of a sample scene: changed objects on the left, before and after values on the right</sub>
</div>

## What it does

A small edit in a Unity scene can change hundreds of YAML lines. This plugin adds a viewer to Rider's diff window that shows which objects, components and Inspector fields changed, with real asset names instead of guids.

Everything runs locally. The viewer's own buttons and labels are in Turkish; this page gives the English meaning.

## Features

| Feature | What you get |
|---|---|
| **By hierarchy ("Hiyerarşiye göre")** | Changed objects in their tree, next to an Inspector-like before and after panel |
| **By change ("Değişikliğe göre")** | The same edit on many objects is one row, such as "Intensity 1 → 2.5" on every lamp |
| **Real names** | Assets, scripts and prefab values are read at each side's own commit |
| **Script changes** | Fields deleted from a script are struck through; renamed fields show their old name |
| **Less noise** | Unimportant differences ("Önemsiz farklar"), such as float noise, are folded and counted |
| **Text and binary scenes** | Both formats are read, without needing Unity |
| **Nothing is dropped silently** | A line the plugin cannot interpret is listed as it is |

## Requirements

| What | Version or detail |
|---|---|
| **Rider** | 2026.3 (build 263) or later |
| **Unity project** | Scenes saved as text or binary (Force Text, Mixed or Force Binary) |
| **Git** | `git` on the PATH, if the project is in Git |

## Install

### Recommended: from the plugin repository

Set it up once, and updates arrive through Rider by themselves.

1. In Rider, open **Settings → Plugins**, click the **⚙** icon at the top and choose **Manage Plugin Repositories…**
2. Press **+**, paste this address and press **OK**:

   ```
   https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest/download/updatePlugins.xml
   ```

3. In the **Marketplace** tab, search for **Unity Scene Diff** and press **Install**.
4. Restart Rider.

**Have a version older than 1.2.0?** Rider does not update it by itself, because 1.2.0 has a new plugin id. Follow the steps above once; the new version takes the place of the old one.

**Does it work?** Open a diff of a `.unity` or `.prefab` file and pick **Unity scene** in the viewer list of the diff window.

<details>
<summary><b>Install from a zip file</b></summary>

<br>

1. Download `UnitySceneDiff-<version>.zip` from the [latest release](https://github.com/sertacdincel-byte/rider-unity-scene-diff/releases/latest). Do not unzip it.
2. Choose **Settings → Plugins → ⚙ → Install Plugin from Disk…** and pick the zip.
3. Restart Rider.

Updates do not arrive by themselves this way.

</details>

<details>
<summary><b>Uninstall</b></summary>

<br>

**Settings → Plugins → Installed → Unity Scene Diff → Uninstall**, then restart Rider.

</details>

## Usage

<div align="center"><img src="docs/images/changes.png" width="720" alt="The same scene, grouped by change"></div>

1. Open a diff of a scene or prefab from the Git log, Local Changes, a pull request or **Compare with Branch**.
2. Pick **Unity scene** in the viewer list. The text viewer stays available.
3. Switch between **Değişikliğe göre** (by change) and **Hiyerarşiye göre** (by hierarchy).
4. In the view by change, click the object count of a row to select those objects in the hierarchy.
5. Turn on **Değişmeyen alanlar** (unchanged fields) for context, or **Önemsiz farklar** (unimportant differences) to see what was folded.
6. Double-click a row to go to its line in the text diff.

## Good to know

- **Models (FBX):** values and child names inside them are unknown; only the overrides in the scene are shown.
- **Binary scenes:** files saved by the editor since Unity 5 are read. Files from a player build are not, because they carry no field names. A binary scene that Git or an editor once treated as text is damaged for good.
- **Outside Git,** for example in Unity Version Control (Plastic), names come from the project as it is on disk now: a renamed asset shows its new name, a deleted one its guid. Prefab values and script fields are not guessed for old versions.
- **Git LFS** files have to be downloaded (`git lfs pull`).
- **The first diff can take longer,** because the list of asset names is built from the whole Git history, or from the `.meta` files without Git.
- Script defaults are only compared when they are simple literals.
- For the names of package assets, the Unity project has to be the root of its Git repository.
- The text view of a converted binary scene is limited to 40 million characters; the scene view is not.

## Troubleshooting

| Symptom | What to do |
|---|---|
| No viewer opens for a very large scene | Rider does not load revisions over 20 MB from Git. Add `idea.max.vcs.loaded.size.kb=204800` (200 MB) under **Help → Edit Custom Properties** and restart. |
| The text diff opens instead | Pick **Unity scene** in the viewer list of the diff window. |
| Assets appear as guids | The asset is unknown on that side. Check that `git` is on the PATH and that the project is the root of its repository. |
| *Unity Scene Diff* is not in the Marketplace tab | Check the address under **Manage Plugin Repositories…**, and that your computer can reach github.com. |

Still stuck? Open **Help → Show Log in Explorer**, search `idea.log` for `unitydiff` and [open an issue](https://github.com/sertacdincel-byte/rider-unity-scene-diff/issues).

## Development

Building, releasing and how the code works: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md). What changed in each version: [CHANGELOG.md](CHANGELOG.md).
