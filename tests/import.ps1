$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $root 'work/server/build/libs/server-release.jar'
$folder = Join-Path $root ('.codex-temp/import-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $folder | Out-Null
javac -encoding UTF-8 -cp $jar -d $folder "$PSScriptRoot/VanillaImportTest.java"
if ($LASTEXITCODE) { throw 'Test compilation failed' }
java -cp "$folder$([IO.Path]::PathSeparator)$jar" crystalengine.VanillaImportTest $folder "$root/work/core/assets/maps/default/caldera.msav"
if ($LASTEXITCODE) { throw 'Import test failed' }
