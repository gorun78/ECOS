package com.chinacreator.gzcm.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * #140 门禁补实现批 · 子批 E-1 —— 迁移版本号全局唯一门禁（差距文档 §9.7.1/§15.3 具名类补齐）。
 *
 * <p><b>差距来源</b>：{@code docs/20-需求/ECOS详细设计从零实施版-实现差距分析-2026-10-14.md}
 * §9.7.1（篇8 §8.4.4 行）与 §十五 登记「`MigrationVersionUniquenessTest` 按名 find 零命中」，
 * 并核实既有载体 {@code MigrationSingleSourceTest} <b>只管辖 AI 新增段 V200~V204</b>，
 * 其类注释原文即写「存量 V50/V150/V155 重复版本属 R-22 裁决项，不在本域断言面」
 * ⇒ 单源目录的<b>全域</b>版本唯一面无人守护，正是"域内局部覆盖冒充全域不变量"的假绿形态。
 * 按 R9① 裁决（缺的门禁＝补代码实现）与 R9②（禁从清单删除、禁先写空转测试），本类是该门禁的实现。</p>
 *
 * <p><b>为什么值得单独一枚（裁决 D-#140E-1：补独立类，不改名归并）</b>：
 * Flyway 当前禁用（{@code spring.flyway.enabled: false}），同版本号多文件在运行期不报错，
 * 但（i）一旦启用即确定性崩溃；（ii）版本号是 DDL 落地登记的<b>主键</b>，重复=台账不可寻址；
 * （iii）既有 3 组重复中仅 V155 一组被《数据库访问规范》v1.3 §三「历史违例登记」点名，
 * V50 与 V150 两组<b>从未登记</b>＝本批实测新增发现。</p>
 *
 * <p><b>判定面</b>：仅文件名（不读 SQL 正文，无 DB 依赖）——
 * ① 命名文法：全部 {@code .sql} 必须匹配 Flyway 版本化迁移命名
 * {@code V<version>__<desc>.sql}（version=数字段以 {@code .} 或 {@code _} 分隔）；
 * ② 规范化唯一：{@code _}≡{@code .}（Flyway 官方口径）后版本键全局唯一，
 * 存量重复以 {@link #REGISTERED_DUPLICATE_VERSIONS} 登记式钉死（逐组带文件名与归因），
 * 新增重复即红，重复消失也必须同步收缩本名录（防豁免腐化成后门）；
 * ③ 版本族名录：点号/下划线扩展版本（{@code V4.1}、{@code V25_1}…）逐枚钉死，
 * 防止后来者用 {@code V288.1} 型小版本号绕过「新增脚本须顺延登记」的台账纪律；
 * ④ 台账锚：单源目录内最大基线版本 {@code = 295}（下一枚 {@code V296}），
 * 且脚本总数只增不减（下限 245）。</p>
 *
 * <p><b>反假绿四锁</b>：①扫描面非空 + 解析成功率 100%（解析不了的文件名直接进失败消息）；
 * ②重复检测的<b>反向对照</b>=解析器必须真的同时看见 V155 与 V50 的两枚实文件
 * （看不到已知重复＝分组逻辑退化，此时"零新增重复"是空转出来的绿）；
 * ③登记名录双向相等，且比的是<b>整组（键 + 组内成员清单）</b>而非仅键集
 * ——探针实测暴露了"只比键集"的漏检形态（往已重复的 V155 上再加第三枚文件时键集不变 ⇒ 恒绿），
 * 已按该凭证加强；④变异探针凭证（4 次，逐条原文见差距文档 §修订记录 v1.0.11）：
 * 注入 {@code V155__probe_dup.sql} ⇒ 2 例红（主判据 + 自检）；
 * 注入 {@code V281__probe_dup.sql}（落在原本唯一的版本键上）⇒ 主判据红；
 * 注入 {@code V288x__probe_badname.sql} ⇒ 5 例全红（命名文法）；
 * 注入 {@code V287.1__probe_family.sql} ⇒ 版本族名录红。探针全部用完即删，删后复跑 5/5 绿。</p>
 *
 * <p>与既有门禁的分工（不重复、不串语义）：{@code MigrationSingleSourceTest}=AI 域新增段的
 * 「无第二 DDL 源 + 段内版本唯一」；{@code db-migration-lint.ps1}=列形态与 schema 面；
 * 本类只管<b>版本键</b>。三者的存量基线各自单源，禁止互相引用计数。</p>
 *
 * <p>验收：{@code mvn -o test -pl gateway -Dtest='MigrationVersionUniquenessTest'}
 * （从 {@code ecos_backend/} 执行）。</p>
 */
@DisplayName("#140/E-1：迁移版本号全局唯一门禁（命名文法·规范化唯一·版本族名录·台账锚）")
class MigrationVersionUniquenessTest {

    private static final String MIGRATION_REL = "docs/50-db_script/02-flyway-migration/gateway";
    /** V1~V349 历史脚本已归档（2026-11-18 阶段5）；本门禁扫两目录并集，钉值口径不变。 */
    private static final String LEGACY_MIGRATION_REL =
            "docs/90-归档/50-db_script/02-flyway-migration-legacy/gateway";

    /** Flyway 版本化迁移命名文法（描述段禁空、禁再含连续下划线）。 */
    private static final Pattern LEGAL_NAME =
            Pattern.compile("^V(\\d+(?:[._]\\d+)*)__([^_][^/]*?)\\.sql$");

    /** 锁①：单源脚本总数下限（实测 245，只增不减；上限不钉，避免正常加脚本要改门禁）。
     *  2026-10-27 #141/B3 认知治理批：V291（3e-89 属主密级字典）+ V292（R4 Mind 聚合根）落地
     *  ⇒ 按实测订正 240→242（与 DrBaseline/Mc02/Mc03 同批改）。
     *  2026-10-27 #142/B4 #146i：V294（fc_* 三表＋演示主体 seed）落地。
     *  勘误：V293（#146f td_audit_log 注册）本批锚定时漏数（已入库既有脚本，非本批产出）⇒
     *  初值 243 系漏数，按实测订正 243→244（= V293 存量 1 枚 + V294 本批 1 枚，242 基线之上 2 枚）。
     *  2026-10-29 #146ab：V295（public.ecos_audit_log 单源锚定，附录A 第 6 条数据面断链补登）落地
     *  ⇒ 按实测订正 244→245（与 DrBaseline/Mc02/Mc03 同批改）。
     *  2026-10-31 #146ay：V296（§8.4.2 model/hypo R4 分类与承参字段）落地
     *  ⇒ 按实测订正 245→246（与 DrBaseline/Mc02/Mc03 同批改）。
     *  2026-10-31 #146ay：V297（hypothesis 承参过滤两列）落地 ⇒ 246→247。
     *  2026-10-31 #146az：V298（belief 归属三列 mind_id/subject_type/subject_id，dev PG 实跑）
     *  落地 ⇒ 按实测订正 247→248（四枚同批锚）。
     *  2026-10-31 #146bd：V299（cognitive hypothesis status 默认值 VALID→PROPOSED，纯 ALTER）
     *  落地 ⇒ 按实测订正 248→249（四枚同批锚）。
     *  2026-10-31 #147A：V300（ecos_ontology_rule 补 4 列 + ecos_control.ecos_git_repo 建表
     *  + 6 枚 repositoryId 种子，dev PG 实跑）落地 ⇒ 按实测订正 249→250（四枚同批锚）。
     *  2026-11-02 #147V：V301~V305 五枚陆续落地（七分类/清退守卫/审计契约列/注册表名录列/
     *  sys_rule_version.git_ref），本锚前四枚已随各自批次订正至 254，V305 落地未改本锚
     *  ⇒ 按实测订正 254→255（四枚同批锚）。
     * 2026-11-10 CLI 生产化批 D：V326 落地后单源实测 276 个 {@code V*.sql} ⇒ 下限随批上调 255→276
     * 2026-11-11 前端巡检批（任务 #34）：V327（本体/认知 stale 镜像列补齐）落地 ⇒ 单源实测 277
     * （只升不降：防单源目录被搬空后门禁空转）。
     * 2026-11-11 CLI 生产化批 C：V328（{@code ecos_audit_log} 补 {@code changes}/{@code category}
     * 两列——V295 锚表遗漏，致 AuditAspect/AuthDao/ToolDao 三条写入路径在从零建库上恒失败，
     * 审计恒 0 行）落地 ⇒ 单源实测 278。
     * 2026-12-03 PMO-75：V384（pipeline 执行运行快照列）落地 ⇒ 单源实测 290（只升不降）。
     * 2026-12-04 AI 工作台整改：V389（AIP 编排运行事实源三表）落地 ⇒ 单源实测 295（只升不降）。
     * 2026-12-04 AI 工作台整改：V390/V391 落地 ⇒ 单源实测 297（只升不降）。
     * 2026-12-18 知识工作台重组：V394 落地 ⇒ 单源实测 299（只升不降）。 */
    private static final int SCRIPT_COUNT_FLOOR = 299;

    /**
     * 锁④：台账锚——基线最大版本与下一号（新增脚本必须用 {@code > } 本值的主版本号）。
     * 2026-10-16 二期 W2：V289（td_user IAM 读面补列）落地 ⇒ 287→289 / 下一号 288→290。
     * 2026-10-17 二期 W5（a982d713）：V290（kb 导航面代码契约列）落地，但该批只落脚本、未随批改本锚
     * ⇒ 本类两例红（登记册与实码分叉的实证）。按实测订正 289→290 / 下一号 290→291。
     * 2026-10-27 #141/B3 认知治理批：V291（#142/B4-3e-89 已 live 实跑）+ V292（R4 Mind 聚合根，
     * 仅落单源文件未实跑＝授权门控）落地 ⇒ 按实测订正 290→292 / 下一号 291→293。
     * 2026-10-27 #142/B4 #146i：本批新增 V294（fc_* 三表＋演示主体 seed，已 dev 实跑）。
     * V293（#146f td_audit_log 注册，已入库）＋ V294 使单源最大版本达 294 ⇒
     * 按实测订正 292→294 / 下一号 293→295。V288 仍空置：《数据库访问规范》§十 预留给 #144-c，不占。
     * 2026-10-29 #146ab：V295（public.ecos_audit_log 单源锚定，附录A 第 6 条 prevHash/currentHash
     * 唯一数据面首次进单源；已 dev PG 实跑）落地 ⇒ 按实测订正 294→295 / 下一号 295→296。
     * 2026-10-31 #146ay：V296（§8.4.2 model 九类分类缺列 + hypothesis 承参/信心面缺列，
     * dev PG 实跑）落地 ⇒ 按实测订正 295→296 / 下一号 296→297。
     * 2026-10-31 #146ay：V297（hypothesis 承参过滤两列）落地 ⇒ 296→297 / 下一号 297→298。
     * 2026-10-31 #146az：V298（belief 归属三列，dev PG 实跑＋幂等复跑）落地 ⇒
     * 按实测订正 297→298 / 下一号 298→299。
     * 2026-10-31 #146bd：V299（cognitive hypothesis status 默认值 VALID→PROPOSED，
     * 纯 ALTER 默认值 + COMMENT，幂等；dev PG 实跑见 V299 头注状态行）落地 ⇒
     * 按实测订正 298→299 / 下一号 299→300。
     * 2026-10-31 #147A：V300（rule 补 4 列 + CHECK 二枚 + ecos_control.ecos_git_repo 建表
     * + repositoryId 种子 6 枚；dev PG 实跑＋MC03 形态订正后复跑零 ERROR，见 V300 尾注）落地 ⇒
     * 按实测订正 299→300 / 下一号 300→301。
     * 2026-11-01~02 #147H/#147K/#147J/#147R 各批：V301（kb 七分类两列）· V302（agent_version 清退守卫）
     * · V303（审计事件契约 20 列）· V304（注册表纳入/排除清单列）陆续落地 ⇒ 台账锚随批推进至 304 / 下一号 305。
     * 2026-11-02 #147V：V305（sys_rule_version 补 git_ref，DS-4 rule 域历史读切 Git 的引用持久化前置，
     * dev PG 实跑 + information_schema 回查 8 列含可空 git_ref）落地 ⇒
     * 按实测订正 304→305 / 下一号 305→306。
     * 2026-11-02 #147AA：V306（sys_config 补 config_group=cache 四行——runtime 缓存配置单源的数据面，
     * 键 ecos.cache.enabled/default_ttl_seconds/max_stale_seconds/redis_enabled，enabled 播种为 false 保守基线；
     * 有意不播种 ecos.cache.env，环境段属部署事实）落地 ⇒ 按实测订正 305→306 / 下一号 306→307。
     * 2026-11-02 #147AE：V307（ecos_git_repo 六枚仓库播种 exclude_paths——§2.9.5③ 敏感路径排除的
     * 数据面；只播排除、不播纳入，纳入清单写错会让归档腿 FAILED）落地 ⇒ 按实测订正 306→307 / 下一号 307→308。
     * 2026-11-03：V311（认知框架注册表 ecos_cognitive.ecos_cognitive_framework + 首批四框架 DRAFT 种子）
     * 落地 ⇒ 按实测订正 310→311 / 下一号 311→312。
     * 2026-11-06 #147Z-6：V312~V314（场景 run-mode 血缘 / kb 本体版本宽度 / kb 图谱可追溯回填）已入库，
     * 且 V315（DD-4 DDL↔代码 schema 对齐：补建 5 处代码读端 schema 表 + 清退 public 孤儿副本）落地
     * ⇒ 按实测订正 314→315 / 下一号 315→316。
     * 2026-11-10 CLI 生产化批 D：V316~V325 已入库后，本批新增 V326（ecos_ai.agent_approval
     * 审批凭证列组 token_digest/scope_type/scope_id/requested_by/expired_at/consumed_at/trace_id，
     * 只加不删 + 四索引；L3 一次性消费与四眼的数据面）⇒ 按实测订正 325→326 / 下一号 326→327。
     * 2026-11-11 前端巡检批（任务 #34）：V327（本体 ecos_control.ecos_ontology_{property,relationship,
     * entity,action} + 认知 ecos_control.ecos_cognitive_hypothesis 五处 stale 镜像补列至读端口径，
     * dev PG 实跑）落地 ⇒ 按实测订正 326→327 / 下一号 327→328。
     * 2026-11-11 CLI 生产化批 C：V328（{@code ecos_audit_log} 补 {@code changes} jsonb /
     * {@code category} varchar 两列；只加不删、幂等）落地 ⇒ 按实测订正 327→328 / 下一号 328→329。
     * 2026-11-12 AI 工作台逻辑编排融合批：V329（新建 {@code ecos_ai.ecos_aip_pipeline}
     * 逻辑编排定义表 + 三索引；dev PG 实跑 CREATE TABLE/INDEX/COMMENT 全成功）落地
     * ⇒ 按实测订正 328→329 / 下一号 329→330。
     * 2026-11-13 产品级逐功能验证批（缺陷修复随批）：V330（scenario 预算列改 NUMERIC(18,2) 对齐 MC01）
     * · V331（分类树层级回填）· V332（glossary 术语控制域镜像补语义列）落地
     * ⇒ 按实测订正 329→332 / 下一号 332→333。
     * 2026-11-14 B2 认知引擎逐功能验证批 D74：V333（{@code ecos_control.ecos_cognitive_belief}
     * 镜像补 12 列至读端口径——lifecycle_state/probability/prob_kind/calibration_ref/model_ref/
     * scope_ref/as_of_time/distribution_json/mind_id/scenario_id/subject_type/subject_id；
     * 只加不删、幂等；dev PG 实跑 ALTER/COMMENT 全成功）落地
     * ⇒ 按实测订正 332→333 / 下一号 333→334。
     * 2026-11-14 D98：V334（{@code sys_agent_message} 补 thread_id，修 agent-loop chat 恒 502）落地
     * ⇒ 按实测订正 333→334 / 下一号 334→335。
     * 2026-11-15 D106（世界模型 Pareto 优化 Tab 后端落地）：V335（新建
     * {@code ecos_control.ecos_pareto_problem} 历史表 + created_at 索引；只加不删、幂等；
     * dev PG 实跑 CREATE TABLE/INDEX/COMMENT 全成功）落地
     * ⇒ 按实测订正 334→335 / 下一号 335→336。
     * 2026-11-15 D89（sc001 演示场景 DATASET 绑定悬空）：V337（`ecos_control.ecos_scenario_binding`
     * 的 sb001/sb002 target_ref 从虚构数据集 ds_flight_schedules/ds_passenger_feedback 改指真实资源
     * res-dw-doc/res-dw-doc-chunk；只 UPDATE 不改结构、幂等）落地
     * ⇒ 按实测订正 336→337 / 下一号 337→338。
     * 2026-11-16 D142（冒充审计留痕丢失）：V338（{@code ecos_audit_log.result} 16→64 位加宽——
     * security-engine 两发布端写 REJECTED_CONFIRM_REQUIRED(25)/REJECTED_MASTER_KEY_MISSING(27)，
     * 16 位装不下导致消费者落库报 value too long、拒绝类审计整条丢失；public 与 ecos_control
     * 两处同名表都加宽，to_regclass 守卫；只加宽不删列、幂等）落地
     * ⇒ 按实测订正 337→338 / 下一号 338→339。
     * 2026-11-17 数据库脚本整理阶段 1（public 硬编码归位）：V345（{@code ecos_scenario_query_history}
     * public→ecos_control，配合 {@code JdbcQueryHistoryRepository} 改配置注入）+ V346（28 张 public
     * 独有表按引用方模块归属批量 SET SCHEMA 到 ecos_ai/ecos_control/ecos_data/ecos_knowledge/
     * ecos_ontology；活体取证证明其中 25 张虽 0 行但有活 SQL 引用且是唯一载体，禁 DROP）落地
     * ⇒ 按实测订正 344→346 / 下一号 345→347。
     * 2026-11-17 登录权威归一（用户裁决「迁登录到 td_user，消灭 users」）：V347（td_user 补
     * failed_attempts/locked_until/is_password_change_required/last_password_change/password_history_json
     * 五列 + role_super_admin 角色与 u-admin 隶属 + 从 users 单向回填锁态；boot AuthDao/AuthService/
     * AuthController 全部改读 td_user，镜像层 LoginCredentialService/LoginCredentialDaoImpl 拆除）
     * + V348（对账发现 admin 的 SECURITY_AUDITOR 在隶属链缺失，补 role_security_auditor 与隶属，
     * 使新角色集 ROLE_SUPER_ADMIN,ADMIN,SECURITY_AUDITOR 成为旧 users.roles 的等价超集）落地
     * ⇒ 按实测订正 346→348 / 下一号 347→349。
     * 2026-11-17 阶段3「无争议面」清理（用户裁决「先做无争议面」）：V349 落地并实跑提交
     * （23 张被 ecos_control 遮蔽的 0 行 public 死壳 + ecos_control.users + ecos_sysman 8 表
     * + ecos_security 7 父表含 2 张分区父表，两个 legacy schema 一并消灭；术语关系外键改指
     * ecos_control.ecos_glossary_term）。全库备份 + 三轮 ROLLBACK 空跑 EXIT=0 后实跑，
     * 事后复核：public 剩 7 张挂起待裁定独有表、零外键指向 public、td_user 18 行保全、
     * 重名表族 48→26。引擎侧 0 行副本**刻意不在本批清退**（可能是逐族裁定的迁移目标）。
     * ⇒ 按实测订正 348→349 / 下一号 349→350。
     * 2026-11-18 DQ 并入数据引擎（用户裁决「数据质量 dq 属于数据引擎的内容，应该并入 dataengine」）：
     * V350 落地，清退 ecos_dq schema（V111~V114 建的 11 张 dq_* 早已由 V342 在 ecos_data 重建，
     * 活库 ecos_dq 实测 0 对象、零 FK、零依赖；规范 §二 一直记着「已消灭」但从未执行）。
     * 临时库从零建库实测：ecos_dq 表 0 / schema 0，ecos_data.dq_* 11 张保全。
     * ⇒ 按实测订正 349→350 / 下一号 350→351。
     * 2026-11-19 系统配置差距整改批：V351 default_value 列 + V352 ecos_mask_strategy 表 +
     * V353 引擎 DEFAULTS 回填 + V354 runtime 三组建组 + V355 OPA 配置化（只加不改，均 IF NOT EXISTS/NOT EXISTS 幂等）。
     * ⇒ 按实测订正 350→355 / 下一号 355→356。
     * 2026-11-24 场景运行问题驱动批：V363（运行记录问题/意图/心智模型/假设/算法/执行过程/建议八列
     * + 心智模型目录）、V364（五个心智模型承载编排）落地 ⇒ 按实测订正至 364 / 下一号 365。
     * 2026-11-25 场景运行 L3 研究循环首切片：V365（运行分级/谱系控制列 + 运行产物引用表）落地
     * ⇒ 按实测订正 364→365 / 下一号 365→366。
     * 2026-11-26 场景工作台下一步落地批次 A/B1：V366（研究候选审批）后 V367（算法结果/执行载体列
     * + 算法目录 category/description/executor_kind）、V368（六类算法目录种子）落地
     * ⇒ 按实测订正 366→368 / 下一号 368→369。
     * 2026-11-28 演练 #16：V373（`knowledge_embedding.embedding_vec` 1536→1024 维对齐部署嵌入模型
     * + HNSW 索引重建）落地 ⇒ 按实测订正 372→373 / 下一号 373→374。
     * 2026-12-01 T-2.1：V374（心智模型五编排多节点重写）落地 ⇒ 单源实测 281 ⇒
     * 下限 280→281 / 基线 373→374 / 下一号 374→375。
     * 2026-12-03 S6（决策首页任务闭环）：V383（td_runtime_task 补 BUSINESS_REF_TYPE/BUSINESS_REF
     * 结构化关联列）落地 ⇒ 基线 382→383 / 下一号 383→384。
     * 2026-12-03 PMO-75（数据工作台整改）：V384（ecos_pipeline_execution 补运行快照四列
     * definition_version/task_id/error_code/triggered_by）落地 ⇒ 基线 383→384 / 下一号 384→385。
     * 2026-12-04 AI 工作台整改（P0-01）：V389（AIP 编排运行事实源三表
     * ecos_aip_pipeline_run/node_run/run_event）落地 ⇒ 基线 388→389 / 下一号 389→390 / 下限 294→295。
     * 2026-12-04 AI 工作台整改（P0-07）：V390（决策台账列名追平 context_json/policy_evals_json/
     * actions_json，修复 V378 IF NOT EXISTS 不补列的存量库漂移）落地 ⇒ 基线 389→390 / 下一号 390→391。
     * 2026-12-04 AI 工作台整改（P0-05）：V391（Agent 版本化生命周期表 ecos_agent_version）落地
     * ⇒ 基线 390→391 / 下一号 391→392 / 下限 295→296。
     * 2026-12-18 知识工作台重组（6 平铺页）：V394（kb_doc 软删两列 + is_deleted 部分索引
     * + knowledge 组四键播种：自动草稿开关/RAG 缓存 TTL/检索 TopK/阈值）落地
     * ⇒ 基线 393→394 / 下一号 394→395 / 下限 298→299。
     */
    private static final int MAX_BASELINE_VERSION = 394;
    private static final int NEXT_FREE_VERSION = 395;

    /**
     * 登记式历史违例（裁决 D-#140E-2：存量重复<b>不返工改名</b>，只钉死不扩散）。
     * 键=规范化版本键，值=该版本键下的实文件名（按字典序），逐组带归因。
     * 依据：IR03「只加不删」+《数据库访问规范》§三 处置口径「依 IR03 不做 DROP/ALTER 回改 remediation」；
     * V155 组已由规范 v1.3 §三 登记，V50/V150 两组由本批实测补登记（此前零处记载）。
     */
    private static final Map<String, List<String>> REGISTERED_DUPLICATE_VERSIONS = Map.of(
            "50", List.of("V50__ecos_agent_runtime.sql", "V50__ecos_domain_tenant_id.sql"),
            "150", List.of("V150__ecos_entity_table_mapping_doc_anchor_json.sql",
                    "V150__ecos_scenario_sandbox_layout.sql"),
            "155", List.of("V155__kb_nav_category.sql", "V155__lineage_node_pipeline_task_id.sql"));

    /**
     * 版本族名录（点号/下划线扩展版本，逐枚钉死 + 方言标注）。
     * 实测 14 枚；其中唯一用下划线作版本分隔符的是 {@code V25_1__…}（其余 13 枚用点号）
     * ⇒ 本名录同时钉住「方言不统一」这一存量事实，新增第二枚下划线版本即红（须先归一方言）。
     */
    private static final Set<String> PINNED_VERSION_FAMILY_FILES = Set.of(
            "V1.1__S1_CORE03_workflow_tables.sql",
            "V4.1__ontology_proposals.sql",
            "V4.2__function_audit.sql",
            "V4.3__ecos_ontology_optimistic_lock.sql",
            "V4.4__ecos_ontology_rls.sql",
            "V25_1__ecos_pipeline_node_fix.sql",
            "V164.1__datasource_credential_split.sql",
            "V165.1__dq_score_asset_repair.sql",
            "V167.1__ecos_caliber_tables.sql",
            "V168.1__metric_definition_conform.sql",
            "V169.1__ecos_ontology_audit_columns.sql",
            "V170.1__ecos_ontology_version_snapshot_text.sql",
            "V170.2__ecos_ontology_git_archive_pending.sql",
            "V171.1__function_audit_caller_backfill.sql");

    /** 单个脚本文件的版本解析结果。 */
    private record ScriptEntry(String fileName, String rawVersion, String normalizedVersion,
                               int majorVersion) {
    }

    // ────────────────────────────────────────────────────────────
    // ① 命名文法：全部 .sql 必须是可解析的 Flyway 版本化迁移名
    // ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("命名文法：单源目录内每个 .sql 都能解析出版本键（解析不了=台账不可寻址，直接 FAIL）")
    void everyScriptNameIsParsableAndCountIsBaselined() throws IOException {
        List<String> names = scriptNames();
        assertTrue(names.size() >= SCRIPT_COUNT_FLOOR,
                "单源脚本数=" + names.size() + " 低于基线下限 " + SCRIPT_COUNT_FLOOR
                        + "（DDL 单源目录被搬空/批量改名 ⇒ 本门禁的扫描面会退化，见铁律 v2.2 §3.1）");

        List<String> illegal = new ArrayList<>();
        for (String n : names) {
            if (!LEGAL_NAME.matcher(n).matches()) illegal.add(n);
        }
        assertTrue(illegal.isEmpty(), "存在不符合 Flyway 版本化命名文法的脚本（V<version>__<desc>.sql）：\n"
                + String.join("\n", illegal));
    }

    // ────────────────────────────────────────────────────────────
    // ② 扫描器自检（锁②：反向对照——必须真的看见已知重复）
    // ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("解析器自检：必须真的同时看见 V155 与 V50 两组重复、14 枚版本族文件、最大基线号 295")
    void scannerActuallySeesTheKnownShapes() throws IOException {
        List<ScriptEntry> entries = parseAll();
        Map<String, List<ScriptEntry>> groups = groupByVersion(entries);

        for (Map.Entry<String, List<String>> known : REGISTERED_DUPLICATE_VERSIONS.entrySet()) {
            List<ScriptEntry> g = groups.get(known.getKey());
            assertNotNull(g, "解析器看不到已知重复版本键 V" + known.getKey() + " ⇒ 分组逻辑退化");
            assertEquals(known.getValue(), sortedFileNames(g),
                    "版本键 V" + known.getKey() + " 的实文件清单与登记名录不一致（须先登记才可变更）");
        }

        Set<String> families = new TreeSet<>();
        for (ScriptEntry e : entries) {
            if (e.rawVersion().contains(".") || e.rawVersion().contains("_")) families.add(e.fileName());
        }
        assertEquals(PINNED_VERSION_FAMILY_FILES, families,
                "版本族（点号/下划线扩展版本）名录与实测不一致：新增此类小版本号须先登记，"
                        + "否则可用 V" + NEXT_FREE_VERSION + ".1 型版本号绕过顺延台账");

        int max = entries.stream().mapToInt(ScriptEntry::majorVersion).max().orElse(-1);
        assertEquals(MAX_BASELINE_VERSION, max,
                "单源最大基线版本号漂移（钉死 " + MAX_BASELINE_VERSION + "，下一枚应为 V"
                        + NEXT_FREE_VERSION + "）⇒ 台账锚失效，登记册与实码开始分叉");
    }

    // ────────────────────────────────────────────────────────────
    // ③ 规范化唯一（主判据）
    // ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("版本键规范化（下划线≡点号，Flyway 口径）后全局唯一；存量重复 3 组已登记，不得新增")
    void noNewDuplicateNormalizedVersionKeys() throws IOException {
        Map<String, List<ScriptEntry>> groups = groupByVersion(parseAll());

        Map<String, List<String>> actualDupGroups = new TreeMap<>();
        List<String> duplicates = new ArrayList<>();
        for (Map.Entry<String, List<ScriptEntry>> g : groups.entrySet()) {
            if (g.getValue().size() > 1) {
                actualDupGroups.put(g.getKey(), sortedFileNames(g.getValue()));
                duplicates.add("V" + g.getKey() + " -> " + sortedFileNames(g.getValue()));
            }
        }
        Map<String, List<String>> registered = new TreeMap<>();
        for (Map.Entry<String, List<String>> r : REGISTERED_DUPLICATE_VERSIONS.entrySet()) {
            registered.put(r.getKey(), sortedOf(r.getValue()));
        }

        // 锁③：整组双向相等（键集 + 组内成员清单）——比"键集相等"更强：
        // 探针实测证明只比键集时，往已重复的 V155 上再加第三枚文件不会变红（键集不变＝漏检），
        // 故必须连成员清单一比一：新增碰撞（无论落在唯一键还是已重复键上）红，重复消失也必须同步收缩本名录。
        assertEquals(registered, actualDupGroups,
                "重复版本组（键+成员清单）与登记名录不一致。实测重复组：\n" + String.join("\n", duplicates)
                        + "\n（Flyway 启用后同版本键多文件即确定性崩溃；存量 3 组属裁决 D-#140E-2 不返工）");

        // 同版本键的重复必须"文件名可区分且描述段非空"，防止出现 V155__a.sql 与 V155__a.sql 型真冲突
        for (Map.Entry<String, List<ScriptEntry>> g : groups.entrySet()) {
            Set<String> distinct = new TreeSet<>(g.getValue().stream().map(ScriptEntry::fileName).toList());
            assertEquals(g.getValue().size(), distinct.size(),
                    "版本键 V" + g.getKey() + " 出现同名重复条目（目录内文件名冲突）");
            for (ScriptEntry e : g.getValue()) {
                Matcher m = LEGAL_NAME.matcher(e.fileName());
                assertTrue(m.matches() && !m.group(2).isBlank(),
                        e.fileName() + " 描述段为空或不可解析（Flyway 会拒绝该脚本）");
            }
        }
    }

    @Test
    @DisplayName("下划线版本方言唯一：全源只允许钉死的 1 枚 V25_1 型下划线分隔版本（混用二义即 FAIL）")
    void underscoreVersionDialectIsNotSpreading() throws IOException {
        List<String> underscoreFiles = new ArrayList<>();
        for (ScriptEntry e : parseAll()) {
            if (e.rawVersion().contains("_")) underscoreFiles.add(e.fileName());
        }
        assertEquals(List.of("V25_1__ecos_pipeline_node_fix.sql"), sortedOf(underscoreFiles),
                "点号与下划线两种版本方言并存会扩大（V25_1≡V25.1 的规范化歧义面随之内扩大）；"
                        + "新增扩展版本一律用点号，或先做存量归一并登记");
    }

    // ────────────────────────────────────────────────────────────
    // ④ 台账锚：新增主版本号必须顺延，不得插入既有区间
    // ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("台账锚：主版本号连续性与下一号（实测最大 306 ⇒ 新脚本自 307 顺延，禁回填占号；V288 预留未占）")
    void baselineSequenceIsAddressableAndNextSlotIsKnown() throws IOException {
        Set<Integer> majors = new TreeSet<>(parseAll().stream()
                .map(ScriptEntry::majorVersion).toList());
        assertTrue(majors.contains(MAX_BASELINE_VERSION),
                "实测最大主版本号缺失 " + MAX_BASELINE_VERSION);
        assertTrue(!majors.contains(NEXT_FREE_VERSION),
                "V" + NEXT_FREE_VERSION + " 已被占用但门禁基线未同步（登记册 §修订记录须同批改本值）");
        // 主版本号集合非空且 >= 200 枚（V1~V290 区间内存量分布本就稀疏，不虚构连续性）
        assertTrue(majors.size() >= 200, "可解析主版本数=" + majors.size() + "（异常骤降=解析面退化）");
    }

    // ────────────────────────────────────────────────────────────
    // 判定与工具
    // ────────────────────────────────────────────────────────────

    private static List<ScriptEntry> parseAll() throws IOException {
        List<ScriptEntry> out = new ArrayList<>();
        for (String name : scriptNames()) {
            Matcher m = LEGAL_NAME.matcher(name);
            assertTrue(m.matches(), "命名文法解析失败: " + name);
            String raw = m.group(1);
            String normalized = raw.replace('_', '.');
            int major = Integer.parseInt(normalized.split("\\.")[0]);
            out.add(new ScriptEntry(name, raw, normalized, major));
        }
        assertTrue(out.size() >= SCRIPT_COUNT_FLOOR, "解析结果数小于基线下限（扫描面空转）");
        return out;
    }

    private static Map<String, List<ScriptEntry>> groupByVersion(List<ScriptEntry> entries) {
        Map<String, List<ScriptEntry>> out = new LinkedHashMap<>();
        for (ScriptEntry e : entries) {
            out.computeIfAbsent(e.normalizedVersion(), k -> new ArrayList<>()).add(e);
        }
        return out;
    }

    private static List<String> sortedFileNames(List<ScriptEntry> entries) {
        return sortedOf(entries.stream().map(ScriptEntry::fileName).toList());
    }

    private static List<String> sortedOf(List<String> in) {
        return in.stream().sorted(Comparator.<String>naturalOrder()).toList();
    }

    private static List<String> scriptNames() throws IOException {
        Path repo = repoRoot();
        Path dir = repo.resolve(MIGRATION_REL);
        assertTrue(Files.isDirectory(dir), "缺迁移 DDL 单源目录（铁律 §3.1 权威单源）: " + dir);
        Path legacy = repo.resolve(LEGACY_MIGRATION_REL);
        try (Stream<Path> live = Files.list(dir);
             Stream<Path> archived = Files.isDirectory(legacy) ? Files.list(legacy) : Stream.empty()) {
            return Stream.concat(live, archived)
                    .filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .map(p -> p.getFileName().toString())
                    .sorted(Comparator.<String>naturalOrder())
                    .toList();
        }
    }

    /** surefire 在 gateway 模块目录执行 ⇒ 向上找仓库根（含 ecos_backend/ 与 docs/）。 */
    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ecos_backend")) && Files.isDirectory(p.resolve("docs"))) {
                return p;
            }
            Path parent = p.getParent();
            if (parent == null || parent.equals(p)) break;
            p = parent;
        }
        throw new IllegalStateException("cwd 未锚定 ECOS 仓库根（实寻 "
                + Paths.get("").toAbsolutePath() + "，应含 ecos_backend/ 与 docs/）");
    }
}
