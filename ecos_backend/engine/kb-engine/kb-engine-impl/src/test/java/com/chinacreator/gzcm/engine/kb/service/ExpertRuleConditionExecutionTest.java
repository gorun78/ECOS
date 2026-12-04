package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.engine.kb.dao.RuleExecutionLogDao;
import com.chinacreator.gzcm.engine.kb.model.ExpertRule;
import com.chinacreator.gzcm.engine.kb.repository.ExpertRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TASK-001/TASK-002 验收测试 —— 规则条件真实执行 + 执行记录可追溯。
 *
 * <p>对应任务书验收标准：</p>
 * <ul>
 *   <li>{@code amount > 10000} 在不同金额下得到正确结果；</li>
 *   <li>{@code A AND B}、{@code A OR B}、{@code NOT A} 正确执行；</li>
 *   <li>空值、类型不匹配、未知字段、非法表达式<b>不能错误命中</b>（失败 ≠ 未命中）；</li>
 *   <li>未授权字段不能被表达式访问；</li>
 *   <li>每次执行可追溯规则版本与执行结果。</li>
 * </ul>
 */
class ExpertRuleConditionExecutionTest {

    private ExpertRuleMapper ruleMapper;
    private RuleExecutionLogDao executionLogDao;
    private ExpertRuleServiceImpl service;

    @BeforeEach
    void setUp() {
        ruleMapper = mock(ExpertRuleMapper.class);
        executionLogDao = mock(RuleExecutionLogDao.class);
        service = new ExpertRuleServiceImpl(ruleMapper, new RuleConditionEvaluator(), executionLogDao);
    }

    private ExpertRule rule(String condition) {
        ExpertRule r = new ExpertRule();
        r.setId("r1");
        r.setName("测试规则");
        r.setCondition(condition);
        r.setAction("APPROVE");
        r.setEnabled(true);
        r.setUpdatedAt(1733220000000L);  // 规则版本指纹（updated_at 毫秒）
        return r;
    }

