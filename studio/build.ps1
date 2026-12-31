param(
    [string]$WorldPainterHome = "$PSScriptRoot/../.local/wp/WorldPainter",
    [string]$BlockTextures = "$PSScriptRoot/../.local/assets/textures/block",
    [string]$Annotations = "$PSScriptRoot/../.local/annotations.jar"
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/..").Path
$lib = (Resolve-Path "$WorldPainterHome/lib").Path
$annotationsPath = (Resolve-Path $Annotations).Path
$classes = "$root/.local/classes"
New-Item -Type Directory -Force $classes | Out-Null
$core = "$root/WorldPainter/WPCore/src/main/java/org/pepsoft/worldpainter/studio"
$gui = "$root/WorldPainter/WPGUI/src/main/java/org/pepsoft/worldpainter"
$sources = (Get-ChildItem "$core/*.java").FullName
& javac --release 17 -encoding UTF-8 -proc:none -cp "$annotationsPath;$lib/*" -d $classes @sources "$gui/Main.java" "$gui/App.java" "$gui/SurfaceStudio.java"
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
$jar = "$root/.local/surface-studio.jar"
Copy-Item "$root/WorldPainter/WPCore/src/main/resources/org/pepsoft/worldpainter/studio/block-atlas.html" "$classes/org/pepsoft/worldpainter/studio/"
& jar --create --file $jar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'Packaging failed' }
# The optional private updater requires the official install4j launcher.
# WorldPainter supplies replacements for classes from DynmapCore.
$deps = @("$lib/WPDynmapPreviewer.jar") + (Get-ChildItem "$lib/*.jar" -Exclude WPDynmapPreviewer.jar).FullName
$bin = (Resolve-Path "$WorldPainterHome/bin").Path
$classpath = "$jar;" + ($deps -join ";")
@"
@echo off
java "-Dstudio.textures=$BlockTextures" "-Dorg.pepsoft.worldpainter.classifier=studio" "-Djava.library.path=$bin" "-Dstudio.library=$root/.local/blueprints" -cp "$classpath" org.pepsoft.worldpainter.Main
"@ | Set-Content -Encoding ascii "$root/.local/WorldPainter-Studio.cmd"
@{mcpServers=@{worldpainter=@{command='java';args=@('-Djava.awt.headless=true','-cp',$classpath,"-Dstudio.assets=$root/.local/assets",
    'org.pepsoft.worldpainter.studio.StudioServer','--new',"$root/.local/Studio.world")}}} |
    ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 "$root/.local/mcp.json"
Write-Output "Created launcher, overlay JAR and mcp.json in $root/.local"

(Get-Content "$root/.local/WorldPainter-Studio.cmd").Replace('org.pepsoft.worldpainter.Main','org.pepsoft.worldpainter.studio.BlockStudio') |
    Set-Content -Encoding ascii "$root/.local/Block-Studio.cmd"
