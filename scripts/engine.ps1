#requires -Version 7.0
param([ValidateSet('apply','generate','update')][string]$Mode, [string]$Version)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$PSNativeCommandUseErrorActionPreference = $false
$root = Split-Path $PSScriptRoot
$id = Get-Date -Format 'yyyyMMdd-HHmmss-ffff'
$temp = Join-Path $root ".codex-temp/$id"
$modules = 'Arc','work'
function Invoke-RepoGit($path) {
    $arguments = $args
    & git -C $path @arguments
    if ($LASTEXITCODE) { throw "Git failed in $path ($arguments)" }
}
function Assert-Clean($path) {
    if (Invoke-RepoGit $path status --porcelain --untracked-files=normal) {
        throw "Commit or stash changes in $path first."
    }
    $dir = Invoke-RepoGit $path rev-parse --absolute-git-dir
    foreach ($flag in 'rebase-apply','rebase-merge','MERGE_HEAD','CHERRY_PICK_HEAD','REVERT_HEAD') {
        if (Test-Path "$dir/$flag") { throw "Finish existing Git operation in $path first." }
    }
}
function Export-Series($path,$base,$dest) {
    New-Item -ItemType Directory -Force $dest | Out-Null
    Invoke-RepoGit $path merge-base --is-ancestor $base HEAD
    if (Invoke-RepoGit $path rev-list --merges "$base..HEAD") { throw "Linear commits required in $path" }
    Invoke-RepoGit $path format-patch --binary --full-index --zero-commit --no-signature -o $dest "$base..HEAD" | Out-Null
}
function Test-Series($name,$base,$patches,$label) {
    $dir = "$temp/$label/$name"
    Invoke-RepoGit $name worktree add -q --detach $dir $base
    $files = @(Get-ChildItem -LiteralPath $patches -Filter '*.patch' -File | Sort-Object Name)
    try {
        foreach ($f in $files) {
            $inputPatch = $f.FullName
            if ($label -eq 'upgrade') {
                $fix = "$root/.codex-temp/resolutions/$Version/$name/$($f.Name)"
                if (Test-Path -LiteralPath $fix -PathType Leaf) {
                    Write-Host "Using resolved patch $fix"
                    $inputPatch = $fix
                }
            }
            Invoke-RepoGit $dir am -q -3 --no-gpg-sign $inputPatch
        }
    } catch {
        Write-Warning "Conflict in $dir applying $($f.FullName). Original checkout unchanged."
        throw
    }
    return (Invoke-RepoGit $dir rev-parse HEAD)
}
function Get-TreeId($name,$ref) {
    Invoke-RepoGit $name rev-parse "$ref^{tree}"
}
Push-Location $root
try {
    $old = @{}
    $target = @{}
    $heads = @{}
    $next = @{}
    if ($Mode -ne 'generate') { Assert-Clean $root }
    foreach ($n in $modules) {
        if (!(Test-Path "$n/.git")) { throw "Initialize submodules first (git submodule update --init)." }
        Assert-Clean $n
        $old[$n] = Invoke-RepoGit $root rev-parse "HEAD:$n"
        if ((Invoke-RepoGit $root rev-parse ":$n") -ne $old[$n]) { throw "Unexpected staged submodule change: $n" }
        $target[$n] = $old[$n]
        $heads[$n] = Invoke-RepoGit $n rev-parse HEAD
    }
    if ($Mode -eq 'update') {
        if ($Version -notmatch '^v[0-9]+(\.[0-9]+)?$') { throw 'Expected a release tag like v160 or v160.8' }
        $versionFile = Join-Path $root 'version.properties'
        $config = [IO.File]::ReadAllText($versionFile)
        $key = [regex]'(?m)^mindustryVersion[ \t]*=[ \t]*[^\r\n]*'
        if ($key.Matches($config).Count -ne 1) { throw 'Expected one mindustryVersion in version.properties' }
        $updatedConfig = $key.Replace($config, "mindustryVersion=$($Version.Substring(1))")
        foreach ($n in 'work','Arc') {
            $depth = if ($n -eq "Arc") { 60 } else { 1 }
            Invoke-RepoGit $n fetch --no-tags "--depth=$depth" origin "refs/tags/$Version"
            $target[$n] = Invoke-RepoGit $n rev-parse 'FETCH_HEAD^{commit}'
        }
        $line = Invoke-RepoGit work show "$($target.work):gradle.properties" | Select-String '^archash\s*=\s*([0-9a-f]{7,40})\s*$'
        if (!$line) { throw 'Missing Arc revision in upstream gradle.properties' }
        $hash = $line.Matches[0].Groups[1].Value
        $target.Arc = Invoke-RepoGit Arc rev-parse --verify "$hash^{commit}"
    }
    New-Item -ItemType Directory -Force $temp | Out-Null
    foreach ($n in $modules) {
        $series = "$root/patches/$n"
        if ($Mode -eq 'generate') {
            if (Invoke-RepoGit $root status --porcelain -- "patches/$n") { throw "Save existing patch edits first: $n" }
            if ($heads[$n] -eq $old[$n] -and (Get-ChildItem -LiteralPath $series -Filter '*.patch' -File)) {
                throw "Pristine checkout in $n with existing patches. Apply them before generating."
            }
            $series = "$temp/export/$n"
            Export-Series $n $old[$n] $series
        }
        $current = Test-Series $n $old[$n] $series 'check'
        $same = (Get-TreeId $n $current) -eq (Get-TreeId $n HEAD)
        if (!$same -and ($Mode -eq 'generate' -or $heads[$n] -ne $old[$n])) {
            throw "Patch and checkout differ in $n. Check for unexported commits or a stale checkout."
        }
        $next[$n] = if ($same) { $heads[$n] } else { $current }
        if ($Mode -eq 'update') {
            $next[$n] = Test-Series $n $target[$n] $series 'upgrade'
            Export-Series "$temp/upgrade/$n" $target[$n] "$temp/export/$n"
            $verified = Test-Series $n $target[$n] "$temp/export/$n" 'verify'
            if ((Get-TreeId $n $verified) -ne (Get-TreeId $n $next[$n])) { throw "Replay mismatch in $n" }
        }
    }
    foreach ($n in $modules) {
        Assert-Clean $n
        if ((Invoke-RepoGit $n rev-parse HEAD) -ne $heads[$n]) { throw "$n changed during verification" }
    }
    if ($Mode -eq 'update') {
        Assert-Clean $root
        Invoke-RepoGit $root branch "backup/$id" HEAD
    }
    foreach ($n in $modules) {
        if ($Mode -ne 'generate' -and $next[$n] -ne $heads[$n]) {
            Invoke-RepoGit $n branch "backup/$id" HEAD
            Invoke-RepoGit $n switch -q -c "engine/$id" $next[$n]
        }
        if ($Mode -ne 'apply') {
            $folder = Join-Path $root "patches/$n"
            Get-ChildItem -LiteralPath $folder -Filter '*.patch' -File | ForEach-Object {
                Move-Item -LiteralPath $_.FullName -Destination "$temp/$n-$($_.Name)"
            }
            Get-ChildItem -LiteralPath "$temp/export/$n" -Filter '*.patch' -File | Copy-Item -Destination $folder
            Invoke-RepoGit $root add -A -- "patches/$n"
        }
        if ($Mode -eq 'update') {
            Invoke-RepoGit $root update-index --add --cacheinfo "160000,$($target[$n]),$n"
        }
        foreach ($label in 'check','upgrade','verify') {
            $dir = "$temp/$label/$n"
            if (Test-Path "$dir/.git") { Invoke-RepoGit $n worktree remove $dir }
        }
        Write-Host "$n base $($target[$n]) - replay verified"
    }
    if ($Mode -eq 'update') {
        if ([IO.File]::ReadAllText($versionFile) -cne $config) { throw 'version.properties changed during upgrade' }
        [IO.File]::WriteAllText($versionFile, $updatedConfig)
        Invoke-RepoGit $root add -- version.properties
    }
    if ($Mode -ne 'apply') { Write-Host 'Review git diff --cached and commit in the root repository.' }
} finally { Pop-Location }
