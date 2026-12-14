#requires -Version 7.0
param([switch]$Offline)
$ErrorActionPreference='Stop'
Push-Location "$PSScriptRoot/../work"
try {
    $gradle = './gradlew.bat'
    $options = @(':server:classes','--configure-on-demand','--console=plain')
    if ($Offline) {
        $url = Get-Content gradle/wrapper/gradle-wrapper.properties | Select-String 'distributionUrl=.*/(gradle-[\d.]+-bin)\.zip'
        if (!$url) { throw 'Cannot determine Gradle version' }
        $dist = $url.Matches[0].Groups[1].Value
        $homeDir = $env:GRADLE_USER_HOME ?? "$HOME/.gradle"
        $gradle = Get-ChildItem "$homeDir/wrapper/dists/$dist/*/*/bin/gradle.bat" | Select-Object -First 1 -ExpandProperty FullName
        if (!$gradle) { throw "No cached $dist" }
        $options += @('--offline','-I',"$PSScriptRoot/offline.gradle")
    }
    & $gradle @options
    if ($LASTEXITCODE) { throw 'Server compilation failed' }
} finally { Pop-Location }
