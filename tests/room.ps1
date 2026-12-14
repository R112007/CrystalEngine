param([int]$Port = 17689, [string]$DesktopJava = 'java')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $root 'work/server/build/libs/server-release.jar'
$build = ((Get-Content "$root/version.properties" | Where-Object { $_ -like 'mindustryVersion=*' }) -split '[=.]')[1]
$folder = Join-Path $root ('.codex-temp/room-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $folder | Out-Null
Copy-Item "$root/work/core/assets/maps/default/caldera.msav" "$folder/basin.msav"
Copy-Item "$root/work/core/assets/maps/default/canyon.msav" "$folder/峡谷 测试.MSAV"
Copy-Item "$folder/basin.msav" "$folder/basin.msav-backup.msav"
Copy-Item "$folder/basin.msav" "$folder/disabled.msav"
Set-Content -Encoding utf8NoBOM "$folder/broken.msav" "bad"
Set-Content -Encoding utf8NoBOM "$folder/selection.txt" @("campaign7", "disabled")
Set-Content -Encoding utf8NoBOM "$folder/idle.properties" @("*=slow", "basin=sleep", "campaign7=active")
Push-Location $folder
try {
    javac -cp $jar -d . "$root/tests/RoomTest.java" "$root/tests/CampaignFixture.java"
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    Set-Content -Encoding utf8NoBOM "unlocked.txt" "block`tforeshadow"
    java -cp ".;$jar" CampaignFixture create
    if ($LASTEXITCODE) { throw 'Campaign creation failed' }
    foreach ($round in 1,2) {
        if ($round -eq 2) {
            Remove-Item -LiteralPath "$folder/captured.txt","$folder/unlocked.txt"
            if (!(Select-String -Path "$folder/data/campaign.txt" -Pattern "capture\s+serpulo\s+20")) { throw 'Missing capture' }
            # Recover an old room without its seed and with only a backup left.
            Remove-Item -LiteralPath "$folder/峡谷 测试.MSAV"
            Move-Item -LiteralPath "$folder/data/峡谷 测试/world.msav" -Destination "$folder/data/峡谷 测试/world.msav-backup.msav" -Force
        }
        $runtime = if ($round -eq 1) { $jar } else { Join-Path $root 'work/desktop/build/libs/Mindustry.jar' }
        $exe = if ($round -eq 1) { 'java' } else { $DesktopJava }
        $start = [Diagnostics.ProcessStartInfo]::new($exe, "-Dstdout.encoding=UTF-8 -cp `"$runtime`" crystalengine.RoomServer . $Port")
        if ($round -eq 2) { $start.EnvironmentVariables['CRYSTAL_OWNER'] = 'test-local-ticket' }
        $start.UseShellExecute = $false
        $start.CreateNoWindow = $true
        $start.WorkingDirectory = $folder
        $start.RedirectStandardInput = $true
        $start.RedirectStandardOutput = $true
        $start.StandardOutputEncoding = [Text.Encoding]::UTF8
        $server = [Diagnostics.Process]::Start($start)
        try {
            do {
                $line = $server.StandardOutput.ReadLine()
                if ($null -eq $line) { throw 'Room exited during startup' }
                Write-Output $line
            } until ($line.StartsWith('CRYSTAL_READY '))
            java -cp ".;$jar" RoomTest $Port $build $round
            if ($LASTEXITCODE) { throw 'Room test failed' }
        } finally {
            if ($round -eq 2 -and !$server.WaitForExit(8000)) {
                $server.StandardInput.WriteLine('stop')
                throw 'Host disconnect did not stop room'
            }
            if (!$server.HasExited) { $server.StandardInput.WriteLine('stop') }
            Write-Output $server.StandardOutput.ReadToEnd()
            $server.WaitForExit()
            if ($server.ExitCode) { throw 'Room process failed' }
        }
        java -cp ".;$jar" CampaignFixture verify $round
        if ($LASTEXITCODE) { throw 'Campaign verification failed' }
        foreach ($id in 'campaign7','basin','峡谷 测试','追加') {
            if (!(Test-Path "data/$id/world.msav")) { throw "Missing save for $id" }
        }
    }
    $target = (Resolve-Path -LiteralPath $folder).Path
    $temp = (Resolve-Path -LiteralPath (Join-Path $root '.codex-temp')).Path
} finally { Pop-Location }
if ((Split-Path $target -Parent) -eq $temp -and (Split-Path $target -Leaf) -match '^room-[a-f0-9]{32}$') {
    Remove-Item -LiteralPath $target -Recurse -Force
}
