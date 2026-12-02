# ai-baseline-report.ps1 - ECOS AI performance baseline report (read-only).
# Usage:
#   .\ai-baseline-report.ps1                 # default: last 7 days
#   .\ai-baseline-report.ps1 -Days 30
#
# Data source: sys_agent_call_log (written by LlmUsageMeter.persist — already carries
#   tokens_input / tokens_output / duration_ms / status; T-1.6 reconfirmed 2026-12-01:
#   meter was ALREADY recording these, only the aggregate report was missing).
# Output: P50 / P95 latency, token totals, success rate — 4 required metrics (T-1.6-A2).
# Requires: ecos-postgres container up (docker exec psql). Exit 1 if DB unreachable
#   (no fabricated zeros — no-data must be visible).
param([int]$Days = 7)
$ErrorActionPreference = 'Stop'

$Sql = @"
SELECT
  COUNT(*)                                                              AS total_calls,
  COUNT(*) FILTER (WHERE status = 'success')                            AS success_calls,
  ROUND(100.0 * COUNT(*) FILTER (WHERE status = 'success') / NULLIF(COUNT(*),0), 2) AS success_rate_pct,
  COALESCE(SUM(tokens_input), 0)                                        AS tokens_input_total,
  COALESCE(SUM(tokens_output), 0)                                       AS tokens_output_total,
  COALESCE(SUM(tokens_input + tokens_output), 0)                        AS tokens_total,
  PERCENTILE_CONT(0.5)  WITHIN GROUP (ORDER BY duration_ms)             AS p50_latency_ms,
  PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY duration_ms)             AS p95_latency_ms
FROM sys_agent_call_log
WHERE created_time >= NOW() - INTERVAL '$Days days';
"@

Write-Output "== ECOS AI baseline report (last $Days days, source=sys_agent_call_log) =="

$raw = docker exec ecos-postgres psql -U postgres -d sys_man -t -A -F ' | ' -c $Sql 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Output "ERROR: PostgreSQL unreachable (ecos-postgres not running?). Detail:"
    Write-Output $raw
    Write-Output "RESULT: UNAVAILABLE (no fabricated baseline)"
    exit 1
}

$line = ($raw | Where-Object { $_ -match '\|' } | Select-Object -First 1)
if (-not $line) {
    Write-Output "ERROR: unexpected psql output shape: $raw"
    exit 1
}
$cols = $line -split '\s*\|\s*'
if ($cols.Count -lt 8) {
    Write-Output "ERROR: expected 8 columns, got $($cols.Count): $line"
    exit 1
}

Write-Output ("total_calls      = {0}" -f $cols[0])
Write-Output ("success_rate_pct = {0}" -f $cols[2])
Write-Output ("tokens_input     = {0}" -f $cols[3])
Write-Output ("tokens_output    = {0}" -f $cols[4])
Write-Output ("tokens_total     = {0}" -f $cols[5])
Write-Output ("p50_latency_ms   = {0}" -f $cols[6])
Write-Output ("p95_latency_ms   = {0}" -f $cols[7])

if ([int64]$cols[0] -eq 0) {
    Write-Output "NOTE: zero calls in window — baseline is EMPTY (run a real workload first)"
}
Write-Output "RESULT: PASS (4 metrics: P50 / P95 / token / success rate)"
exit 0
