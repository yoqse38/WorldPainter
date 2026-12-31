# Read only block rendering resources from the official version matching the Java exporter.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path "$PSScriptRoot/../.local").Path
$manifest = Invoke-RestMethod 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
$version = $manifest.versions | Where-Object id -eq '1.19' | Select-Object -First 1
if ($version.url -notlike 'https://piston-meta.mojang.com/*') {throw 'Unexpected metadata host'}
$meta = Invoke-RestMethod $version.url
$client = $meta.downloads.client
if ($client.url -notlike 'https://piston-data.mojang.com/*') {throw 'Unexpected asset host'}
$tmp = Join-Path $root "assets-$([guid]::NewGuid()).tmp"
try {
    Invoke-WebRequest $client.url -OutFile $tmp
    if ((Get-FileHash -Algorithm SHA1 $tmp).Hash -ne $client.sha1) {throw 'Client checksum mismatch'}
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($tmp)
    try {
        $count = 0
        foreach ($entry in $zip.Entries) {
            if ($entry.FullName -cmatch '^assets/minecraft/((?:textures/block/[a-z0-9_]+\.png|(?:blockstates|models/block)/[a-z0-9_]+\.json))$') {
                $dest = Join-Path "$root/assets" $Matches[1]
                [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest)) | Out-Null
                if (!(Test-Path -LiteralPath $dest)) { [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$dest); $count++ }
            }
        }
        Write-Output "Verified Java $($version.id) archive. Added $count block resources."
    } finally { $zip.Dispose() }
} finally { if (Test-Path -LiteralPath $tmp) {Remove-Item -LiteralPath $tmp} }
