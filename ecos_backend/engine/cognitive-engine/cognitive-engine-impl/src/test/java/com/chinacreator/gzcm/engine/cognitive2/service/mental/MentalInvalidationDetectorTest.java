package com.chinacreator.gzcm.engine.cognitive2.service.mental;

import com.chinacreator.gzcm.common.cognitive.EvidenceRecordVO;
import com.chinacreator.gzcm.common.cognitive.HypothesisVO;
import com.chinacreator.gzcm.engine.cognitive2.service.CognitiveHypothesisService;
import com.chinacreator.gzcm.engine.cognitive2.service.EvidenceStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TASK-009 验收 — 出现反证时触发重新评估（MentalInvalidationDetector）。
 *
 * 钉死三条规则（包内 evaluate 直接断言 rule 码）：
 * ① refuting 命中支撑证据 → REFUTING_HIT；
 * ② 冲突证据同 metric 且可信度 ≥ 支撑最高 → CONFLICT_EVIDENCE；
 * ③ 同 metric 数值漂移越限 → VALUE_DRIFT。
 * 命中经 {@link CognitiveHypothesisService#invalidate(String, String, boolean)} 单点发布（autoDetected=true）。
 */
class MentalInvalidationDetectorTest {

    private static HypothesisVO hyp(String id, String metric, List<String> evidenceIds) {
        HypothesisVO h = new HypothesisVO();
        h.setId(id);
        h.setMetricRef(metric);
        h.setEvidenceIds(evidenceIds);
        return h;
    }

    private static EvidenceRecordVO evidence(String id, boolean conflict, Double confidence) {
        EvidenceRecordVO e = new EvidenceRecordVO();
        e.setId(id);
        e.setConflict(conflict);
        e.setConfidence(confidence);
        e.setBlob("{}");
        e.setRefutingEvidenceIds("[]");
        return e;
    }

    /** Map 语义存根：fieldString 按 map 取值（缺键 → null）。 */
    private static EvidenceStore store() {
        EvidenceStore store = mock(EvidenceStore.class);
        when(store.fieldString(any(), anyString())).thenAnswer(inv -> {
            Map<String, Object> m = inv.getArgument(0);
            String k = inv.getArgument(1);
            Object v = m == null ? null : m.get(k);
            return v == null ? null : String.valueOf(v);
        });
        when(store.findById(anyString())).thenReturn(Map.of());
        return store;
    }

    @Test
    @DisplayName("规则①：新证据 refuting 命中假设支撑证据 ⇒ REFUTING_HIT")
    void refutingHitRule() {
        MentalInvalidationDetector d = new MentalInvalidationDetector(mock(CognitiveHypothesisService.class), store());
        HypothesisVO h = hyp("hyp-1", "revenue", List.of("evi-support-1"));
        MentalInvalidationDetector.InvalidationHit hit =
                d.evaluate(h, evidence("evi-new", false, 0.5), null, null, List.of("evi-support-1"));
        assertNotNull(hit);
        assertEquals("REFUTING_HIT", hit.rule());
        assertTrue(hit.reason().contains("evi-support-1"), "留痕须含被推翻的支撑证据 id");
    }

    @Test
    @DisplayName("规则②：高可信冲突证据同 metric ⇒ CONFLICT_EVIDENCE")
    void conflictEvidenceRule() {
        EvidenceStore store = store();
        when(store.findById("evi-support-2")).thenReturn(Map.of("confidence", 0.6));
        MentalInvalidationDetector d = new MentalInvalidationDetector(mock(CognitiveHypothesisService.class), store);
        HypothesisVO h = hyp("hyp-2", "revenue", List.of("evi-support-2"));
        MentalInvalidationDetector.InvalidationHit hit =
                d.evaluate(h, evidence("evi-new-2", true, 0.9), "revenue", "90", List.of());
        assertNotNull(hit);
        assertEquals("CONFLICT_EVIDENCE", hit.rule());
    }

    @Test
    @DisplayName("规则③：同 metric 数值漂移越限（>15%）⇒ VALUE_DRIFT")
    void valueDriftRule() {
        EvidenceStore store = store();
        when(store.findById("evi-support-3")).thenReturn(Map.of("confidence", 0.8, "blob", "{\"value\":\"100\"}"));
        // parseJsonObjectText(any()) 同时覆盖支撑证据 blob 解析（null 安全）
        when(store.parseJsonObjectText(any())).thenReturn(Map.of("value", "100"));
        MentalInvalidationDetector d = new MentalInvalidationDetector(mock(CognitiveHypothesisService.class), store);
        HypothesisVO h = hyp("hyp-3", "revenue", List.of("evi-support-3"));
        // confidence 0.5 < 支撑 0.8 ⇒ 规则②不命中；value 130 vs 100 漂移 30% > 15% ⇒ 规则③
        MentalInvalidationDetector.InvalidationHit hit =
                d.evaluate(h, evidence("evi-new-3", true, 0.5), "revenue", "130", List.of());
        assertNotNull(hit);
        assertEquals("VALUE_DRIFT", hit.rule());
    }

    @Test
    @DisplayName("未命中：普通新证据（不冲突/不引用支撑）⇒ null，零误报")
    void noHit() {
        MentalInvalidationDetector d = new MentalInvalidationDetector(mock(CognitiveHypothesisService.class), store());
        HypothesisVO h = hyp("hyp-4", "revenue", List.of("evi-support-4"));
        assertNull(d.evaluate(h, evidence("evi-new-4", false, 0.3), "revenue", "100", List.of()));
    }

    @Test
    @DisplayName("detectAndInvalidate：命中即经 invalidate(id, reason, autoDetected=true) 单点发布")
    void detectDelegatesToSinglePublishPoint() {
        CognitiveHypothesisService svc = mock(CognitiveHypothesisService.class);
        EvidenceStore store = store();
        when(store.parseJsonObjectText(any())).thenReturn(Map.of());
        when(store.parseJsonListText("[\"evi-support-9\"]")).thenReturn(List.of("evi-support-9"));
        when(store.fieldString(any(), anyString())).thenReturn(null);
        HypothesisVO h = hyp("hyp-9", "revenue", List.of("evi-support-9"));
        when(svc.list(isNull(), eq("VALID"))).thenReturn(List.of(h));
        when(svc.invalidate(eq("hyp-9"), anyString(), eq(true))).thenReturn(h);
        EvidenceRecordVO e = evidence("evi-new-9", false, 0.5);
        e.setRefutingEvidenceIds("[\"evi-support-9\"]");

        List<HypothesisVO> out = new MentalInvalidationDetector(svc, store).detectAndInvalidate(e);
        assertEquals(1, out.size());
        // reason 含被推翻的支撑证据 id（规则码在 reason 之外，evaluate 已单测钉死）
        verify(svc).invalidate(eq("hyp-9"), contains("evi-support-9"), eq(true));
    }
}
