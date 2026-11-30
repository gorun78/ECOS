package com.chinacreator.gzcm.engine.kb.service;

import com.chinacreator.gzcm.common.security.caller.CallerCredentialSource;
import com.chinacreator.gzcm.engine.kb.KnowledgeSettingsService;
import com.chinacreator.gzcm.sysman.config.service.ISysConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

/**
 * 知识库配置读写，经 sysman 配置门面 {@link ISysConfigService}；门面缺席（独立微服务 dccheng
 * 的 classpath 只含 sysman-api 契约）时**只读回退到 sysman REST**
 * {@code GET /api/v1/system/config?group=knowledge}（透传调用方凭证，不伪造主语）。
 *
 * <p><b>为什么用 {@link ObjectProvider} 而非强注入</b>：本类随 kb-engine-impl 被独立微服务
 * dccheng（:18086）装配，而该服务的 classpath 只有 {@code sysman-api} 契约、没有
 * `SysConfigService` 实现（实现只在 sysman 模块内）。强注入会让 dccheng 在
 * context refresh 阶段因 {@code No qualifying bean of type 'ISysConfigService'} 启动失败。</p>
 *
 * <p><b>2026-11-30 正式演练修（E-K4b）</b>：修复前门面缺席一律返回 null ⇒
 * `extract.allow_direct_upload` 在 dccheng 恒为 false ⇒ 前端 dev 直连 :18086 的上传门禁
 * 永远关闭（配置界面显示 true 也无用）。两处根因：①本方法曾只认驼峰 configKey/configValue，
 * 而 DAO/REST 返回下划线列；②门面缺席时没有任何读路径。现：键两形态都认；缺席走 REST 只读。</p>
 *
 * <p><b>写语义不变（fail-closed，禁伪造）</b>：门面缺席时写操作抛 {@link IllegalStateException}
 * ——配置写不进去必须让调用方看见，不能静默成功。</p>
 */
@Service
public class KnowledgeSettingsServiceImpl implements KnowledgeSettingsService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSettingsServiceImpl.class);

    private static final String UNAVAILABLE_MSG =
            "知识库配置门面不可用：ISysConfigService 未在本服务装配（dccheng 仅含 sysman-api 契约）；"
                    + "配置写操作必须经 sysman 处理，禁止静默丢弃";

    /** 门面缺席时的只读回退基址（sysman 宿主；dev 默认 :8080 经 gateway 路由到 sysman）。 */
    @Value("${ecos.kb.settings.sysman-base:http://127.0.0.1:8080}")
    private String sysmanBase;

    private final ObjectProvider<ISysConfigService> sysConfigProvider;

    /** 只读回退用；由 Spring 注入（gateway/dccheng 均已装配 RestTemplate）。 */
    private final ObjectProvider<RestTemplate> restTemplateProvider;

    public KnowledgeSettingsServiceImpl(ObjectProvider<ISysConfigService> sysConfigProvider,
                                        ObjectProvider<RestTemplate> restTemplateProvider) {
        this.sysConfigProvider = sysConfigProvider;
        this.restTemplateProvider = restTemplateProvider;
    }

    /** 取门面；缺席返回 null（读路径据此降级，写路径抛异常）。 */
    private ISysConfigService facadeOrNull() {
        return sysConfigProvider.getIfAvailable();
    }

    /** 下划线/驼峰双形态取值（DAO 与 REST 返回的都是下划线列）。 */
    private static Object col(Map<String, Object> row, String snake, String camel) {
        Object v = row.get(snake);
        return v != null ? v : row.get(camel);
    }

    @Override
    public List<Map<String, Object>> getAllSettings() {
        ISysConfigService facade = facadeOrNull();
        if (facade != null) {
            return facade.listByGroup("knowledge");
        }
        List<Map<String, Object>> rest = restListByGroup();
        if (rest == null) {
            log.warn("知识库配置门面与 REST 回退均不可用，返回空设置列表（fail-closed）");
            return List.of();
        }
        return rest;
    }

    /**
     * 门面缺席时的只读回退：GET {sysmanBase}/api/v1/system/config?group=knowledge。
     * 任何异常返回 null（调用方按「未配置」fail-closed，不伪造默认值）。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> restListByGroup() {
        RestTemplate rt = restTemplateProvider.getIfAvailable();
        if (rt == null) {
            return null;
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            CallerCredentialSource.Carrier carrier = CallerCredentialSource.current();
            if (carrier.present() && carrier.authorization() != null && !carrier.authorization().isBlank()) {
                headers.set(HttpHeaders.AUTHORIZATION, carrier.authorization());
            }
            String url = sysmanBase + "/api/v1/system/config?group=knowledge";
            ResponseEntity<Map> resp = rt.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
            Map<?, ?> body = resp.getBody();
            if (body == null) {
                return null;
            }
            Object data = body.get("data");
            if (data instanceof Map<?, ?> dm && dm.get("data") instanceof List<?> rows) {
                return (List<Map<String, Object>>) rows;
            }
            if (data instanceof List<?> rows) {
                return (List<Map<String, Object>>) rows;
            }
            log.warn("sysman 配置回退响应结构异常：{}", String.valueOf(body).length() > 200
                    ? String.valueOf(body).substring(0, 200) : String.valueOf(body));
            return null;
        } catch (Exception e) {
            log.warn("sysman 配置回退读取失败（按未配置 fail-closed）：{}", e.getMessage());
            return null;
        }
    }

    @Override
    public int batchUpdate(List<Map<String, String>> updates) {
        ISysConfigService facade = facadeOrNull();
        if (facade == null) {
            throw new IllegalStateException(UNAVAILABLE_MSG);
        }
        return facade.updateBatch(updates);
    }

    @Override
    public String getSetting(String key) {
        List<Map<String, Object>> settings;
        ISysConfigService facade = facadeOrNull();
        if (facade != null) {
            settings = facade.listByGroup("knowledge");
        } else {
            settings = restListByGroup();
            if (settings == null) {
                log.debug("知识库配置门面不可用且 REST 回退失败，配置项 {} 按未配置处理（fail-closed）", key);
                return null;
            }
        }
        for (Map<String, Object> s : settings) {
            // 2026-11-30 正式演练修：DAO 为 SELECT * FROM sys_config，列名是下划线
            // （config_key/config_value）；此处曾只认驼峰 configKey/configValue ⇒ 恒 null
            // ⇒ getSetting 永远 fail-closed（/settings 列表看得到 true、upload 门禁却恒 false）。
            // 两种形态都认，下划线优先。
            Object k = col(s, "config_key", "configKey");
            if (k != null && key.equals(String.valueOf(k))) {
                Object val = col(s, "config_value", "configValue");
                return val != null ? val.toString() : null;
            }
        }
        return null;
    }

    @Override
    public void upsertSetting(String key, String value, String group, String type, String description) {
        ISysConfigService facade = facadeOrNull();
        if (facade == null) {
            throw new IllegalStateException(UNAVAILABLE_MSG);
        }
        facade.upsertValue(key, value, group, type, description);
    }
}