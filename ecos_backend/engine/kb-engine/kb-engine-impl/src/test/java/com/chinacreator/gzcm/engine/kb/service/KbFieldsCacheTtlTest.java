package com.chinacreator.gzcm.engine.kb.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #21 回归门禁（2026-11-28）：{@code KbEntityInstanceExtractionService.fieldsCache} 必须有 TTL。
 *
 * <p><b>缺陷背景</b>：原为裸 {@code LinkedHashMap}，条目永不过期——采集重跑或映射
 * 修正后，同进程内抽取仍读旧字段快照，必须重启 gateway 才生效（演练两次实测复现）。</p>
 *
 * <p>本测试<b>不经 Spring</b>，直接用反射锁定两条语义：</p>
 * <ol>
 *   <li>缓存条目携带写入时刻，未过期时 {@code expired(now)} 为 false、超 TTL 后为 true；</li>
 *   <li>TTL 常量存在且 &gt; 0（防止有人把它改回 0/负数导致缓存永久过期或永久有效）。</li>
 * </ol>
 * <p>不覆盖网络回源路径（那部分由既有抽取集成用例覆盖），只锁缓存过期判据本体。</p>
 */
@DisplayName("#21：kb 字段缓存 TTL 过期判据")
class KbFieldsCacheTtlTest {

    private Class<?> cachedFieldsClass() throws Exception {
        // 私有嵌套 record CachedFields(List<Map<String,Object>> fields, long cachedAt)
        for (Class<?> inner : KbEntityInstanceExtractionService.class.getDeclaredClasses()) {
            if ("CachedFields".equals(inner.getSimpleName())) {
                return inner;
            }
        }
        throw new AssertionError("未找到 CachedFields 内部类型（#21 修复载体被改名/移除？）");
    }

    @Test
    @DisplayName("TTL 常量存在且为正")
    void ttlConstantIsPositive() throws Exception {
        Field f = KbEntityInstanceExtractionService.class.getDeclaredField("FIELDS_CACHE_TTL_MS");
        f.setAccessible(true);
        long ttl = f.getLong(null);
        assertTrue(ttl > 0, "FIELDS_CACHE_TTL_MS 必须 > 0，否则缓存语义退化（#21 复发）");
        assertEquals(5 * 60 * 1000L, ttl, "TTL 期望 5 分钟；改动请同步本条与演练记录 §十四");
    }

    @Test
    @DisplayName("未过期条目 expired=false；超 TTL 后 expired=true")
    void expiredJudgementFlipsAfterTtl() throws Exception {
        Class<?> type = cachedFieldsClass();
        Constructor<?> ctor = type.getDeclaredConstructor(List.class, long.class);
        ctor.setAccessible(true);
        Method expired = type.getDeclaredMethod("expired", long.class);
        expired.setAccessible(true);

        long now = System.currentTimeMillis();
        Object fresh = ctor.newInstance(List.<Map<String, Object>>of(), now);
        Object stale = ctor.newInstance(List.<Map<String, Object>>of(),
                now - KbEntityInstanceExtractionService.FIELDS_CACHE_TTL_MS - 1);

        assertFalse((Boolean) expired.invoke(fresh, now), "刚写入的条目不应被视为过期");
        assertTrue((Boolean) expired.invoke(stale, now), "超过 TTL 的条目必须视为过期（#21 本体）");
    }
}
