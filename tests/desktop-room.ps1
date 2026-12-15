param([int]$Port = 17992, [string]$GuestJar, [string]$ClajJar, [switch]$BundledClaj, [int]$RelayPort = 17794, [switch]$Campaign, [switch]$Launch, [switch]$HostLaunch, [switch]$Standby)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $root 'work/desktop/build/libs/Mindustry.jar'
$folder = Join-Path $root ('.codex-temp/sdl-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $folder | Out-Null
Write-Output $folder
if ($GuestJar) { $GuestJar = (Resolve-Path -LiteralPath $GuestJar).Path }
if ($ClajJar) { $ClajJar = (Resolve-Path -LiteralPath $ClajJar).Path }
$clients = @()
Push-Location $folder
try {
    foreach ($map in 'caldera','canyon') { Copy-Item "$root/work/core/assets/maps/default/$map.msav" . }
    if ($Launch -or $HostLaunch -or $Standby) {
        Set-Content launch.txt $(if ($Standby) { 'standby' } elseif ($HostLaunch) { 'host' } else { 'guest' })
    } elseif ($Campaign) {
        Copy-Item caldera.msav basin.msav
        $server = Join-Path $root 'work/server/build/libs/server-release.jar'
        javac -cp $server -d . "$root/tests/CampaignFixture.java"
        if ($LASTEXITCODE) { throw 'Fixture compilation failed' }
        java -cp ".;$server" CampaignFixture create partial
        if ($LASTEXITCODE) { throw 'Campaign creation failed' }
    }
    javac -cp $jar -d . "$root/tests/DesktopRoomTest.java"
    if ($LASTEXITCODE) { throw 'Compilation failed' }
    foreach ($role in 'host','guest') {
        if ($ClajJar -or $BundledClaj) {
            Set-Content relay.txt $RelayPort
        }
        if ($ClajJar) {
            New-Item -ItemType Directory -Path "$folder/$role/mods" -Force | Out-Null
            Copy-Item -LiteralPath $ClajJar -Destination "$folder/$role/mods/claj.jar"
        }
        $runtime = if ($role -eq 'guest' -and $GuestJar) { $GuestJar } else { $jar }
        $start = [Diagnostics.ProcessStartInfo]::new('java', "-Dnodiscord=true -Dmindustry.data.dir=`"$folder/$role`" -cp `".;$runtime`" DesktopRoomTest $role $Port")
        $start.WorkingDirectory = $folder
        $start.UseShellExecute = $false
        $start.CreateNoWindow = $true
        $start.EnvironmentVariables['APPDATA'] = "$folder/$role"
        $start.RedirectStandardOutput = $true
        $start.RedirectStandardError = $true
        $process = [Diagnostics.Process]::Start($start)
        $clients += @{process=$process; role=$role; stdout=$process.StandardOutput.ReadToEndAsync(); stderr=$process.StandardError.ReadToEndAsync()}
    }
    foreach ($client in $clients) {
        if (!$client.process.WaitForExit(90000)) { throw "Timeout $($client.role)" }
        if ($client.process.ExitCode) { throw "Failed $($client.role)" }
    }
    $markers = if ($Launch -or $HostLaunch -or $Standby) { 'host-ready','guest-ready','planet',$(if ($Standby) { 'existing' } else { 'loadout' }),'launched','stayed','followed','solo-restored','guest-isolated','room-resumed' } elseif ($Campaign) { 'host-ready','guest-ready','planet','guest-moved','host-stayed','partial','completed','solo-restored','guest-isolated','room-resumed' } else { 'host-ready','guest-ready','host-moved','guest-stayed','guest-moved' }
    foreach ($marker in $markers){
        Write-Output "$marker $(Get-Content sync/$marker)"
    }
} finally {
    foreach ($client in $clients) {
        if (!$client.process.HasExited) { $client.process.Kill($true) }
        $client.stdout.Result, $client.stderr.Result | Set-Content "$($client.role).log"
    }
    Pop-Location
}
