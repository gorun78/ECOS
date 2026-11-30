package com.chinacreator.gzcm.engine.cognitive2.boot;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;

@SpringBootApplication
@ComponentScan(basePackages = {
    "com.chinacreator.gzcm.engine.cognitive2",
    // E83（2026-11-29 CLI 演练实测）：cognitive-engine-impl 有 4 处构造注入
    // runtime-access 的 ServiceEndpointResolver（EngineCapabilityRegistryImpl / EntityLinker /
    // DataEngineForecastRunSnapshotReader / ForecastRunComputeService）。此前本 boot 只扫
    // engine.cognitive2 包，runtime 底座一律未装配 ⇒ 启动即
    // "No qualifying bean of type ServiceEndpointResolver" ⇒ APPLICATION FAILED TO START。
    // 其余 4 个 engine boot（ai / data / kb / ontology）均扫 com.chinacreator.gzcm.runtime，
    // 本处补齐同款，与其他 boot 对齐（不是新增特例）。
    "com.chinacreator.gzcm.runtime",
    // E83 第二环（2026-11-29 CLI 演练实测）：只补 pom 依赖不够，组件扫描面必须覆盖实现类所在包。
    // 全仓唯一 ISysConfigService 实现是 com.chinacreator.gzcm.sysman.config.service.impl.SysConfigService
    // （@Service），gateway 已扫 com.chinacreator.gzcm.sysman，本 boot 对齐同一扫描面。
    "com.chinacreator.gzcm.sysman"
})
// E83 第三环（2026-11-29 CLI 演练实测）：runtime/llm-gateway 的 LlmUsageMeter / AgentMetricsImpl
// 构造注入 AgentCallLogRepository（@Mapper 接口，XML 在 runtime/llm-gateway/src/main/resources/mapper/）。
// gateway 在 GatewayApplication 显式 @MapperScan 该包（注释「否则 AgentMetricsImpl 构造注入失败即启动失败」），
// 本 boot 此前完全没有 @MapperScan ⇒ 该 mapper 不成 bean。与 gateway 同款只扫这一个包，不扩大面。
@MapperScan("com.chinacreator.gzcm.runtime.llm.repository")
public class CognitiveEngine2Application {
    public static void main(String[] args) {
        SpringApplication.run(CognitiveEngine2Application.class, args);
    }
}
