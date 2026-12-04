package ecos.rbac

# OPA 0.63.0 上 `some r in ...` 需要显式导入 future 关键字（Rego v1 之前不是默认语法）。
# 本轮加 is_scenario_admin 时才用到该表达式；若不加此行，容器会以
# rego_parse_error 崩溃重启（实测：load error 直接拒绝整个 bundle）。
import future.keywords.in

default allow = false

# ═══ 管道执行裁决面（PMO-75 批1-T3 补，2026-12-03）═══
# 裁决链：PipelineController#executeDefinition → checkAbacBeforeExecute
# → PipelineSecurityService.evaluateExecute → policy-engine/evaluate(policy=rbac)。
#
# 收口前历史形态：规则只认 `input.role == "system"`，而调用方把角色硬编码成 "system"
# ⇒ 真实用户（admin）执行管道也"恰好"通过，规则与真实身份零关系（D-04 根因）。
# 应用侧已改送入口请求真实角色（role + subject + tenant，定时腿无角色送空串）。
# 注意 role 形态：CallerCredentialSource 中继的是**逗号拼接的角色集**
# （如 "ROLE_SUPER_ADMIN,ADMIN,SECURITY_AUDITOR"），精确等值比较会恒 false，
# 故按「拆分后任一角色命中」判定。
is_pipeline_admin {
    input.role == "system"
}
is_pipeline_admin {
    some r in split(input.role, ",")
    r == "admin"
}
is_pipeline_admin {
    some r in split(input.role, ",")
    r == "ROLE_SUPER_ADMIN"
}
is_pipeline_admin {
    some r in input.subject.roles
    r == "admin"
}
is_pipeline_admin {
    some r in input.subject.roles
    r == "ROLE_SUPER_ADMIN"
}

allow {
    input.action == "pipeline.execute"
    is_pipeline_admin
}

allow {
    input.action == "read"
    input.role != ""
}

allow {
    input.action == "list"
    input.role != ""
}

allow {
    input.action == "get"
    input.role != ""
}

# ═══ 场景状态机迁移动作（2026-11-17 D57 收口，用户授权批）═══
# 裁决链：ScenarioStatusMachine.assertTransition → SecurityEngineMigrationPermissionChecker.isAllowed
# → WorkspaceSecurityEngineClient.evaluate(permissionPoint=scenario:write|scenario:activate)
# → PolicyEngineController(/api/v1/security/policy-engine/evaluate, policy=rbac) → 本包。
# 载荷：WorkspaceSecurityEngineClient:284 固定送 {action:<permissionPoint>, permission:<同>,
#       subject:{userId, role:"user"}} —— 顶层无 role，故规则以 permission 字段为准，
#       并保留 action 判据供其它调用方复用。
#
# 为什么不是"补数据库权限行"：td_permission 里有 scenario:* 但状态机走的是 OPA evaluate，
# 而本包此前对 scenario:write/activate 零规则 ⇒ default allow=false ⇒ EVALUATED_DENY。
# 2026-11-17 实测：{"action":"scenario:write"} → allow:false；补本组规则后应转 allow:true。
#
# ── 2026-11-17 第二轮：从「已认证即放行」收紧到角色级 ──
# 首版四规则判据是 input.subject.userId != ""，实测 DEPT_USER 调 scenario:write 也返
# allow:true —— 等于「任何登录用户都能改场景状态」。用户裁决「收紧到角色级」。
#
# 配套改动（同批）：WorkspaceSecurityEngineClient.evaluate 此前把 subject 硬编码为
# {userId, role:"user"}，角色恒为字面量 "user"，OPA 侧根本判不出角色。现改为送真实
# 角色：role = 首个角色、roles = 完整列表（值取自 JWT claims，形如
# ["ROLE_SUPER_ADMIN","admin","SECURITY_AUDITOR"]）。
#
# 分级：
#   写类（write / activate / publish）→ 需管理角色
#   读类（read）                     → 已认证即可（读面不属于越权风险面）
# 管理角色同时认两套命名：既有规则里 input.role == "admin" 与 =="ROLE_SUPER_ADMIN" 并存。
is_scenario_admin {
    input.subject.role == "admin"
}
is_scenario_admin {
    input.subject.role == "ROLE_SUPER_ADMIN"
}
is_scenario_admin {
    some r in input.subject.roles
    r == "admin"
}
is_scenario_admin {
    some r in input.subject.roles
    r == "ROLE_SUPER_ADMIN"
}

allow {
    input.action == "scenario:write"
    is_scenario_admin
}

allow {
    input.action == "scenario:activate"
    is_scenario_admin
}

allow {
    input.action == "scenario:read"
    input.subject.userId != ""
}

allow {
    input.action == "scenario:publish"
    is_scenario_admin
}

# ═══ WAgent L3 特权动作（2026-11-11 用户 /goal 批 A 授权，A-α 最小面）═══
# 裁决链：WAgentCandidateController.publish / WAgentDecisionActionController.commit
# → AiSecurityEngineClient.evaluate(roles) → policy-engine/evaluate(policy=rbac)
# → 本包。input.role = 主体角色集首角色（buildEvaluateBody 归一，admin/ROLE_SUPER_ADMIN）。
# 仍未放行：ai:guardrail:input/output（Copilot 工具裁决面，属另一裁决通道 data_access，
# 待其专属裁决批处理，不在本次授权面内）。
allow {
    input.action == "candidate:publish"
    input.role == "admin"
}

allow {
    input.action == "candidate:publish"
    input.role == "ROLE_SUPER_ADMIN"
}

allow {
    input.action == "action:commit"
    input.role == "admin"
}