    private Map<String, Object> ctx(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("amount > 10000：15000 命中 / 5000 不命中 / 边界 10000 不命中")
    void comparison() {
        when(ruleMapper.findById("r1")).thenReturn(rule("amount > 10000"));

        assertTrue((Boolean) service.executeRule("r1", ctx("amount", 15000)).get("fired"), "15000 应命中");
        assertFalse((Boolean) service.executeRule("r1", ctx("amount", 5000)).get("fired"), "5000 不应命中");
        assertFalse((Boolean) service.executeRule("r1", ctx("amount", 10000)).get("fired"), "边界 10000 不应命中（严格大于）");
        verify(executionLogDao, times(3)).insert(anyString(), eq("r1"), anyString(), anyString(),
                anyString(), anyBoolean(), anyString(), nullable(String.class), nullable(String.class), anyLong());
    }

    @Test
    @DisplayName("AND / OR / NOT 逻辑组合正确执行")
    void logicOps() {
        when(ruleMapper.findById("r1")).thenReturn(rule("amount > 10000 AND level == 'VIP'"));

        assertTrue((Boolean) service.executeRule("r1", ctx("amount", 20000, "level", "VIP")).get("fired"));
        assertFalse((Boolean) service.executeRule("r1", ctx("amount", 20000, "level", "NORMAL")).get("fired"));
        assertFalse((Boolean) service.executeRule("r1", ctx("amount", 100, "level", "VIP")).get("fired"));

        when(ruleMapper.findById("r1")).thenReturn(rule("amount > 10000 OR level == 'VIP'"));
        assertTrue((Boolean) service.executeRule("r1", ctx("amount", 100, "level", "VIP")).get("fired"));

        when(ruleMapper.findById("r1")).thenReturn(rule("NOT(level == 'VIP')"));
        assertTrue((Boolean) service.executeRule("r1", ctx("level", "NORMAL")).get("fired"));
        assertFalse((Boolean) service.executeRule("r1", ctx("level", "VIP")).get("fired"));
    }

    @Test
    @DisplayName("未知字段 → 执行失败（ERROR），不得落为 fired=true")
    void unknownFieldFailsClosed() {
        when(ruleMapper.findById("r1")).thenReturn(rule("ghostField > 1"));

        Map<String, Object> out = service.executeRule("r1", ctx("amount", 20000));
        assertEquals("ERROR", out.get("status"), "未知字段必须显式失败");
        assertEquals(Boolean.FALSE, out.get("fired"), "失败绝不能落为命中");
        assertEquals(RuleConditionEvaluator.ERR_FIELD_NOT_ALLOWED, out.get("errorCode"));
    }

    @Test
    @DisplayName("非法表达式 → 显式失败（语法错误码），且拒绝入库")
    void invalidExpressionRejected() {
        when(ruleMapper.findById("r1")).thenReturn(rule("amount >>> 100"));

        Map<String, Object> out = service.executeRule("r1", ctx("amount", 20000));
        assertEquals("ERROR", out.get("status"));
        assertEquals(Boolean.FALSE, out.get("fired"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.createRule(rule("amount >>> 100")),
                "非法表达式必须在创建时被拒（禁入库存假规则）");
        assertTrue(ex.getMessage().contains("RULE-EXPR-001"));
        verify(ruleMapper, never()).insert(any());
    }

    @Test
    @DisplayName("类型不匹配/空上下文 → 失败而非命中")
    void typeMismatchAndEmptyContext() {
        when(ruleMapper.findById("r1")).thenReturn(rule("amount > 10000"));
        Map<String, Object> out = service.executeRule("r1", ctx("amount", "not-a-number"));
        assertEquals("ERROR", out.get("status"), "字符串与数字比较必须失败而非静默 false/true");
        assertEquals(Boolean.FALSE, out.get("fired"));

        Map<String, Object> empty = service.executeRule("r1", Map.of());
        assertEquals("ERROR", empty.get("status"), "空上下文引用字段必须失败");
        assertEquals(Boolean.FALSE, empty.get("fired"));
    }

    @Test
    @DisplayName("停用规则不执行（DISABLED），也不写执行记录")
    void disabledRuleSkipped() {
        ExpertRule r = rule("amount > 0");
        r.setEnabled(false);
        when(ruleMapper.findById("r1")).thenReturn(r);

        Map<String, Object> out = service.executeRule("r1", ctx("amount", 1));
        assertEquals("DISABLED", out.get("status"));
        assertEquals(Boolean.FALSE, out.get("fired"));
        verify(executionLogDao, never()).insert(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyBoolean(), anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    @DisplayName("执行结果携带规则版本 + executionId（可追溯）")
    void versionTraceability() {
        when(ruleMapper.findById("r1")).thenReturn(rule("amount > 0"));

        Map<String, Object> out = service.executeRule("r1", ctx("amount", 1));
        assertEquals("1733220000000", out.get("ruleVersion"), "返回体须带规则版本指纹");
        assertNotNull(out.get("executionId"), "返回体须带执行记录 ID");
        assertEquals("EVALUATED", out.get("status"));
        // 写台账时必须带同一版本
        verify(executionLogDao).insert(anyString(), eq("r1"), eq("测试规则"), eq("1733220000000"),
                anyString(), eq(true), eq("EVALUATED"), isNull(), isNull(), anyLong());
    }

    @Test
    @DisplayName("求值器单元：白名单外的上下文键不可被引用")
    void whitelistRestrictsFields() {
        RuleConditionEvaluator ev = new RuleConditionEvaluator();
        Map<String, Object> context = ctx("amount", 20000, "secretToken", "xyz");

        RuleConditionEvaluator.RuleEvaluationException ex = assertThrows(
                RuleConditionEvaluator.RuleEvaluationException.class,
                () -> ev.evaluate("secretToken == 'xyz'", context, java.util.Set.of("amount")));
        assertEquals(RuleConditionEvaluator.ERR_FIELD_NOT_ALLOWED, ex.getErrorCode());
    }

    @Test
    @DisplayName("求值器单元：语法预检不执行、不依赖上下文")
    void syntaxCheck() {
        RuleConditionEvaluator ev = new RuleConditionEvaluator();
        assertNull(ev.checkSyntax("amount > 10000 AND level == 'VIP'"));
        assertNotNull(ev.checkSyntax("amount >>> 1"));
        assertNotNull(ev.checkSyntax(""));
    }
}
