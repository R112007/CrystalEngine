$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$cache = Join-Path $PSScriptRoot '../.gradle/packr/v4'
New-Item -ItemType Directory -Force -Path $cache | Out-Null
$hashes = @{
    'packr.jar' = 'c6fccd2e587f0e7ef3b135847528c0a1df9f8e02373a03fa40dad2de38d7f527'
    'jre-windows64.zip' = '03aeff05920d8d74072dbb1544a42ce3ffb0d6d7dcea65f8ce1aa18d9e2d920c'
}
foreach ($name in $hashes.Keys) {
    $path = Join-Path $cache $name
    if (!(Test-Path -LiteralPath $path) -or (Get-FileHash -LiteralPath $path).Hash -ne $hashes[$name]) {
        Invoke-WebRequest "https://github.com/Anuken/MindustryJreBuilds/releases/download/v4/$name" -OutFile "$path.part"
        if ((Get-FileHash -LiteralPath "$path.part").Hash -ne $hashes[$name]) { throw "SHA256 mismatch for $name" }
        Move-Item -LiteralPath "$path.part" -Destination $path -Force
    }
}
Expand-Archive -LiteralPath "$cache/jre-windows64.zip" -DestinationPath $cache -Force
if (!(Test-Path -LiteralPath "$cache/jre-windows64/bin/server/jvm.dll")) { throw 'Missing Windows JVM' }
Write-Host "Windows Packr ready in $cache"