allow {
    input.action == "action:commit"
    input.role == "ROLE_SUPER_ADMIN"
}

# ═══ 内容护栏裁决面（2026-11-14 用户裁决：补策略后验证 V-COP-014）═══
# 裁决链：GuardrailsServiceImpl.validate → AiSecurityEngineClient.evaluateData
# → policy-engine/evaluate(policy=rbac, action=ai:guardrail:input|output)
# 本规则只表达「已认证主体可进入护栏裁决」——通过与否仍由 security-engine 的
# 规则引擎（脱敏义务/违规判定）决定，不是"一律放行内容"。
# 无此规则时 copilot 工具链在第一次护栏调用即 403，会话压根不会被创建（V-COP-014 BLOCKED 根因）。
#
# 注意载荷形态：护栏调用方（GuardrailsServiceImpl#evaluateBody）送的是
#   {action, type, stage, subject:{userId, roles:[...]}, content, ...}
# ——角色在 subject.roles 数组里，**没有**顶层 role。只判 input.role 会让规则恒 false
# （2026-11-14 实测：payload 带 subject.roles 时 allow=false）。
# 顶层 role 判据保留，供其它单角色调用方（buildEvaluateBody 归一形态）复用。
allow {
    startswith(input.action, "ai:guardrail:")
    input.role != ""
}

allow {
    startswith(input.action, "ai:guardrail:")
    count(input.subject.roles) > 0
}

# ═══ LLM 外发裁决面（2026-11-14 同批：V-COP-014 会话连续性前置）═══
# 裁决链：LLMGatewayImpl.abacVerdictForLlmCall → SecurityEngineBridge.evaluateVerdict(action="llm:chat")
# 载荷：{action:"llm:chat", provider, model, subject:{userId, tenantId, role:"llm-gateway-service"}}
# 无此规则时任何 copilot/agent 会话在第一次 LLM 调用即 403→UNEVALUATED→ECOS-AI-503，
# 会话消息永远写不进去（V-COP-014 第二层阻塞，2026-11-14 实测 policyState=EVALUATED_DENY）。
# 只放行网关内部服务主体；终端用户身份（userId=u-*）不在此规则面内。
allow {
    input.action == "llm:chat"
    input.subject.role == "llm-gateway-service"
}

# ═══ 模型注册写面（2026-11-19 E-3 收口，用户裁决「模型注册数据入表」）═══
# 裁决链：AiModelCatalogController#registerLlmModel
# → AiSecurityEngineClient.evaluate(userId, tenantId, roles, "ai:model:register", attrs)
# → policy-engine/evaluate(policy=rbac) → 本包。
#
# 载荷形态：buildEvaluateBody 归一后送 input.role（首角色）+ input.subject.roles（全量），
# 与 scenario:* / candidate:publish 同形。两套命名都要认（admin 与 ROLE_SUPER_ADMIN 并存）。
#
# 为什么不是契约里的 role:AI_ADMIN：该角色码在 td_role 与全仓源码中**零命中**，
# 只是设计文档的占位命名。平台既有超管码是 ROLE_SUPER_ADMIN（td_role.role_code，
# 且是 PermissionAspect / rbac.rego 其它规则组的唯一命中形态）。模型注册属平台级
# 配置写操作，按超管码授权与既有口径一致；**不新造角色**（避免出现无人可授的空角色）。
#
# 未挂此规则前：default allow = false ⇒ 注册面恒 EVALUATED_DENY ⇒ 403。
is_ai_model_admin {
    input.role == "admin"
}
is_ai_model_admin {
    input.role == "ROLE_SUPER_ADMIN"
}
is_ai_model_admin {
    some r in input.subject.roles
    r == "admin"
}
is_ai_model_admin {
    some r in input.subject.roles
    r == "ROLE_SUPER_ADMIN"
}

allow {
    input.action == "ai:model:register"
    is_ai_model_admin
}

# ═══ KB 检索裁决面（2026-11-28 #17 收口，用户授权「按最小面补齐」）═══
# 裁决链：KnowledgeRetrievalQueryService.search/answer
# → KnowledgeNavSecurityEngineClient.evaluatePolicy(action, attrs)
# → policy-engine/evaluate(policy=rbac) → 本包。
#
# 载荷形态：payload 由 KnowledgeNavSecurityEngineClient 构造 —— 顶层只有
# {action, subject:{userId, tenantId, role}}（真实当前角色，strings 见 currentRoleOrDefault），
# **没有**顶层 role，与 scenario:* / ai:guardrail:* 同形的"角色在 subject 里"。
#
# 无此规则时：default allow = false ⇒ kb.retrieval.search / kb.retrieval.answer
# 恒 EVALUATED_DENY ⇒ 403 ECOS-KB-062，检索与问答两条腿都不可用
# （2026-11-27 演练 §十一 #17 实测；rbac.rego 全 181 行零命中 "kb."）。
#
# 分级（用户裁决「读面与 scenario:read 同级」）：
#   kb.retrieval.search / answer 属读面，已认证即可；
#   写面（kb:write 等）不在本次授权面内，仍走各自裁决通道。
# 判据只认"已认证"：subject.userId 非空且非 anonymous。当前客户端恒填
# currentUserIdOrAnonymous()，anonymous 由该函数自身保证不会出现（无 token 时
# 直接 unevaluated），此处仍显式判一次，防未来改客户端时误放匿名。
is_authenticated_kb_subject {
    input.subject.userId != ""
    input.subject.userId != "anonymous"
}

allow {
    input.action == "kb.retrieval.search"
    is_authenticated_kb_subject
}

allow {
    input.action == "kb.retrieval.answer"
    is_authenticated_kb_subject
}
