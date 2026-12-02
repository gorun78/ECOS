# ECOS — Root Monorepo Guide

> **ECOS** = Enterprise Cognitive Operating System. Core pipeline: data governance → knowledge graph → LLM agent deployment.
> Windows path: `D:\workspace\javaprojects\ECOS\`（2026-09-09 起已从 WSL 迁移到 Windows 原生开发）

## Repo Structure

| Directory | Stack | Entry | Notes |
|-----------|-------|-------|-------|
| `ecos_backend/` | Java 17 / Spring Boot 3.2.2 / MyBatis / PG | `gateway/GatewayApplication.java` | Microservice v2 (7 JARs). See `ecos_backend/AGENTS.md` |
| `ecos_frontend/` | React 19 / Vite 6 / Tailwind 4 / TypeScript | `src/main.tsx` → `App.tsx` | Express BFF (`server.ts`, gateway-first). See「代理双轨」below |
| `ecos-docker/` | Docker Compose | `docker-compose.yml` | 仅基础设施 8 容器：PG 16, Neo4j 5, MinIO, OPA, Kafka/ZK + 一次性 kafka-init（建 topic）+ Grafana。v1 legacy 应用容器拆离至 `docker-compose.app-v1-legacy.yml`（默认不跑） |
| `ecos-tests/` | **Playwright 工程**（`@playwright/test` 1.63 + TS） | `playwright.config.ts`（project `api` / `app`）→ `tests/{api,e2e}/*.spec.ts` | 2026-09-30 按裁决建成：原 3 个 `.mjs` 冒烟已迁移为 11 条用例并**删除、不留双轨**（裁决见 `docs/20-需求/需求检视报告-2026-09-28.md` §十二 补记）。跑法 `cd ecos-tests && npx playwright test`（凭据仅从 `ecos-tests/.env` 读 `ECOS_USER`/`ECOS_PASS`，禁写入用例；模板 `.env.example`）。首跑实测 **10 passed / 1 failed**，失败项 = 管道 execute 因 OPA 无策略 fail-closed，见报告 §14.6 |
| `_win_tasks/` | PowerShell 运维脚本 | `preflight.ps1` / `start-backend.ps1` / `stop-backend.ps1` / `start-frontend.ps1` | 开发环境启停入口（2026-09-28 重建；工作树实存 9 个脚本文件 = 4 入口 + 5 治理辅助，见下表。旧 WSL 脚本在 `_legacy_wsl/`；旧 `ecos_backend/_win_tasks/` 已移出仓库） |
| `docs/` | Markdown | README.md | 生命周期六类：10-架构 / 20-需求 / 30-设计 / 40-实现 / 50-db_script / 50-测试 + 90-归档（唯一权威件体系见 docs/README.md v2.0） |
| `ecos-git-repos/` | Git data dirs | — | `.gitkeep` placeholders for pipeline/ontology data |

启动命令（PowerShell 一行式，**不创建临时脚本**）：

```powershell
# 0) 环境体检（JDK/Maven/Node/JWT/DEEPSEEK/Docker 容器/端口/JAR，失败退出）
powershell -NoProfile -ExecutionPolicy Bypass -File D:\workspace\javaprojects\ECOS\_win_tasks\preflight.ps1

# 1) 后端（微服务 v2，7 个 JAR，可只启 gateway）
powershell -NoProfile -ExecutionPolicy Bypass -File D:\workspace\javaprojects\ECOS\_win_tasks\start-backend.ps1 -Modules gateway,sysman,datanet,buszhi,aiming,dccheng,workspace -Profile enterprise

# 2) 前端（Express BFF :3000 + vite）
powershell -NoProfile -ExecutionPolicy Bypass -File D:\workspace\javaprojects\ECOS\_win_tasks\start-frontend.ps1

# 3) 停止（只杀 ECOS 端口白名单上的监听进程）
powershell -NoProfile -ExecutionPolicy Bypass -File D:\workspace\javaprojects\ECOS\_win_tasks\stop-backend.ps1 -WithFrontend

# 构建
mvn -f D:\workspace\javaprojects\ECOS\ecos_backend\pom.xml clean install -DskipTests   # mvn/java 本机路径见 _win_tasks/env.local.ps1（不入库）
```

**_win_tasks/ 脚本清单**（只增不改，禁止为新任务临时创建）：
| 脚本 | 用途 |
|------|------|
| `preflight.ps1` | 启停前环境体检：工具链路径、JWT pem、DEEPSEEK key、docker 容器、端口占用、JAR 是否已构建（`-SkipDocker -SkipJars` 可跳过） |
| `start-backend.ps1` | 启动 v2 JAR（`-Modules` 13 选 N：7 个 v2 服务 + 6 个 `*-boot` 调试引擎，boot 端口自动 +1000）；自动注入 JWT_PRIVATE_KEY + DEEPSEEK_API_KEY，清端口冲突，日志在 `_win_tasks/logs/` |
| `stop-backend.ps1` | 按 ECOS 端口白名单（8080/18081-18086/18090/19xxx）杀监听进程；`-WithFrontend` 附带 3000 |
| `start-frontend.ps1` | 前端 dev 启动（缺 node_modules 先 npm install；`-Build` 走生产构建） |
| `check-legacy-modules.ps1` | 校验 v1 遗留模块引用是否残留 |
| `ecos_backend/scripts/new-controller.sh` | **生成器**：新增 Controller 骨架，生成后自动跑三滤波器自检（铁律 §1.2「最高频踩坑」不再靠记） |
| `ecos_backend/scripts/new-migration.sh` | **生成器**：新建 DDL 脚本，版本号从 `MigrationVersionUniquenessTest` 常量自动取（禁手抄版本号） |
| `ecos_backend/scripts/check-controller-filter.sh` | 三滤波器静态校验（新增/改动 Controller 后手动跑；路径已于 2026-11-19 修正为 P8-C 后的 `services/sysman/impl/`） |
| `db-migration-lint.ps1` | SQL 迁移脚本 lint：schema 只加不删，实跑 15 项检查；扫描面 = **活单源 ∪ 归档**（只扫一侧即空集假绿）。基线、阈值与逐项明细见 `docs/50-db_script/README.md`；已知假绿缺陷（D-15 DR04/DR05 恒 0 命中、D-16 DR02 只吃 schema 段）见 `docs/40-实现/DDL迁移脚本落地登记-2026-09-30.md` §13.3 / §14.5，**修好前该 lint 的 PASS 不可全信** |
| `route-rewrite-lint.ps1` | 网关路由重写表 lint（校验 `VersionPrefixRewriteFilter` 正向 10 + 反向 15 = 25 条的 target/source 是否真有 Controller 服务，并打印 permitAll 匿名面；基线 `fail=6`（存量待裁 H9-T6b 4 条 + 详设-10 R1-A `/api/wagent` 反向前缀 2 条待接 WAgent Controller）/ `EXIT=2`；反向 13→15 系该批次 `-DskipTests` 未实跑门禁，2026-10-11 真跑后按实测订正，只增不减） |
| `docs-migration.ps1` / `.sh` | docs 五类目录迁移辅助 |
| `verify-pseudo-impl.ps1` | 伪实现扫描（T-0.2，2026-12-01）：硬零模式 P1~P4（`relevance 0.92`/`score 0.85`/`confidence 0.85`/`documentCount 0`）+ `stub` 关键字棘轮基线（java-main 56 / fe-src 25，只减不增）。输出稳定二次 diff 为空；违规 exit=1。EPIC-1 祛伪验收证据来源 |
| `check-pipeline-graph.ps1` | AIP 编排图合法性自检（T-2.2，2026-12-01）：V1 图非空 / V2 Kahn 无环 / V3 六类合法节点 / V4 无边悬空 / V5 入参消费 / **V6 结构不得退化（≥4 节点 + 结构指纹两两不同）**。`-SelfTest` 内置四反例（单节点旧态/有环/非法类型/悬空）；`-File`/`-Dir` 检查 definition_json. V364 旧态必须 FAIL(V6) |
| `ai-baseline-report.ps1` | AI 性能基线报表（T-1.6，2026-12-01）：读 `sys_agent_call_log` 输出 P50/P95 延迟、token 总量、成功率四指标；PG 不可达 exit=1（不编造零值基线）。首份基线（7d）：30 调用 / 100% / P50 1111.5ms / P95 3502.3ms / 54930 tokens |

**Java/Maven**: 本机工具链路径不入库 — 解析顺序 `JAVA_HOME`/`MAVEN_HOME` → PATH，可在 `_win_tasks/env.local.ps1` 覆盖（已 gitignore，模板 `env.local.ps1.example`）

## Frontend Quick Commands (Windows)

```powershell
cd D:\workspace\javaprojects\ECOS\ecos_frontend
npm install                             # 首次或依赖变更时
npm run dev                             # Vite dev server (port 3000), proxies /api→:8080
npm run build                           # vite build + esbuild server → dist/
npm run lint                            # tsc --noEmit
npm test                                # vitest run
npm run test:watch                      # vitest watch
```

**Env**: AI 功能用 `DEEPSEEK_API_KEY`（start-backend.ps1 按「DEEPSEEK」条注入链加载，本机推荐 `~\.config\ecos\.env`；`GEMINI_API_KEY` 系旧文档虚构，代码零引用）；`DISABLE_HMR=true` 关热更新。
**Node**: 以 PATH 管理（本机路径不入库；本机已配置于用户 PATH，preflight 校验 node 可用性）
**代理双轨（重要）**：
- vite dev proxy（`vite.config.ts`）：18 条引擎前缀直连各 service（18081 security/audit、18082 data、18083 ontology、18084 aiming+knowledge+cognitive、18086 rules/kb、18089 world-model、18090 workspace），兜底 `/api`、`/datanet`、`/cases` → gateway :8080。
- Express BFF（`server.ts`，ADR-10/PMO-B）：默认全部 `/api/*` → `GATEWAY_URL`（:8080）；仅 `ECOS_LOCAL_DIRECT_SERVICE_PROXY=true` 时解锁定向直连（默认 false，仅本地调试）。生产走 BFF，vite 直连只对 dev 生效。

## Three Editions (yml profile 生效 + Maven profile 裁剪)

> **生效机制 = yml `spring.profiles.active`；Maven profile 仅用于依赖裁剪**（铁律 v2.0 §3.1，2026-09-28 用户裁决 Q5）。历史别名 `flagship` 全仓作废。

| Edition | DB | Maven 裁剪 / 运行时生效 |
|---------|----|-------------|
| standard (default) | PostgreSQL | `-Pstandard` / `--spring.profiles.active=standard`（图谱形态走 PG 表，**禁实启 Neo4j** — ST02） |
| enterprise | PostgreSQL + Neo4j | `-Penterprise` / `--spring.profiles.active=enterprise` |
| ultimate | PostgreSQL + Neo4j + Doris ∨ ClickHouse | `-Pultimate` / `--spring.profiles.active=ultimate`（列存由 `dw.olap.engine=doris\|clickhouse` 二选一） |

## Database

- PostgreSQL 16, database `sys_man`, local creds `postgres/postgres`
- MyBatis (not JPA — Hibernate auto-config excluded)
- Flyway disabled (`spring.flyway.enabled: false`)
- Schema rule: only add columns/tables, never drop — **例外（铁律 v2.0 §3.1）**：设计资产历史版本表可 DROP（首批 `ecos_ontology_version`/`ecos_object_version`/`ecos_agent_version`/`sys_rule_version`，前置=备份 + 代码读写先切 Git 链路）
- **Schema 归属（ST07，单库 5+1 为权威）**：控制域 = `ecos_data`/`ecos_ontology`/`ecos_knowledge`/`ecos_ai`/`ecos_cognitive` 五引擎 schema + 主控制 schema（现 `public`，目标 `ecos_control`）；业务域五层数据落 `ecos_dw`（+ MinIO / Doris∨ClickHouse）。**不存在"每 service 一 schema"路线**（`ecos_sysman`/`ecos_datanet`/`ecos_buszhi`/`ecos_dccheng`/`ecos_aiming` 属 knownLegacy，只停写不迁移）
- DDL 迁移脚本单源目录：**活单源** `docs/50-db_script/02-flyway-migration/gateway/`（只承载 V350+ 新脚本），**历史归档** `docs/90-归档/50-db_script/02-flyway-migration-legacy/gateway/`（V1~V349，只读存证）。铁律 v2.4 §3.1；门禁/lint 扫描面 = **活单源 ∪ 归档**（只扫一侧即空集假绿）。**版本号/脚本计数一律以 `MigrationVersionUniquenessTest` 常量为准**（`SCRIPT_COUNT_FLOOR` / `MAX_BASELINE_VERSION` / `NEXT_FREE_VERSION`），本文件不复述数字；历史沿革见 `docs/40-实现/DDL迁移脚本落地登记-2026-09-30.md`，lint 基线见 `docs/50-db_script/README.md`
- 金额列唯一形态 `NUMERIC(p,s)`；主键 `VARCHAR(36)` 应用侧生成 UUID，DDL 禁 `gen_random_uuid()`（MC01/MC02 v1.2）

## Infrastructure (Windows Docker Desktop)

基础设施容器运行在 **Windows Docker Desktop**（非 WSL 内部），数据卷持久化为 `ecos_pgdata` / `ecos_neo4jdata` / `ecos_miniodata` 等命名卷。

```powershell
# 从 Windows PowerShell 直接操作（docker CLI 指向 Docker Desktop server）
docker ps --filter "name=ecos-"          # 查看容器状态
docker start ecos-postgres ecos-neo4j ecos-minio ecos-opa ecos-kafka ecos-zookeeper  # 启动全部
docker stop  ecos-postgres               # 停止单个
docker exec ecos-postgres psql -U postgres -d sys_man -c "SELECT 1"  # 验证 PG
```

compose 文件：
- `ecos-docker/docker-compose.yml` —— 仅基础设施，**9 个容器**（2026-11-03 授权新增 `ecos-redis`；`grep -c container_name` 实测）：`ecos-postgres` (5432) / `ecos-zookeeper` (2181) / `ecos-kafka` (9092) / `ecos-kafka-init`（一次性容器，建 `ecos.*` 8 个 topic：identity/catalog/ontology/object/workflow/agent/knowledge/audit）/ `ecos-neo4j` (7474,7687) / `ecos-minio` (9000) / `ecos-opa` (8181) / `ecos-grafana` (3001) / **`ecos-redis` (6379)**。**微服务 v2 不在容器里跑**（Windows 本机 7 JAR）。
- `ecos-docker/docker-compose.app-v1-legacy.yml` —— v1 legacy 应用容器（api-gateway + 9 服务），2026-09-28 拆离，默认不启用；恢复方式见文件头注释。

## Windows 迁移注意事项（2026-09-09 起）

- **路径**: 所有操作的根目录为 `D:\workspace\javaprojects\ECOS\`，不再使用 WSL 路径
- **启动脚本**: 统一使用 `_win_tasks/` 下的 4 个入口脚本（`preflight` / `start-backend` / `stop-backend` / `start-frontend`，见表格），**禁止为新任务创建临时脚本**（架构铁律 #14）。旧 WSL/无 JWT 脚本已归档 `_legacy_wsl/`
- **操作原则**: 探测用 RunCommand 内联命令，调试用 logger debug，不用独立脚本
- **JWT**: `C:\Users\guoro\.config\ecos\jwt-private-key.pem`（start-backend.ps1 自动读 pem 并注入 `JWT_PRIVATE_KEY` 环境变量，PEM 换行以字面量 `\n` 传递）
- **DEEPSEEK**: `DEEPSEEK_API_KEY` 注入链（start-backend.ps1，后者覆盖前者）：进程环境变量 → `~\.config\ecos\.env`（本机推荐落点，与 JWT pem 同目录）→ `~\.hermes\profiles\gorunkol\.env`（历史路径，2026-09-28 实证本机已不存在）→ 仓库根 `.env`。均缺失时仅 AI 功能降级，平台可启动（preflight 会给 WARN）
- **Docker**: Windows Docker Desktop 管理（`docker` CLI 直接用），不再走 WSL
- **清端口**: `Get-NetTCPConnection -LocalPort 8080 -State Listen | ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }`
- **Git SSH**: 如仍走代理，`$env:GIT_SSH_COMMAND = "ssh -o ProxyCommand=nc -X 5 -x 127.0.0.1:7897 %h %p"`

## Frontend Conventions

- Theme tokens via `useTheme()` — never hardcode Tailwind colors (`bg-white`, `bg-slate-900`) for structural components
- Icons from `lucide-react` only — no custom SVG
- i18n via `useLanguage()` → `t("namespace.key")` — no hardcoded strings
- Path alias: `@/` maps to project root (`vite.config.ts` + `tsconfig.json`)
- 4 themes: `slate-light`, `deep-space`, `cyber-terminal`, `royal-purple`
- Full design spec: `ecos_frontend/GEMINI.md`

## Key Cross-Cutting Facts

- Backend API base: `http://localhost:8080/api/v1/...`
- Frontend dev: `http://localhost:3000` (vite 直连 service + BFF gateway-first，见「代理双轨」)
- E2E（Playwright 工程，2026-09-30 建成）: `cd ecos-tests && npx playwright test`（仅 7 后端 jar + 前端同跑；`--project=api` 只需 gateway，`--project=app` 需前端 :3000；原 3 个 `.mjs` 已迁移为 spec 并删除）
- Sub-project AGENTS.md files: `ecos_backend/AGENTS.md` (backend arch & rules)。（`ecos-kb/` 目录不存在，相关条目为历史遗留）

## What Not To Do

- Don't create new Maven modules (baseline = 7 个部署 JAR + 49 个根 reactor 构建模块，见「工程结构」Q5 裁决口径枚举)
- Don't add new Docker containers without explicit authorization (baseline was 8; **2026-11-03 授权新增 `ecos-redis` ⇒ 9**)
- Don't change existing API paths or signatures — only additive changes
- Don't bypass `@Autowired` with `new` — always use constructor injection
- Don't delete columns/tables from the database schema — exception (铁律 v2.0 §3.1): design-asset history version tables may be DROPped after backup and code has switched to the Git archive path

# 项目概述

ECOS（Enterprise Cognitive Operating System）企业认知操作系统。核心链路：数据治理 → 知识图谱 → LLM Agent 部署。微服务 v2 架构（7 独立 JAR：gateway:8080 + 5 service:sysman/datanet/buszhi/dccheng/aiming + workspace:18090）：引擎层五对象（土D/金I/水K/木C/火W）+ 服务层四转化（格致诚明）+ 横切层（security 护 / runtime 器）。PostgreSQL 16 为主存储，Neo4j 5（enterprise 档）+ Doris（ultimate 档）按档位叠加。

# 工程环境

.hermes/env.md

# 技术栈

- 前端组件：react19,typescript,vite6,tailwind4,express-bff,hashrouter,lucide-react
- 后端组件：springboot3.2,mybatis,fat-jar-gateway,maven-3-editions,archunit

# 项目规范

- 架构铁律：.trae/rules/架构铁律.md (v2.5, 宪法；2026-11-20 §2.5 第 8 项补「单仓 `ecos-design` + 8 命名空间」形态、单仓写语义（禁整树 `add .`，须 `commitPaths` + 每仓串行锁）、机构隔离 `ecos_git_repo_namespace_policy`（表未建成前仍为仓级全局）、「血缘=派生结果」澄清、版本表四表模式处置口径（裁决 `R-2026-11-20①~⑨`）；2026-11-18 §3.1 补 DDL「活单源 V350+ / 历史归档 V1~V349 共 298 枚」二分 + **门禁扫描面 = 活单源 ∪ 归档**义务；2026-11-02 §2.5 补第 9 项「缓存归 runtime 底座」；其余条文与 v2.0~v2.4 一致)
- 后端开发规范：.trae/rules/后端开发规范.md (v1.2, 2026-11-20 §十一.5 仓库寻址按单仓口径重写、原 10 枚 `repositoryId` 清单作废、§十一.7 补载体裁决；v1.1 有 §九 runtime 公共底座 + §十 配置/字典单表分组 + §十一 版本×Git 归档；附 CD-1~CD-3/VG-1~VG-7 待整改)
- 前端开发规范：.trae/rules/前端开发规范.md (v1.1, 新增 §六 i18n + §七 主题模板 + §八 移动端 + §九 配置字典消费 + §十 收口 + §十一 版本归档 UI)
- Git提交规范：.trae/rules/Git提交规范.md
- 数据库访问规范：.trae/rules/数据库访问规范.md (v1.6, 2026-11-18 §八 迁移脚本拆「活单源 V350+ / 历史归档 298 枚」+ 门禁扫并集义务 + lint 基线诚实登记；2026-10-01 V200 schema 治理 + ST07~ST09；IR01~06/DR01~08/EN01~03/ST01~09/MC01~06 共 32 条红线 + ST03-A 豁免登记子条款；数据域二分 + Schema 归属 5+1 单库权威 + 多库兼容 + 金额列 NUMERIC(p,s) 白名单)
- 数据湖存储分层规范：.trae/rules/数据湖存储分层规范.md (v2.0, 数据域二分 + 五层 + 知识层双形态 + 版本×分层矩阵)
- 文档编写规范：.trae/rules/文档编写规范.md (v1.2, R1-R13)
- 文档目录规范：.trae/rules/文档目录规范.md (v3.3, 生命周期五类目录 + 50-db_script + 90-归档；2026-11-18 DDL 活单源/历史归档二分 + 归档面「只读但须被门禁引用」例外)
- 开发环境登录凭据：.trae/rules/开发环境登录凭据.md (v1.0, admin/admin123)

# 工程结构

ECOS/（Windows D:\workspace\javaprojects\ECOS）
├─ ecos_backend/  Java 17 / SB 3.2.2 微服务 v2 (7 JAR)，入口 gateway/GatewayApplication.java
│  ├─ gateway/            :8080 唯一 monolith fat-JAR（组织/认证 facade，聚合全部模块）
│  ├─ engine/             六引擎（api/impl/boot 三模块制）：security-护18081 / data-土D18082 / ontology-金I18083 / ai-火W18084 / cognitive-木C18089 / kb-水K18086
│    > **[2026-10-02 详设-05 回收] Cg-11**：ADR-15 制品≠承流注记——cognitive-boot :18089 从未独立承流；认知 17 Controller 由 gateway + aiming 双宿主承载。
│  ├─ runtime/            器·横切底座 7 模块：common-api / runtime-core / runtime-access / runtime-task / runtime-monitor / runtime-event / llm-gateway
│  ├─ services/           v2 五微服务：sysman:18081 / datanet:18082 / buszhi:18083 / aiming:18084 / dccheng:18086（sysman/impl、buszhi/impl 为 P8 内阁目录；`agent-service` 经 PMO-74 H11-T2 挂回根 reactor，不再是遗留；api-gateway/identity-service/ontology-service 三个幽灵 pom 经 Q3 批次 A 归档至 `ecos_backend/archive/legacy/services-ghost/`）
│  ├─ workspace/          场景层 :18090（workspace-impl + workspace-service）
│  ├─ database/           seed.sql + V150 schema 统一/回滚脚本
│  ├─ scripts/            迁移/校验辅助脚本（sh/py/sql）
│  ├─ archive/legacy/     归档遗留（Dockerfile/deploy.sh 等）
│  ├─ _logs/              本机 dev 日志
│  └─ pom.xml             根聚合 POM（11 个 <module> 条目，profile 内重复声明同一集合）
├─ ecos_frontend/  React 19 + Vite 6 + TS + Tailwind 4，Express BFF，端口 3000，HashRouter
├─ ecos-docker/    docker-compose：PG 16(5432) / Neo4j 5(7474,7687) / MinIO(9000) / OPA(8181) / Kafka(9092)+ZK(2181) / 一次性 kafka-init（建 8 topic）/ Grafana(3001)；v1 应用容器另拆 docker-compose.app-v1-legacy.yml
├─ ecos-sql/       多库 DDL：mysql/（01~08 分 schema 脚本 8 个）+ postgresql/（00_init_database.sql）
├─ _win_tasks/     Windows 启停入口 4 脚本（preflight/start-backend/stop-backend/start-frontend）+ 治理辅助脚本；日志 _win_tasks/logs/
├─ _legacy_wsl/    WSL 时代遗留脚本（已归档，不再使用）
├─ ecos-tests/     Playwright 测试工程（`package.json` + `playwright.config.ts` + `tests/{api,e2e}/*.spec.ts`，11 用例；原 3 个 `.mjs` 已迁移并删除，裁决见需求检视报告 §十二 补记，落地与首跑证据见 §14.6）
├─ tools/          仓根独立工具（Q4 裁决 2026-09-28 落位）：`ecos-mcp-server.py` 从 `ecos_backend/engine/` 移出，不再混入引擎源码树
├─ docs/           生命周期六类：10-架构 / 20-需求 / 30-设计 / 40-实现 / 50-db_script / 50-测试 + 90-归档（导航 docs/README.md v2.0）
└─ ecos-git-repos/ pipeline/ontology 数据 git 占位

后端模块基线（Q5 裁决可枚举口径，2026-09-28 实测，同日 PMO-74 H11-T2 后更新，2026-09-29 Q3 批次 A 后再更新）= **7 个部署 JAR**（gateway + services/{sysman,datanet,buszhi,aiming,dccheng} + workspace/workspace-service）+ **49 个根 reactor 构建模块**；全仓 `find ecos_backend -name pom.xml -not -path "*/target/*"` 实数 53 = 根聚合 1 + reactor 49 + 已归档遗留 3（`archive/legacy/services-ghost/{api-gateway,identity-service,ontology-service}`）。**该命令含 `archive/`，故排除归档后才是 50**：加 `-not -path "*/archive/*"` → **50**。复现命令 `mvn -o validate | grep -c '^\[INFO\] Building '`（= 50 行，含根聚合；Q3 归档前后各实测一次均为 50 / BUILD SUCCESS）。不加新 Maven 模块（门禁双处：`_win_tasks/check-legacy-modules.ps1` `baselineCount = 12` 与 `ArchitectureTest.baselineModules = 12`，二者必须同批改）；Docker 容器基线已定（compose 实数 8 容器，不加新容器）。

# 其他约束

1. 编译用 mvn install（非 compile），Gateway 从 .m2 加载旧 JAR；重命名模块须删 .m2 旧 artifact
2. 新增 Controller 必过三滤波器：VersionPrefixRewriteFilter 映射 + SecurityConfig permitAll + ClearanceInterceptor 豁免（双路径 /api/v1/ 与 /api/ 各写一遍）
3. 安全一律走 security-engine REST（RLS/列过滤/脱敏/OPA 裁决/审计），禁止引擎内重复实现；security 不可用时默认 DENY
4. 基础设施 Driver/LLM 调用/调度/监控/事件总线/Git 一律收敛 runtime（runtime-access / llm-gateway / runtime-task / runtime-monitor / runtime-event），禁止各自封装；配置与字典只经 sysman api 门面（单表分组 `config_group`/`subsystem`），DB 只存在用版本、历史版本走 Git
5. DB 铁律：MyBatis + schema 只加不删（例外：设计资产历史版本表可 DROP，见铁律 v2.0 §3.1），Flyway 禁用；跨引擎不操作对方表，cognitive 不新增 DB 表（**确定性计算产物落业务域 `APPLICATION`/`ecos_dw`，经 data-engine 写通道 — 铁律 v2.0 §0.6 + ADR-14**）
6. 前端铁律：禁止硬编码 Tailwind 颜色与中文字符串，图标仅 lucide-react，组件 ≤800 行，每 Tab 独立文件；移动端只复用 `useMediaQuery`/`useMobileSidebar`/`MobileDataTable`，版本/Git UI 走 `services/gitService.ts` 单一通道且只传 `repositoryId`
7. Windows 环境：先跑 `_win_tasks/preflight.ps1` 体检，再用 `_win_tasks/start-backend.ps1` 启 JAR（gateway 可单启；boot 调试引擎端口自动 +1000），清端口用 `Get-NetTCPConnection` 或 `stop-backend.ps1`，Docker 用 Windows Docker Desktop 的 `docker` CLI
8. PMO 指令开头必须引用架构铁律；原子任务 = 单文件 + curl 验收；单指令 ≤5 Task
9. 一条代码三套发布：standard(PG) / enterprise(+Neo4j) / ultimate(+Doris∨ClickHouse)，**yml profile 生效**、Maven profile 仅裁剪依赖
10. API 只增不改：既有路径与参数签名不可变更

