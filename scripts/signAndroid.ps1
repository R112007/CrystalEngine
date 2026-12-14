param(
    [string]$KeyStore = "$HOME/Downloads/crystalEngine.jks",
    [string]$Alias = "crystalengine-alias",
    [string]$BuildTools
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (!$BuildTools) {
    $sdk = $env:ANDROID_HOME ?? $env:ANDROID_SDK_ROOT ?? "$env:LOCALAPPDATA/Android/Sdk"
    $BuildTools = Get-ChildItem "$sdk/build-tools" -Directory |
        Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' -and (Test-Path "$($_.FullName)/apksigner.bat") } |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1 -ExpandProperty FullName
}
$apk = (Resolve-Path "$root/work/android/build/outputs/apk/release/android-release-unsigned.apk").Path
$key = (Resolve-Path -LiteralPath $KeyStore).Path
$dest = New-Item -ItemType Directory -Force -Path "$root/work/deploy"
$tmp = Join-Path $dest.FullName ("release-" + [guid]::NewGuid() + ".apk")
try {
    & "$BuildTools/zipalign.exe" -c 4 $apk
    if ($LASTEXITCODE) { throw 'APK alignment check failed' }
    & "$BuildTools/apksigner.bat" sign --ks $key --ks-key-alias $Alias --v4-signing-enabled false --out $tmp $apk
    if ($LASTEXITCODE) { throw 'Signing failed' }
    & "$BuildTools/apksigner.bat" verify --verbose --print-certs $tmp
    if ($LASTEXITCODE) { throw 'Signature verification failed' }
    Move-Item -LiteralPath $tmp -Destination "$dest/CrystalEngine-release.apk" -Force
    Write-Output "$dest/CrystalEngine-release.apk"
} finally {
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp }
}
