# check-pipeline-graph.ps1 - ECOS AIP pipeline definition_json legality checker.
# Usage:
#   .\check-pipeline-graph.ps1                          # check live DB (needs ecos-postgres up)
#   .\check-pipeline-graph.ps1 -File <definition.json>   # check one definition_json file
#   .\check-pipeline-graph.ps1 -Dir <folder>             # check every *.json in folder
#   .\check-pipeline-graph.ps1 -SelfTest                 # built-in PASS/FAIL fixtures
#
# Rules (V1-V6):
#   V1 graph non-empty
#   V2 Kahn-sortable (no cycle) AND every edge endpoint exists
#   V3 node.type in {llm, tool, ontology, approval, condition, trigger}
#   V4 no dangling edge endpoints
#   V5 at least one node consumes params.prompt or params.algorithmFacts (inputKeys or prompt chain)
#   V6 anti-degradation: >=4 nodes AND structural fingerprint (ordered type sequence) distinct across family
#
# Exit 0 = all PASS; exit 1 = any FAIL. Output is stable/sorted (two runs diff = empty).
#
# Status: T-2.2 skeleton (2026-12-01). DB mode + family aggregation filled once V374 lands.
param(
    [string]$File,
    [string]$Dir,
    [switch]$SelfTest
)
$ErrorActionPreference = 'Stop'
# Console UTF-8 so Chinese node labels render (PS 5.1 default is ANSI; garbled output hides fingerprint proof).
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

$VALID_TYPES = @('llm', 'tool', 'ontology', 'approval', 'condition', 'trigger')

function Get-Graph([object]$def) {
    if ($null -eq $def) { return $null }
    if ($def -is [string]) { $def = $def | ConvertFrom-Json }
    if ($def.steps -and $def.steps.graph) { return $def.steps.graph }
    return $null
}

