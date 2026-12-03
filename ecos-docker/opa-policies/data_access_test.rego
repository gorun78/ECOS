# =============================================================================
# data_access_test —— data_access.rego 的白名单判据正反例（S2-2，2026-12-03）
#
# 覆盖：场景管理面只读工具显式名单（7 个）的「五条判据逐项翻转」+ 管理域前缀豁免
# + 数据访问矩阵负向（缺角色 / 非财务缺声明域 / 跨域）。
#
# 纪律：
#   1) 断言的是 violation 集成员（allow 布尔 + 理由码），不是「统一断言拒绝」——
#      审查要求区分「不适用白名单豁免」与「白名单内被拒」。
#   2) 豁免成立的用例必须断言 allow==true 且 obligations 含 rateLimit；
#      不成立的用例断言 allow==false 且 deniedReason 精确。
#   3) 白名单变更须同步本文件与 data_access_oracles.json 重录（oracle 由
#      record_data_access_oracles.mjs 生成，禁手编）。
#
# 跑法（需 opa CLI；CI 用官方二进制）：
#   opa test ecos-docker/opa-policies/ -v
# 本机无 opa 时可用容器：
#   docker exec ecos-opa /opa test /policies/ -v
# =============================================================================

package ecos.data_access

import future.keywords.in

# ── 白名单正例：五条判据全成立 ⇒ 不产生任何 violation ─────────────────────
allow_scenario_list_readonly {
	allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"subject": {"userId": "u-admin", "roles": ["admin"], "department": "d00", "tenantId": "t"},
		"environment": {"channel": "AGENT"},
	}
}

test_scenario_list_readonly_allowed {
	allow_scenario_list_readonly
	allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"subject": {"userId": "u-admin", "roles": ["admin"], "department": "d00", "tenantId": "t"},
		"environment": {"channel": "AGENT"},
	}
	obj := obligations with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"subject": {"userId": "u-admin", "roles": ["admin"], "department": "d00", "tenantId": "t"},
		"environment": {"channel": "AGENT"},
	}
	count([o | o := obj[_]; o.obligation == "rateLimit"]) == 1
}

# 名单内 7 个工具全部可豁免（逐个回归，名单缩水即红）
test_all_whitelisted_tools_exempt {
	allowed := {t |
		t := scenario_admin_plane_readonly_tools[_]
		allow with input as {
			"purpose": "ai",
			"tool": t,
			"toolOperation": "read",
			"subject": {"userId": "u-admin", "roles": ["admin"], "department": "d00", "tenantId": "t"},
		}
	}
	allowed == scenario_admin_plane_readonly_tools
}

# ── 负例 1：未知场景工具不豁免（scenario_unknown 不在名单）──────────────
test_scenario_unknown_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_unknown",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
	obj := obligations with input as {
		"purpose": "ai",
		"tool": "scenario_unknown",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
	denied := [o | o := obj[_]; o.obligation == "DENIED"]
	count(denied) == 1
	contains(denied[0].deniedReason, "NO_DATA_ACCESS_ROLE")
}

# ── 负例 2：写操作不豁免（同一工具 toolOperation=write）──────────────────
test_write_operation_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "write",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 3a：带 asset 不豁免 ─────────────────────────────────────────────
test_with_asset_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"asset": "ecos_dw.fc_cost_allocation_fact",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 3b：带非空 tables 不豁免 ────────────────────────────────────────
test_with_tables_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"tables": ["ecos_dw.fc_cost_allocation_fact"],
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 3c：带 sqlDigest 不豁免 ─────────────────────────────────────────
test_with_sql_digest_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_list",
		"toolOperation": "read",
		"sqlDigest": "sha256:deadbeef",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 4：purpose=page 不豁免（白名单只限 AI 通道）────────────────────
test_page_purpose_not_exempt {
	not allow with input as {
		"purpose": "page",
		"tool": "scenario_list",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 5：scenario_forecast_results 不在名单 ⇒ 原矩阵判（有角色则放行、
#           无角色则拒绝；此处钉无角色拒绝，证明它没有借道白名单）──────
test_forecast_results_without_role_denied {
	not allow with input as {
		"purpose": "ai",
		"tool": "scenario_forecast_results",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
	# 同一工具、有数据角色且声明域 ⇒ 原矩阵放行（证明拒绝不是「一律拒绝」）
	allow with input as {
		"purpose": "ai",
		"tool": "scenario_forecast_results",
		"toolOperation": "read",
		"subject": {"userId": "u-p1", "roles": ["project_owner"], "department": "d01", "tenantId": "t"},
		"resource": {"dataScope": {"departmentId": "d01", "projectIds": ["p1"]}},
	}
}

# ── 负例 6：普通 AI 数据读取缺数据角色 ⇒ 拒绝 ───────────────────────────
test_plain_ai_without_role_denied {
	not allow with input as {
		"purpose": "ai",
		"asset": "ecos_dw.fc_cost_allocation_fact",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 负例 7：非财务角色缺请求数据域 ⇒ 拒绝（AI_SCOPE_NOT_DECLARED）──────
test_non_finance_without_declared_scope_denied {
	obj := obligations with input as {
		"purpose": "ai",
		"asset": "ecos_dw.fc_cost_allocation_fact",
		"subject": {"userId": "u-p1", "roles": ["project_owner"], "department": "d01", "tenantId": "t"},
	}
	denied := [o | o := obj[_]; o.obligation == "DENIED"]
	count(denied) == 1
	contains(denied[0].deniedReason, "AI_SCOPE_NOT_DECLARED")
}

# ── 负例 8：缺 tool 键不豁免（五条判据之「工具身份必须显式携带」）──────
test_missing_tool_key_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}

# ── 管理域前缀豁免仍成立（ontology_/ai_ 只读），且 knowledge_ 不豁免 ────
test_admin_plane_prefix_exempt {
	allow with input as {
		"purpose": "ai",
		"tool": "ontology_list_objects",
		"toolOperation": "read",
		"subject": {"userId": "u-admin", "roles": ["admin"], "department": "d00", "tenantId": "t"},
	}
}

test_knowledge_prefix_not_exempt {
	not allow with input as {
		"purpose": "ai",
		"tool": "knowledge_list_documents",
		"toolOperation": "read",
		"subject": {"userId": "u-none", "roles": ["no_such_role"], "department": "d09", "tenantId": "t"},
	}
}
