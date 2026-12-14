$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$src=Split-Path $PSScriptRoot
Push-Location $src
try {
New-Item -ItemType Directory -Force .codex-temp | Out-Null
$t=New-Item -ItemType Directory ".codex-temp/smoke-$([guid]::NewGuid().ToString('N').Substring(0,6))"
Set-Location $t
git init -q -b main
Copy-Item $src/scripts -Recurse .
'mindustryVersion=1','engineName=TestEngine','engineVersion=9.1.2' | Set-Content version.properties
Copy-Item $src/.gitignore,$src/.gitattributes .
foreach($n in 'Arc','work'){
    git init -q -b main ".codex-temp/$n"
    if($n -eq 'work'){"archash=$arc" | Set-Content ".codex-temp/work/gradle.properties"}
    'original' | Set-Content ".codex-temp/$n/data"
    git -C ".codex-temp/$n" add .
    git -C ".codex-temp/$n" commit -qm base
    git -c protocol.file.allow=always submodule add -q "$PWD/.codex-temp/$n" $n
    git config -f .gitmodules "submodule.$n.ignore" all
    New-Item -ItemType Directory patches/$n | Out-Null
    New-Item patches/$n/.gitkeep | Out-Null
    'new' | Set-Content ".codex-temp/$n/upstream"
    git -C ".codex-temp/$n" add .
    git -C ".codex-temp/$n" commit -qm update
    git -C ".codex-temp/$n" tag v2
    if($n -eq 'Arc'){$arc=git -C .codex-temp/Arc rev-parse --short HEAD}
}
git add .
git commit -qm start
'patch' | Set-Content work/data
git -C work commit -qam patch
./scripts/genPatches.ps1
git commit -qm patches
./scripts/updateUpstream.ps1 v2
git diff --cached --stat
git commit -qm upgrade
if ((git show HEAD:version.properties) -join ',' -cne 'mindustryVersion=2,engineName=TestEngine,engineVersion=9.1.2') { throw 'wrong version metadata' }
foreach($n in 'Arc','work'){
    if((git rev-parse "HEAD:$n") -ne (git -C ".codex-temp/$n" rev-parse HEAD)){throw "wrong pin $n"}
}
if((Get-Content work/data) -ne 'patch'){throw 'lost patch'}
'conflict' | Set-Content .codex-temp/work/data
git -C .codex-temp/work commit -qam conflict
git -C .codex-temp/work tag v3.1
git -C .codex-temp/Arc tag v3.1
$before=git -C work rev-parse HEAD
try { ./scripts/updateUpstream.ps1 v3.1; throw 'unexpected success' } catch {
    if($_.Exception.Message -notmatch 'am -q -3'){throw}
}
if((git -C work rev-parse HEAD) -ne $before -or (git status --porcelain)){throw 'touch on conflict'}
$failed=(Get-ChildItem .codex-temp -Directory | Where-Object {Test-Path "$($_.FullName)/upgrade/work/.git"} | Select-Object -First 1).FullName
$fix=New-Item -ItemType Directory .codex-temp/resolutions/v3.1/work
'resolved' | Set-Content "$failed/upgrade/work/data"
git -C "$failed/upgrade/work" add data
git -C "$failed/upgrade/work" am --continue
git -C "$failed/upgrade/work" format-patch -1 -o $fix.FullName
./scripts/updateUpstream.ps1 v3.1
if((Get-Content work/data) -ne 'resolved'){throw 'resolution missing'}
if ((git show :version.properties) -notcontains 'mindustryVersion=3.1') { throw 'missing revision' }
'PASS'
} finally { Pop-Location }