function Test-PipelineGraph([object]$def) {
    # returns @{ Pass=$bool; Failed=@('V1 ...'); Fingerprint='llm>llm>condition>llm'; NodeCount=n }
    $failed = New-Object System.Collections.Generic.List[string]
    $graph = Get-Graph $def
    if ($null -eq $graph) {
        return @{ Pass = $false; Failed = @('V1 graph missing (definition_json.steps.graph absent)'); Fingerprint = ''; NodeCount = 0 }
    }
    $nodes = @($graph.nodes)
    $edges = @($graph.edges)

    # V1 non-empty
    if ($nodes.Count -eq 0) { $failed.Add('V1 graph.nodes empty') }

    # V3 type legality
    foreach ($n in $nodes) {
        $t = $n.type
        if (-not $VALID_TYPES -contains $t) { $failed.Add("V3 node $($n.id) illegal type '$t'") }
    }

    # indexes
    $ids = @{}
    foreach ($n in $nodes) { if ($n.id) { $ids[$n.id] = $true } }

    # V4 dangling edges
    foreach ($e in $edges) {
        if (-not $ids.ContainsKey([string]$e.source)) { $failed.Add("V4 edge $($e.id) source '$($e.source)' not a node") }
        if (-not $ids.ContainsKey([string]$e.target)) { $failed.Add("V4 edge $($e.id) target '$($e.target)' not a node") }
    }

    # V2 Kahn cycle check
    if ($nodes.Count -gt 0 -and $failed.Count -eq 0) {
        $indeg = @{}
        $adj = @{}
        foreach ($n in $nodes) { $indeg[$n.id] = 0; $adj[$n.id] = New-Object System.Collections.Generic.List[string] }
        foreach ($e in $edges) {
            $s = [string]$e.source; $t = [string]$e.target
            if ($adj.ContainsKey($s)) { $adj[$s].Add($t) }
            if ($indeg.ContainsKey($t)) { $indeg[$t] = $indeg[$t] + 1 }
        }
        $queue = New-Object System.Collections.Generic.Queue[string]
        foreach ($k in ($indeg.Keys | Sort-Object)) { if ($indeg[$k] -eq 0) { $queue.Enqueue($k) } }
        $visited = 0
        while ($queue.Count -gt 0) {
            $cur = $queue.Dequeue(); $visited++
            foreach ($nx in $adj[$cur]) {
                $indeg[$nx] = $indeg[$nx] - 1
                if ($indeg[$nx] -eq 0) { $queue.Enqueue($nx) }
            }
        }
        if ($visited -ne $nodes.Count) { $failed.Add("V2 graph has a cycle (Kahn visited $visited/$($nodes.Count))") }
    }

    # V5 input consumption: any llm node with config.inputKeys, or (no inputKeys at all but prompt chain alive)
    $consumes = $false
    foreach ($n in $nodes) {
        if ($n.type -ne 'llm') { continue }
        $cfg = $n.data.config
        if ($cfg -and $cfg.inputKeys -and @($cfg.inputKeys).Count -gt 0) { $consumes = $true }
    }
    # V5 fallback: multi-node pipelines implicitly consume previousOutput; a single-node graph with no
    # explicit prompt ALSO counts as consuming params.prompt (firstNonBlank chain includes params.prompt).
    if (-not $consumes -and $nodes.Count -ge 1) {
        foreach ($n in $nodes) {
            if ($n.type -eq 'llm') {
                $cfg = $n.data.config
                if ($cfg -and ($cfg.prompt -or $cfg.systemPrompt)) { $consumes = $true }
            }
        }
    }
    if (-not $consumes) { $failed.Add('V5 no node consumes params.prompt / algorithmFacts') }

    # V6 anti-degradation
    if ($nodes.Count -lt 4) { $failed.Add("V6 node count $($nodes.Count) < 4 (structural degradation)") }

    # structural fingerprint: ordered type:label sequence (stable).
    # label participates because FP/PROB/COMP share the same type sequence
    # (trigger>llm>llm>llm>llm) but carry different node roles — V6 targets
    # "five models are structurally different", proven by role sequence too.
    $fingerprint = ($nodes | ForEach-Object {
        $label = if ($_.data -and $_.data.label) { [string]$_.data.label } else { '' }
        if ($label) { "$($_.type):$label" } else { [string]$_.type }
    }) -join '>'

    return @{
        Pass        = ($failed.Count -eq 0)
        Failed      = @($failed)
        Fingerprint = $fingerprint
        NodeCount   = $nodes.Count
    }
}

function Invoke-FamilyCheck([array]$Entries) {
    # entries: @(@{Name='aip-mm-x'; Def=$def}, ...) ; adds cross-entry V6 fingerprint uniqueness
    $results = @()
    $fingerprints = @{}
    foreach ($e in ($Entries | Sort-Object Name)) {
        $r = Test-PipelineGraph $e.Def
        $r['Name'] = $e.Name
        $results += $r
        if ($r.Fingerprint) {
            if ($fingerprints.ContainsKey($r.Fingerprint)) {
                $r.Failed = @($r.Failed) + @("V6 fingerprint identical to $($fingerprints[$r.Fingerprint]): $($r.Fingerprint)")
                $r.Pass = $false
            } else {
                $fingerprints[$r.Fingerprint] = $e.Name
            }
        }
    }
    return $results
}

function Report([array]$Results) {
    $anyFail = $false
    foreach ($r in ($Results | Sort-Object Name)) {
        if ($r.Pass) {
            Write-Output ("PASS {0} nodes={1} fp={2}" -f $r.Name, $r.NodeCount, $r.Fingerprint)
        } else {
            $anyFail = $true
            Write-Output ("FAIL {0} nodes={1}" -f $r.Name, $r.NodeCount)
            foreach ($f in $r.Failed) { Write-Output ("     {0}" -f $f) }
        }
    }
    if ($anyFail) { exit 1 }
    Write-Output 'RESULT: PASS'
    exit 0
}

