# Compiles the comparison core, runs its tests and builds build/distributions/UnitySceneDiff-<version>.zip
# against the locally installed Rider.
# The core is compiled without Rider's jars on purpose: it has to stay usable from the command line.
# With -History it also compares every scene and prefab change of a Unity project's git history;
# -Since limits that to recent commits.
# With -RepositoryUrl it also writes updatePlugins.xml for a custom plugin repository hosted at that URL.
# Usage: ./build.ps1 [-RiderHome <path>] [-History <Unity project>] [-Since 2026-01-01] [-RepositoryUrl https://host/path]
param(
    [string]$RiderHome = "$env:LOCALAPPDATA\Programs\Rider",
    [string]$History,
    [string]$Since,
    [string]$RepositoryUrl
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$javac = Join-Path $RiderHome 'jbr\bin\javac.exe'
$java = Join-Path $RiderHome 'jbr\bin\java.exe'
if (-not (Test-Path $javac)) { throw "javac not found at $javac; pass -RiderHome" }

$build = Join-Path $root 'build'
$classes = Join-Path $build 'classes'
$tests = Join-Path $build 'test-classes'
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force $classes, $tests | Out-Null

$sources = @(Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& $javac --release 21 -Xlint:all -encoding UTF-8 -d $classes @sources
if ($LASTEXITCODE) { throw 'javac failed' }
$testSources = @(Get-ChildItem (Join-Path $root 'src\test\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& $javac --release 21 -Xlint:all -encoding UTF-8 -cp $classes -d $tests @testSources
if ($LASTEXITCODE) { throw 'javac failed for the tests' }

& $java -cp "$classes;$tests" com.byteplugins.unitydiff.core.CoreTest
if ($LASTEXITCODE) { throw 'core tests failed' }

$plugin = Join-Path $build 'plugin'
New-Item -ItemType Directory -Force $plugin | Out-Null
$pluginSources = @(Get-ChildItem (Join-Path $root 'src\plugin\java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& $javac --release 21 -nowarn -proc:none -encoding UTF-8 -cp "$classes;$RiderHome\lib\*" -d $plugin @pluginSources
if ($LASTEXITCODE) { throw 'javac failed for the Rider viewer' }
Copy-Item (Join-Path $root 'src\plugin\resources\*') $plugin -Recurse

if ($History) {
    $log = @()
    if ($Since) { $log += "--since=$Since" }
    & $java -Xmx4g -cp $classes com.byteplugins.unitydiff.core.Cli history $History @log -- '*.unity' '*.prefab'
    if ($LASTEXITCODE) { throw 'history check found problems' }
}

[xml]$descriptor = Get-Content (Join-Path $plugin 'META-INF\plugin.xml') -Encoding UTF8
$info = $descriptor.'idea-plugin'
$version = $info.version

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$jar = Join-Path $build 'unityscenediff.jar'
$z = [IO.Compression.ZipFile]::Open($jar, 'Create')
try {
    foreach ($dir in $classes, $plugin) {
        foreach ($f in Get-ChildItem $dir -Recurse -File) {
            $rel = $f.FullName.Substring($dir.Length).TrimStart('\').Replace('\', '/')
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $f.FullName, $rel) | Out-Null
        }
    }
} finally { $z.Dispose() }

$dist = Join-Path $build 'distributions'
New-Item -ItemType Directory -Force $dist | Out-Null
$zipPath = Join-Path $dist "UnitySceneDiff-$version.zip"
$z = [IO.Compression.ZipFile]::Open($zipPath, 'Create')
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $jar, 'UnitySceneDiff/lib/unityscenediff.jar') | Out-Null
} finally { $z.Dispose() }
Write-Host "Built $zipPath"
Write-Host ("SHA-256 " + (Get-FileHash $zipPath -Algorithm SHA256).Hash)

if ($RepositoryUrl) {
    $zipName = Split-Path $zipPath -Leaf
    $base = $RepositoryUrl.TrimEnd('/')
    $esc = { param($s) [Security.SecurityElement]::Escape($s) }
    $repo = @"
<?xml version="1.0" encoding="UTF-8"?>
<plugins>
  <plugin id="$(& $esc $info.id)" url="$(& $esc "$base/$zipName")" version="$(& $esc $version)">
    <idea-version since-build="$(& $esc $info.'idea-version'.'since-build')"/>
    <name>$(& $esc $info.name)</name>
    <vendor>$(& $esc $info.vendor)</vendor>
    <description><![CDATA[$($info.description.'#cdata-section')]]></description>
    <change-notes><![CDATA[$($info.'change-notes'.'#cdata-section')]]></change-notes>
  </plugin>
</plugins>
"@
    $repoPath = Join-Path $dist 'updatePlugins.xml'
    [IO.File]::WriteAllText($repoPath, $repo, (New-Object Text.UTF8Encoding $false))
    Write-Host "Wrote $repoPath -> upload it next to $zipName at $base/"
}
