param([int]$Port = 17689, [string]$DesktopJava = 'java')
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jar = Join-Path $root 'work/server/build/libs/server-release.jar'
$build = ((Get-Content "$root/version.properties" | Where-Object { $_ -like 'mindustryVersion=*' }) -split '[=.]')[1]
$folder = Join-Path $root ('.codex-temp/room-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $folder | Out-Null
Copy-Item "$root/work/core/assets/maps/default/caldera.msav" "$folder/underground.msav"
Push-Location $folder
try {
    javac -cp $jar -d . "$root/tests/RoomTest.java" "$root/tests/CampaignFixture.java"
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    java -cp ".;$jar" CampaignFixture create
    if ($LASTEXITCODE) { throw 'Campaign creation failed' }
    foreach ($round in 1,2) {
        $runtime = if ($round -eq 1) { $jar } else { Join-Path $root 'work/desktop/build/libs/Mindustry.jar' }
        $exe = if ($round -eq 1) { 'java' } else { $DesktopJava }
        $start = [Diagnostics.ProcessStartInfo]::new($exe, "-cp `"$runtime`" crystalengine.RoomServer . $Port")
        if ($round -eq 2) { $start.EnvironmentVariables['CRYSTAL_OWNER'] = 'test-local-ticket' }
        $start.UseShellExecute = $false
        $start.CreateNoWindow = $true
        $start.WorkingDirectory = $folder
        $start.RedirectStandardInput = $true
        $start.RedirectStandardOutput = $true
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
        java -cp ".;$jar" CampaignFixture verify
        if ($LASTEXITCODE) { throw 'Campaign verification failed' }
        foreach ($id in 'main','station','underground') {
            if (!(Test-Path "data/$id/world.msav")) { throw "Missing save for $id" }
        }
    }
    $target = (Resolve-Path -LiteralPath $folder).Path
    $temp = (Resolve-Path -LiteralPath (Join-Path $root '.codex-temp')).Path
} finally { Pop-Location }
if ((Split-Path $target -Parent) -eq $temp -and (Split-Path $target -Leaf) -match '^room-[a-f0-9]{32}$') {
    Remove-Item -LiteralPath $target -Recurse -Force
}