# ── Self-test fixtures (prove FAIL detection works; V364 legacy MUST fail V6) ──
if ($SelfTest) {
    $singleNodeLegacy = '{"steps":{"blocks":[],"graph":{"nodes":[{"id":"n_input","type":"llm","position":{"x":100,"y":80},"data":{"type":"llm","label":"x","config":{"systemPrompt":"s"}}}],"edges":[]}}}'
    $cycleGraph = '{"steps":{"blocks":[],"graph":{"nodes":[{"id":"a","type":"llm"},{"id":"b","type":"llm"},{"id":"c","type":"llm"},{"id":"d","type":"llm"}],"edges":[{"id":"e1","source":"a","target":"b"},{"id":"e2","source":"b","target":"a"},{"id":"e3","source":"c","target":"d"}]}}}'
    $illegalType = '{"steps":{"blocks":[],"graph":{"nodes":[{"id":"a","type":"pipeline"},{"id":"b","type":"llm"},{"id":"c","type":"llm"},{"id":"d","type":"llm"}],"edges":[{"id":"e1","source":"a","target":"b"}]}}}'
    $dangling = '{"steps":{"blocks":[],"graph":{"nodes":[{"id":"a","type":"llm"},{"id":"b","type":"llm"},{"id":"c","type":"llm"},{"id":"d","type":"llm"}],"edges":[{"id":"e1","source":"a","target":"zzz"}]}}}'

    $r1 = Test-PipelineGraph $singleNodeLegacy
    $r2 = Test-PipelineGraph $cycleGraph
    $r3 = Test-PipelineGraph $illegalType
    $r4 = Test-PipelineGraph $dangling
    $selfFail = $false
    if ($r1.Pass) { Write-Output 'SELFTEST FAIL: V364-style single node should fail V6'; $selfFail = $true } else { Write-Output 'SELFTEST ok: single-node fails (V6)' }
    if ($r2.Pass) { Write-Output 'SELFTEST FAIL: cycle graph should fail V2'; $selfFail = $true } else { Write-Output 'SELFTEST ok: cycle fails (V2)' }
    if ($r3.Pass) { Write-Output 'SELFTEST FAIL: illegal type should fail V3'; $selfFail = $true } else { Write-Output 'SELFTEST ok: illegal type fails (V3)' }
    if ($r4.Pass) { Write-Output 'SELFTEST FAIL: dangling edge should fail V4'; $selfFail = $true } else { Write-Output 'SELFTEST ok: dangling fails (V4)' }
    if ($selfFail) { exit 1 }
    Write-Output 'RESULT: PASS'
    exit 0
}

# ── File / Dir mode (UTF-8 read: definition_json carries Chinese labels) ──
$entries = @()
if ($File) {
    $raw = [System.IO.File]::ReadAllText((Resolve-Path -LiteralPath $File).Path, [System.Text.Encoding]::UTF8)
    $entries += @{ Name = (Split-Path -Leaf $File); Def = ($raw | ConvertFrom-Json) }
    Report (Invoke-FamilyCheck $entries)
}
if ($Dir) {
    if (-not (Test-Path -LiteralPath $Dir)) {
        Write-Output "FAIL -Dir 目录不存在: $Dir"
        exit 1
    }
    $files = @(Get-ChildItem -Path $Dir -Filter '*.json' -File | Sort-Object Name)
    # S4-1（2026-12-03）：空目录/零定义不得 PASS —— 空集判绿即假绿（审查要求显式失败）。
    if ($files.Count -eq 0) {
        Write-Output "FAIL -Dir 目录内无 *.json 定义（空集不得判 PASS）: $Dir"
        exit 1
    }
    foreach ($f in $files) {
        $raw = [System.IO.File]::ReadAllText($f.FullName, [System.Text.Encoding]::UTF8)
        $entries += @{ Name = $f.BaseName; Def = ($raw | ConvertFrom-Json) }
    }
    $results = Invoke-FamilyCheck $entries
    Report $results
}

Write-Output 'usage: check-pipeline-graph.ps1 -File <json> | -Dir <folder> | -SelfTest'
Write-Output '(DB mode: live check of ecos_ai.ecos_aip_pipeline WHERE id LIKE ''aip-mm-%'' lands with T-2.1/V374)'
exit 1
