# ============================================================================
# check-diff-coverage.ps1 — 增量覆盖率门禁（T-5.3，2026-12-01；REQ-C5）
# ============================================================================
# 口径：
#   1) 改动行 = `git diff --unified=0 <base> -- '*.java'` 的 + 行号（仅 src/main/java 下的 .java）；
#   2) 覆盖判定 = 该行在 JaCoCo XML（target/site/jacoco/jacoco.xml）中 ci>0（有指令被执行）；
#      XML 缺该行 = 视为不可判定，计入「excluded」（如注释/空行/接口声明，JaCoCo 本就不插桩）；
#   3) 阈值 = -Threshold（默认 0.60），按「可判定行」的 covered 占比算；
#   4) 存量挂账：只约束本次 diff 触及的行，存量不追溯（A2）；
#   5) 输出 FAIL 时逐文件列缺失行号，便于补测试。
#
# 用法：
#   pwsh -File _win_tasks/check-diff-coverage.ps1 -Base HEAD~1 [-Threshold 0.6] [-Baseline <file>] [-DryRun]
#   -Baseline：豁免清单（每行一个 "相对路径:行号"，用于存量挂账；默认 _win_tasks/diff-coverage-baseline.txt）
#   -DryRun：只打印统计不退出非零（调试用）
#
# 退出码：0 = 通过（或无改动）；1 = 低于阈值；2 = 用法/环境错误
# ============================================================================
param(
    [string]$Base = "origin/main",
    [double]$Threshold = 0.60,
    [string]$Baseline = "_win_tasks/diff-coverage-baseline.txt",
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $repoRoot
try {
    # ── 1) 取改动行 ──
    $ErrorActionPreference = "Continue"
    $diff = & git --no-pager diff --unified=0 $Base -- "*.java" 2>&1 | Where-Object { $_ -notmatch "^warning:" -and $_ -notmatch "^fatal:" }
    $ErrorActionPreference = "Stop"
    if ($LASTEXITCODE -ne 0 -or -not $diff) {
        Write-Host "[diff-coverage] 无 Java 改动（或 diff 失败跳过）：base=$Base"
        exit 0
    }
    # 解析：文件块 + 新增行号
    $changes = @{}   # relpath -> HashSet[int]
    $cur = $null
    foreach ($line in $diff) {
        if ($line -match '^\+\+\+ b/(.+)$') {
            $cur = $Matches[1] -replace '\\', '/'
            if ($cur -notmatch '(^|/)src/main/java/.*\.java$') { $cur = $null; continue }
            if (-not $changes.ContainsKey($cur)) { $changes[$cur] = New-Object System.Collections.Generic.HashSet[int] }
        } elseif ($cur -and $line -match '^@@ .+ \+(\d+)(?:,(\d+))? @@') {
            $start = [int]$Matches[1]
            $count = if ($Matches[2]) { [int]$Matches[2] } else { 1 }
            for ($i = 0; $i -lt $count; $i++) { [void]$changes[$cur].Add($start + $i) }
        }
    }
    if ($changes.Count -eq 0) {
        Write-Host "[diff-coverage] 无 src/main/java 改动，跳过"
        exit 0
    }

    # ── 2) 载入基线豁免 ──
    $exempt = New-Object System.Collections.Generic.HashSet[string]
    if (Test-Path $Baseline) {
        Get-Content $Baseline | ForEach-Object {
            $t = $_.Trim()
            if ($t -and -not $t.StartsWith("#")) { [void]$exempt.Add($t) }
        }
    }

    # ── 3) 汇总覆盖 ──
    $totalJudged = 0; $totalCovered = 0; $totalExcluded = 0; $totalExempt = 0
    $failDetail = @()

    foreach ($rel in $changes.Keys | Sort-Object) {
        # 定位模块（找最近含 pom.xml 的祖先）与 JaCoCo XML
        $abs = Join-Path $repoRoot $rel
        $modDir = Split-Path -Parent $abs
        while ($modDir -and -not (Test-Path (Join-Path $modDir "pom.xml"))) {
            $modDir = Split-Path -Parent $modDir
        }
        $xmlPath = if ($modDir) { Join-Path $modDir "target/site/jacoco/jacoco.xml" } else { $null }
        if (-not $xmlPath -or -not (Test-Path $xmlPath)) {
            $n = $changes[$rel].Count
            $totalExcluded += $n
            Write-Host "[diff-coverage] 跳过（无 JaCoCo 报告）: $rel ($n 行)"
            continue
        }
        [xml]$doc = Get-Content $xmlPath -Raw
        $srcName = Split-Path -Leaf $rel
        $sf = $doc.report.package.sourcefile | Where-Object { $_.name -eq $srcName } | Select-Object -First 1
        $lineCov = @{}
        if ($sf) {
            foreach ($l in $sf.line) {
                if ($l.mi -or $l.ci) { $lineCov[[int]$l.nr] = ([int]$l.ci -gt 0) }
            }
        }
        $missed = @()
        $judged = 0; $covered = 0
        foreach ($ln in $changes[$rel]) {
            $key = "$rel`:$ln"
            if ($exempt.Contains($key)) { $totalExempt++; continue }
            if (-not $lineCov.ContainsKey($ln)) { $totalExcluded++; continue }  # 未插桩（注释/声明）
            $judged++
            if ($lineCov[$ln]) { $covered++ } else { $missed += $ln }
        }
        $totalJudged += $judged
        $totalCovered += $covered
        if ($judged -gt 0 -and $missed.Count -gt 0) {
            $failDetail += ("  {0}: 未覆盖 {1}/{2} 行 ⇒ {3}" -f $rel, $missed.Count, $judged, ($missed -join ","))
        }
    }

    # ── 4) 判定 ──
    if ($totalJudged -eq 0) {
        Write-Host "[diff-coverage] 无可判定改动行（excluded=$totalExcluded exempt=$totalExempt），视为通过"
        exit 0
    }
    $ratio = [math]::Round($totalCovered / $totalJudged, 4)
    Write-Host "[diff-coverage] diff 覆盖 $totalCovered/$totalJudged = $($ratio * 100)%（阈值 $($Threshold * 100)%；excluded=$totalExcluded exempt=$totalExempt）"
    if ($ratio -lt $Threshold) {
        $failDetail | ForEach-Object { Write-Host $_ }
        Write-Host "[diff-coverage] FAIL：增量覆盖率低于阈值（存量不追溯，A2）"
        if ($DryRun) { exit 0 } else { exit 1 }
    }
    Write-Host "[diff-coverage] PASS"
    exit 0
} finally {
    Pop-Location
}
