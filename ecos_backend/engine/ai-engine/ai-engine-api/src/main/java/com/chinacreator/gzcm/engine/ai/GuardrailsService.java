package com.chinacreator.gzcm.engine.ai;

import java.util.List;
import java.util.Map;

public interface GuardrailsService {

    Map<String, Object> validate(Map<String, Object> req);

    List<Map<String, Object>> listPolicies();

    Map<String, Object> createPolicy(Map<String, Object> policy);

    /** 更新策略（只增不改：id 不存在时由实现抛 ValidationException） */
    Map<String, Object> updatePolicy(String id, Map<String, Object> policy);

    void deletePolicy(String id);
}
