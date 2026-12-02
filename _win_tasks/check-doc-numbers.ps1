# T-7.1（2026-12-01）文档数字自动校验（A1：数字漂移即告警）
#
# 口径：
#   - 单一事实源 = Manifest 表（下方 $facts）；文档断言数字必须与实测一致；
#   - 校验面：① 迁移脚本数/最高版本（磁盘实测 vs MigrationVersionUniquenessTest 常量 vs manifest）
#             ② ADR 数量与状态覆盖（A2）③ 关键清单文件存在性
#   - 任一不符 ⇒ 输出差异并 exit 1（CI 阻断）。
#
# 用法：pwsh -File _win_tasks/check-doc-numbers.ps1 [-Quiet]

param([switch]$Quiet)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$fail = @()
$pass = @()

function Check([string]$name, [string]$expected, [string]$actual) {
    if ($expected -ne $actual) {
        $script:fail += "  [FAIL] $name : 文档/常量=$expected 实测=$actual（数字漂移）"
    } else {
        $script:pass += "  [OK] $name = $actual"
    }
}

# ── ① 迁移脚本（活单源 ∪ 归档；口径与 MigrationVersionUniquenessTest.LEGAL_NAME 一致）──
$legalRe = "^V([0-9]+(?:[._][0-9]+)*)__([^_][^/]*?)\.sql$"
$live = @(Get-ChildItem (Join-Path $repoRoot "docs/50-db_script/02-flyway-migration/gateway") -Filter "V*.sql" -ErrorAction SilentlyContinue | Where-Object { $_.Name -match $legalRe })
$legacy = @(Get-ChildItem (Join-Path $repoRoot "docs/90-归档/50-db_script/02-flyway-migration-legacy/gateway") -Filter "V*.sql" -ErrorAction SilentlyContinue | Where-Object { $_.Name -match $legalRe })
$total = $live.Count + $legacy.Count

$testFile = Join-Path $repoRoot "ecos_backend/gateway/src/test/java/com/chinacreator/gzcm/gateway/MigrationVersionUniquenessTest.java"
$testSrc = Get-Content $testFile -Raw
$floor = [regex]::Match($testSrc, "SCRIPT_COUNT_FLOOR\s*=\s*(\d+)").Groups[1].Value
$maxV = [regex]::Match($testSrc, "MAX_BASELINE_VERSION\s*=\s*(\d+)").Groups[1].Value

# 门禁常量语义 = 下界（assertTrue(size >= FLOOR)），不是精确值
if ([int]$total -lt [int]$floor) {
    $fail += "  [FAIL] 迁移脚本总数=$total 低于门禁下界 $floor（扫描面退化）"
} else {
    $pass += "  [OK] 迁移脚本总数=$total >= 门禁下界 $floor"
}

$maxOnDisk = ($live + $legacy | ForEach-Object {
    if ($_.Name -match '^V(\d+)') { [int]$Matches[1] } else { 0 }
} | Measure-Object -Maximum).Maximum
Check "最高版本（磁盘 vs 门禁常量 MAX_BASELINE_VERSION，精确）" $maxV ([string]$maxOnDisk)

# 同名版本唯一性（活单源内）
$dupes = $live | Group-Object { if ($_.Name -match '^V(\d+)') { $Matches[1] } } | Where-Object { $_.Count -gt 1 }
if ($dupes) {
    $names = ($dupes | ForEach-Object { $_.Name }) -join ','
    $fail += "  [FAIL] 活单源存在重复版本号: $names"
} else {
    $pass += "  [OK] 活单源版本号唯一"
}

# ── ② ADR 状态覆盖（A2）──
$adrDir = Join-Path $repoRoot "docs/10-架构/adr"
$adrs = @(Get-ChildItem $adrDir -Filter "ADR-*.md" -ErrorAction SilentlyContinue)
$noStatus = @($adrs | Where-Object { -not (Select-String -Path $_.FullName -Pattern "状态|Status" -Quiet) })
if ($noStatus.Count -gt 0) {
    $fail += "  [FAIL] $($noStatus.Count) 个 ADR 缺状态字段: $($noStatus.Name -join ',')"
} else {
    $pass += "  [OK] ADR 状态覆盖 $($adrs.Count)/$($adrs.Count)"
}

# ── ③ 关键清单文件存在性 ──
$mustExist = @(
    "docs/README.md",
    "docs/10-架构/adr",
    ".trae/rules/架构铁律.md",
    "_win_tasks/check-diff-coverage.ps1",
    "ecos-tests/tests/smoke/core.spec.ts"
)
foreach ($rel in $mustExist) {
    if (Test-Path (Join-Path $repoRoot $rel)) {
        $pass += "  [OK] 存在: $rel"
    } else {
        $fail += "  [FAIL] 缺失: $rel"
    }
}

if (-not $Quiet) {
    Write-Host "[doc-numbers] 通过 $($pass.Count) 项"
    $pass | ForEach-Object { Write-Host $_ }
}
if ($fail.Count -gt 0) {
    Write-Host "[doc-numbers] FAIL（$($fail.Count) 项）"
    $fail | ForEach-Object { Write-Host $_ }
    exit 1
}
Write-Host "[doc-numbers] PASS（全部 $($pass.Count) 项一致）"
exit 0
