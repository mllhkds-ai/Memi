#!/usr/bin/env pwsh
<#
.SYNOPSIS
  构建 Memi release APK，并复制到 dist/ 生成带版本号的产物与 SHA256。

.DESCRIPTION
  版本号从 androidApp/build.gradle.kts 的 versionName 读取。
  默认执行 :androidApp:assembleRelease；-SkipBuild 可复用已有 APK。
  release 包需要根目录下的 keystore.properties（不入库）。
#>
[CmdletBinding()]
param(
    [switch]$SkipBuild
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    if (-not (Test-Path (Join-Path $root 'keystore.properties'))) {
        throw "缺少 keystore.properties；release 包需要签名配置。"
    }

    $buildText = Get-Content (Join-Path $root 'androidApp/build.gradle.kts') -Raw
    if ($buildText -notmatch '(?m)^\s*versionName\s*=\s*"([^"]+)"') {
        throw "无法从 androidApp/build.gradle.kts 读取 versionName。"
    }
    $version = $Matches[1]

    if (-not $SkipBuild) {
        $gradlew = if ($env:OS -eq 'Windows_NT') {
            Join-Path $root 'gradlew.bat'
        } else {
            Join-Path $root 'gradlew'
        }
        & $gradlew ':androidApp:assembleRelease' '--console=plain'
        if ($LASTEXITCODE -ne 0) {
            throw "assembleRelease 失败（exit $LASTEXITCODE）。"
        }
    }

    $apkDir = Join-Path $root 'androidApp/build/outputs/apk/release'
    $apk = Get-ChildItem $apkDir -Filter '*.apk' -File -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $apk) {
        throw "没有找到 release APK：$apkDir"
    }

    $dist = Join-Path $root 'dist'
    New-Item -ItemType Directory -Path $dist -Force | Out-Null
    $target = Join-Path $dist "Memi-v$version.apk"
    Copy-Item $apk.FullName $target -Force

    $hash = (Get-FileHash $target -Algorithm SHA256).Hash.ToLowerInvariant()
    $hashFile = "$target.sha256"
    "$hash  $(Split-Path -Leaf $target)" | Set-Content $hashFile -Encoding ascii

    $sizeMb = [math]::Round((Get-Item $target).Length / 1MB, 2)
    Write-Host ""
    Write-Host "Release APK: $target"
    Write-Host "Version:     $version"
    Write-Host "Size:        $sizeMb MB"
    Write-Host "SHA256:      $hash"
    Write-Host "Checksum:    $hashFile"
}
finally {
    Pop-Location
}
