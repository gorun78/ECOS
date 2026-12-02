# verify-pseudo-impl.ps1 - ECOS pseudo-implementation scanner (read-only).
# Usage:
#   .\verify-pseudo-impl.ps1           # scan, exit 0 = clean / exit 1 = violations
#   .\verify-pseudo-impl.ps1 -Refresh  # print current counts (use when intentionally shrinking baseline)
#
# Design (why ratchet, not blanket-fail):
#   Chinese/comment usage of "stub" appears in 56+ src/main files as HONEST documentation
#   (e.g. "P3b stub" markers). A blanket FAIL would be a permanently-red gate, so:
#     - HARD-ZERO patterns: fake scores that must never exist in src/main java
#     - RATCHET patterns : keyword counts must be <= declared baseline (only shrink)
#   Output is sorted & machine-stable: two consecutive runs diff must be empty.
#
# Linkage:
#   T-1.2 removes relevance 0.92  -> hard-zero pattern P1 goes green
#   T-1.3 removes score/confidence 0.85 + documentCount 0 -> P2..P4 go green
#   Any NEW pseudo-impl must either use the hard-zero patterns (auto-caught) or bump
#   a ratchet baseline (visible in review diff; never silently).
param([switch]$Refresh)
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$Backend  = Join-Path $RepoRoot 'ecos_backend'
$Frontend = Join-Path $RepoRoot 'ecos_frontend'

# ── RATCHET baselines (2026-12-01 first run, shrink-only; NEVER raise without review) ──
$Baseline = @{
    'java-main-stub-keyword'  = 56   # ecos_backend src/main *.java containing word 'stub' (comments mostly)
    'fe-src-stub-keyword'     = 25   # ecos_frontend/src *.ts|*.tsx containing word 'stub'
}

# ── Explicit allowlist (each entry MUST cite why it is NOT a fake implementation) ──
# kb KnowledgeListController:140 — staticBases() fallback when KB_BASES_JSON parse fails:
#   documentCount=0 describes a REAL empty knowledge-base default, not a fabricated index status.
$Allowlist = @(
    'ecos_backend/engine/kb-engine/kb-engine-impl/src/main/java/com/chinacreator/gzcm/engine/kb/controller/KnowledgeListController.java'
)

function Get-JavaMainFiles {
    Get-ChildItem -Path $Backend -Recurse -Filter '*.java' -File |
        Where-Object { $_.FullName -notmatch '\\target\\' -and $_.FullName -notmatch '\\archive\\' -and $_.FullName -notmatch '\\src\\test\\' }
}

function Get-FrontendSrcFiles {
    Get-ChildItem -Path $Frontend -Recurse -File |
        Where-Object { $_.FullName -notmatch '\\node_modules\\' -and $_.FullName -notmatch '\\dist\\' -and $_.FullName -notmatch '\\__tests__\\' -and ($_.Extension -eq '.ts' -or $_.Extension -eq '.tsx') }
}

$violations = New-Object System.Collections.Generic.List[string]
$report     = New-Object System.Collections.Generic.List[string]

# ── Hard-zero patterns (fake numeric scores must never exist in src/main java) ──
# P1: relevance 0.92 (KnowledgeRetrieverNode fake chunk)
# P2: score 0.85      (PromptCompilerServiceImpl fake source score)
# P3: confidence 0.85 (ActionBridgeServiceImpl fake match confidence)
# P4: documentCount 0 (PromptCompilerServiceImpl fake index status)
$hardZero = @(
    @{ Id = 'P1'; Pattern = 'relevance",\s*0\.92';       Desc = 'hardcoded relevance 0.92' },
    @{ Id = 'P2'; Pattern = '"score",\s*0\.85';          Desc = 'hardcoded score 0.85' },
    @{ Id = 'P3'; Pattern = '"confidence",\s*0\.85';     Desc = 'hardcoded confidence 0.85' },
    @{ Id = 'P4'; Pattern = '"documentCount",\s*0\b';    Desc = 'hardcoded documentCount 0' }
)
$javaFiles = Get-JavaMainFiles
foreach ($p in $hardZero) {
    $hits = @()
    foreach ($f in $javaFiles) {
        $rel = $f.FullName.Substring($RepoRoot.Length + 1).Replace('\', '/')
        if ($Allowlist -contains $rel) { continue }
        $m = Select-String -Path $f.FullName -Pattern $p.Pattern -AllMatches -ErrorAction SilentlyContinue
        if ($m) {
            foreach ($mm in $m) {
                $hits += "$rel`:$($mm.LineNumber)"
            }
        }
    }
    $hits = $hits | Sort-Object
    if ($hits.Count -gt 0) {
        $violations.Add("[$($p.Id)] $($p.Desc): $($hits.Count) hit(s)")
        foreach ($h in $hits) { $violations.Add("     $h") }
    } else {
        $report.Add("[$($p.Id)] $($p.Desc): 0 hit (clean)")
    }
}

# ── Ratchet patterns ──
function Test-Ratchet([string]$Name, [int]$Actual) {
    $base = $Baseline[$Name]
    if ($Actual -gt $base) {
        $violations.Add("[R:$Name] count $Actual > baseline $base (new pseudo-impl keyword introduced)")
    } elseif ($Actual -lt $base) {
        $report.Add("[R:$Name] count $Actual < baseline $base (can shrink baseline: set $Name = $Actual)")
    } else {
        $report.Add("[R:$Name] count $Actual == baseline (ok, ratchet holds)")
    }
}

$stubJava = @($javaFiles | Where-Object { Select-String -Path $_.FullName -Pattern '\bstub\b' -Quiet -ErrorAction SilentlyContinue }).Count
Test-Ratchet 'java-main-stub-keyword' $stubJava

$feFiles = Get-FrontendSrcFiles
$stubFe = @($feFiles | Where-Object { Select-String -Path $_.FullName -Pattern '\bstub\b' -Quiet -ErrorAction SilentlyContinue }).Count
Test-Ratchet 'fe-src-stub-keyword' $stubFe

if ($Refresh) {
    Write-Output "== ECOS pseudo-impl scan (refresh mode) =="
    $report | ForEach-Object { Write-Output $_ }
    Write-Output "refresh: java-main-stub-keyword=$stubJava fe-src-stub-keyword=$stubFe"
    exit 0
}

Write-Output "== ECOS pseudo-impl scan (stable output) =="
$report | Sort-Object | ForEach-Object { Write-Output $_ }
if ($violations.Count -gt 0) {
    Write-Output ""
    Write-Output "== VIOLATIONS =="
    $violations | ForEach-Object { Write-Output $_ }
    exit 1
}
Write-Output "RESULT: PASS"
exit 0
