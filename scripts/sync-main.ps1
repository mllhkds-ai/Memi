#!/usr/bin/env pwsh
<#
.SYNOPSIS
  把开发分支的当前内容发布成发布分支上的一条提交，并推送到 GitHub。

.DESCRIPTION
  这个仓库有两条历史：本地开发分支保留每一步，远端只留「一次发版一条提交」。
  两者没有共同祖先（远端 main 是压缩出来的快照），所以不能直接 merge / push。

  脚本做的事：
    1. 确认工作区干净、两个分支都在；
    2. 切到发布分支，用 read-tree 把工作区和索引一次性对齐到开发分支的树；
    3. 有差异就提交一条，没有就什么都不做；
    4. 推送到远端，然后切回原来的分支。

  用 read-tree 而不是 checkout/cherry-pick 的原因：不需要知道「上次同步到哪」，
  开发分支删掉的文件也会跟着删掉。

.PARAMETER Source
  开发分支，默认 dev。

.PARAMETER Target
  发布分支，默认 main。

.PARAMETER Message
  提交信息。不给就用 androidApp/build.gradle.kts 里的 versionName 生成
  「feat: Memi vX.Y.Z」，和历史上的发布提交保持一致。

.PARAMETER Remote
  远端名，默认 origin。

.PARAMETER NoPush
  只提交，不推送。

.PARAMETER DryRun
  只显示会发布哪些改动，不提交也不推送。

.EXAMPLE
  ./scripts/sync-main.ps1
  读版本号，生成发布提交并推送。

.EXAMPLE
  ./scripts/sync-main.ps1 -DryRun
  看看这次会推些什么。

.EXAMPLE
  ./scripts/sync-main.ps1 -Message "feat: Memi v0.3.2" -NoPush
  自己写提交信息，只提交不推。
#>
[CmdletBinding()]
param(
    [string]$Source = 'dev',
    [string]$Target = 'main',
    [string]$Message,
    [string]$Remote = 'origin',
    [switch]$NoPush,
    [switch]$DryRun
)

Set-StrictMode -Version Latest

# 原生命令的 stderr 在 $ErrorActionPreference='Stop' 下会变成异常，
# 这里统一降级成字符串，自己看退出码。
function Invoke-Git {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & git @Arguments 2>&1 | ForEach-Object { "$_" }
        $code = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    return [pscustomobject]@{ Code = $code; Text = ($output -join "`n").Trim() }
}

function Assert-Git {
    param([Parameter(Mandatory = $true)][string[]]$Arguments, [string]$What)
    $result = Invoke-Git -Arguments $Arguments
    if ($result.Code -ne 0) {
        throw "$What 失败：`n$($result.Text)"
    }
    return $result.Text
}

$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
$origin = $null
try {
    # --- 前置检查 ---------------------------------------------------------
    $dirty = Assert-Git -Arguments @('status', '--porcelain', '--untracked-files=no') -What '检查工作区'
    if ($dirty) {
        throw "工作区有未提交的改动，先 commit 或 stash 再发布：`n$dirty"
    }

    foreach ($branch in @($Source, $Target)) {
        $exists = Invoke-Git -Arguments @('rev-parse', '--verify', '--quiet', "refs/heads/$branch")
        if ($exists.Code -ne 0) {
            throw "本地没有分支 $branch。如果它已经在远端，先建一个跟踪分支：git switch -c $branch --track $Remote/$branch"
        }
    }

    $origin = Assert-Git -Arguments @('rev-parse', '--abbrev-ref', 'HEAD') -What '读取当前分支'
    if ($origin -eq $Target) {
        throw "现在就在 $Target 上。先切回 $Source（或别的分支）再跑这个脚本。"
    }

    if (-not $Message) {
        $buildFile = Join-Path $root 'androidApp/build.gradle.kts'
        $buildText = Get-Content $buildFile -Raw
        if ($buildText -match '(?m)^\s*versionName\s*=\s*"([^"]+)"') {
            $Message = "feat: Memi v$($Matches[1])"
        }
        else {
            throw "读不到 versionName，请用 -Message 指定提交信息。"
        }
    }

    # --- 对齐内容 ---------------------------------------------------------
    Assert-Git -Arguments @('switch', '--quiet', $Target) -What "切到 $Target" | Out-Null
    Assert-Git -Arguments @('read-tree', '-u', '--reset', $Source) -What "把 $Target 对齐到 $Source" | Out-Null

    $staged = Invoke-Git -Arguments @('diff', '--cached', '--quiet')
    if ($staged.Code -eq 0) {
        Write-Host "$Target 已经和 $Source 一致，没有要发布的内容。"
        Assert-Git -Arguments @('switch', '--quiet', $origin) -What "切回 $origin" | Out-Null
        return
    }

    $stat = Assert-Git -Arguments @('diff', '--cached', '--stat') -What '统计改动'
    Write-Host "本次发布包含："
    Write-Host $stat

    if ($DryRun) {
        Write-Host "`n[DryRun] 没有提交，也没有推送。"
        Assert-Git -Arguments @('read-tree', '-u', '--reset', 'HEAD') -What "还原 $Target 工作区" | Out-Null
        Assert-Git -Arguments @('switch', '--quiet', $origin) -What "切回 $origin" | Out-Null
        return
    }

    # --- 提交并推送 -------------------------------------------------------
    Assert-Git -Arguments @('commit', '--quiet', '-m', $Message) -What '创建发布提交' | Out-Null
    $commit = Assert-Git -Arguments @('rev-parse', '--short', 'HEAD') -What '读取新提交'
    Write-Host "`n已提交 $commit  $Message"

    if (-not $NoPush) {
        $push = Invoke-Git -Arguments @('push', $Remote, "HEAD:$Target")
        if ($push.Code -ne 0) {
            Write-Host "推送失败，提交还在本地（$commit）：`n$($push.Text)" -ForegroundColor Red
            Write-Host "处理好之后单独运行：git push $Remote $Target" -ForegroundColor Yellow
            throw "推送失败"
        }
        Write-Host "已推送到 $Remote/$Target"
    }
    else {
        Write-Host "按 -NoPush 要求，没有推送。要推的时候运行：git push $Remote $Target"
    }

    Assert-Git -Arguments @('switch', '--quiet', $origin) -What "切回 $origin" | Out-Null
    Write-Host "已切回 $origin"
}
finally {
    # 中途失败时不要把用户留在发布分支上。
    $current = Invoke-Git -Arguments @('rev-parse', '--abbrev-ref', 'HEAD')
    if ($origin -and $current.Code -eq 0 -and $current.Text -ne $origin) {
        Invoke-Git -Arguments @('switch', '--quiet', $origin) | Out-Null
    }
    Pop-Location
}
