param(
    [Parameter(Mandatory)][string]$ClajSource,
    [int]$RelayPort = 17794,
    [int]$RoomPort = 17795,
    [switch]$BundledClaj,
    [string]$ClajJar
)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $root 'work/server/build/libs/server-release.jar'
$build = ((Get-Content "$root/version.properties" | Where-Object { $_ -like 'mindustryVersion=*' }) -split '[=.]')[1]
$source = (Resolve-Path -LiteralPath $ClajSource).Path
if ($ClajJar) { $ClajJar = (Resolve-Path -LiteralPath $ClajJar).Path }
$temp = Join-Path $root '.codex-temp'
$folder = Join-Path $temp ('claj-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $folder 'classes'
$relay = $room = $null

function Start-TestJvm([string[]]$Arguments) {
    $info = [Diagnostics.ProcessStartInfo]::new('java')
    foreach ($argument in $Arguments) { $info.ArgumentList.Add($argument) }
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.WorkingDirectory = $folder
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.Environment.Remove('CRYSTAL_OWNER') | Out-Null
    $info.Environment['CRYSTAL_CLAJ'] = "127.0.0.1:$RelayPort"
    $info.Environment['CRYSTAL_CLAJ_JAR'] = $classes
    $info.Environment['CRYSTAL_CLAJ_VERSION'] = '2.4.5'
    return [Diagnostics.Process]::Start($info)
}

function Wait-TestOutput($Process, [string]$Pattern) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($timer.ElapsedMilliseconds -lt 30000) {
        $read = $Process.StandardOutput.ReadLineAsync()
        if (!$read.Wait([int](30001 - $timer.ElapsedMilliseconds))) { break }
        $line = $read.Result
        if ($null -eq $line) { throw "Process exited before $Pattern" }
        if ($line -match $Pattern) { return $line }
        Write-Host $line
    }
    throw "Timeout waiting for $Pattern"
}

function Stop-TestJvm($Process, [string]$Command) {
    if (!$Process) { return }
    try {
        if (!$Process.HasExited) {
            $Process.StandardInput.WriteLine($Command)
            if (!$Process.WaitForExit(10000)) { throw "Timeout after $Command" }
        }
        if ($Process.ExitCode) { throw "Process exited with $($Process.ExitCode)" }
    } finally {
        if (!$Process.HasExited) { $Process.Kill($true); $Process.WaitForExit() }
        $Process.Dispose()
    }
}

New-Item -ItemType Directory -Path $classes | Out-Null
Push-Location $folder
try {
    Copy-Item "$root/work/core/assets/maps/default/caldera.msav","$root/work/core/assets/maps/default/canyon.msav" .
    Get-ChildItem "$source/api/src","$source/common/src","$source/server/src" -Recurse -Filter *.java |
        ForEach-Object { '"' + $_.FullName.Replace('\','/') + '"' } | Set-Content -Encoding utf8NoBOM sources.txt
    javac --enable-preview --release 21 -cp $jar -d $classes '@sources.txt'
    if ($LASTEXITCODE) { throw 'CLaJ compilation failed' }
    javac --enable-preview --release 21 -cp "$jar;$classes" -d . "$root/tests/RoomTest.java" "$root/tests/ClajRoomTest.java"
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    $relay = Start-TestJvm @('--enable-preview','-DClaj-Version=2.4.5','-cp',"$classes;$jar",'com.xpdustry.claj.server.Main',"$RelayPort")
    Wait-TestOutput $relay 'Server loaded and hosted on port'
    $room = Start-TestJvm @('--enable-preview','-cp',$jar,'crystalengine.RoomServer','.',"$RoomPort")
    $link = (Wait-TestOutput $room '^CRYSTAL_CLAJ claj://').Split(' ')[1]
    java --enable-preview -cp ".;$classes;$jar" ClajRoomTest $link $RoomPort $build
    if ($LASTEXITCODE) { throw 'Relay travel failed' }
    if ($ClajJar -or $BundledClaj) {
        & "$PSScriptRoot/desktop-room.ps1" -BundledClaj:$BundledClaj -ClajJar $ClajJar -RelayPort $RelayPort -Port ($RoomPort + 1) -Standby
    }
} finally {
    Pop-Location
    try { Stop-TestJvm $room 'stop' } finally {
        try { Stop-TestJvm $relay 'exit' } finally {
            $target = (Resolve-Path -LiteralPath $folder).Path
            if ((Split-Path $target -Parent) -eq (Resolve-Path -LiteralPath $temp).Path -and (Split-Path $target -Leaf) -match '^claj-[a-f0-9]{32}$') {
                Remove-Item -LiteralPath $target -Recurse -Force
            }
        }
    }
}
