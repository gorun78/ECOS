/**
 * 本体 (Ontology) 类型定义
 *
 * 从 ceos_new 原型 (src/types.ts) 迁移而来的 Palantir Foundry 风格本体模型，
 * 供 c2eos 正式工程的本体工作台使用。
 *
 * 注意：
 * - 已去除 mockData / localStorage 相关逻辑，本文件仅包含纯类型定义。
 * - ObjectType.mapping 改为可选（后端不一定返回）。
 * - 所有 interface 与 type 均导出。
 */

// ================================================================
// 属性 (Property)
// ================================================================

export type PropertyDataType =
  | "string"
  | "integer"
  | "decimal"
  | "boolean"
  | "date"
  | "timestamp"
  | "geopoint"
  | "json";

/** 本体属性定义 */
export interface PropertyType {
  id: string;
  displayName: string;
  apiName: string;
  dataType: PropertyDataType;
  /** 主键标识 — 对应后端 ecos_ontology_property.primary_key_flag（与唯一性正交） */
  isPrimaryKey: boolean;
  /** 唯一性标识 — 对应后端 ecos_ontology_property.unique_flag（≠主键） */
  isUnique?: boolean;
  description: string;
  /** 必填 — 对应后端 ecos_ontology_property.required_flag */
  required?: boolean;
  /** 可搜索 — 对应后端 ecos_ontology_property.searchable_flag */
  searchable?: boolean;
  /** 可选 — 引用的共享属性 ID */
  sharedPropertyId?: string;
}

// ================================================================
// 对象类型 (ObjectType)
// ================================================================

export type ObjectTypeStatus = "DRAFT" | "ACTIVE" | "PUBLISHED" | "DEPRECATED";

/**
 * 对象类型 ↔ 数据集的属性映射
 * objectPropertyId -> datasetColumnName
 */
export interface PropertyMapping {
  datasetId: string;
  propertyMappings: Record<string, string>;
}

/** 对象类型 — 本体的核心实体定义 */
export interface ObjectType {
  id: string;
  displayName: string;
  apiName: string;
  description: string;
  /** Lucide 图标名 */
  icon: string;
  /** Tailwind 颜色类名（如 "bg-blue-500"） */
  color: string;
  /** 主键属性 ID */
  primaryKey: string;
  /** 用作标题/标签的属性 ID */
  titleProperty: string;
  properties: PropertyType[];
  /**
   * 对象类型到数据集的映射。
   * 可选 — 后端不一定返回。
   */
  mapping?: PropertyMapping;
  status: ObjectTypeStatus;
  /** 实现的接口 ID 列表 */
  interfaces?: string[];
  /** 所属域 ID */
  domainId?: string;
}

// ================================================================
// 域 (Domain)
// ================================================================

/** 本体域 — 本体的顶层组织单元 */
export interface OntologyDomain {
  id: string;
  displayName: string;
  description: string;
  /** 颜色名（如 "blue"、"emerald"、"amber"、"purple"、"rose"、"indigo"） */
  color: string;
  /** 域编码（T8: 对齐后端 OntologyDomainVO.code, server 源时填充） */
  code?: string;
  /** 域状态（T8: 对齐后端 Draft/Published/Deprecated, 可选） */
  status?: string;
}

// ================================================================
// 链接类型 (LinkType)
// ================================================================

export type LinkCardinality = "1:1" | "1:N" | "N:1" | "M:N";

/** 外键映射 — 用于 foreign_key 类型的链接 */
export interface ForeignKeyMapping {
  /** 源对象中的属性 ID */
  sourceKey: string;
  /** 目标对象中的属性 ID */
  targetKey: string;
}

/** 连接表映射 — 用于 join_table 类型的链接 */
export interface JoinTableMapping {
  /** 源对象中的属性 ID */
  sourceKey: string;
  /** 连接表中指向源的列 */
  joinSourceKey: string;
  /** 连接表中指向目标的列 */
  joinTargetKey: string;
  /** 目标对象中的属性 ID */
  targetKey: string;
}

/** 链接类型 ↔ 物理数据的映射 */
export interface LinkMapping {
  type: "foreign_key" | "join_table";
  /** join_table 时必填 */
  datasetId?: string;
  foreignKeyMapping?: ForeignKeyMapping;
  joinTableMapping?: JoinTableMapping;
}

/** 链接类型 — 对象类型之间的关系定义 */
export interface LinkType {
  id: string;
  displayName: string;
  apiName: string;
  description: string;
  /** 源对象类型 ID */
  sourceObjectType: string;
  /** 目标对象类型 ID */
  targetObjectType: string;
  cardinality: LinkCardinality;
  mapping: LinkMapping;
}

// ================================================================
// 动作类型 (ActionType)
// ================================================================

export type ActionParamDataType =
  | "string"
  | "integer"
  | "decimal"
  | "boolean"
  | "date"
  | "object";

/** 动作参数 */
export interface ActionParameter {
  id: string;
  displayName: string;
  dataType: ActionParamDataType;
  /** dataType === "object" 时必填 */
  objectTypeId?: string;
  isRequired: boolean;
  description: string;
}

export type ActionRuleType = "create_object" | "modify_object" | "delete_object";

/** 动作规则 */
export interface ActionRule {
  id: string;
  type: ActionRuleType;
  /** create_object 时使用 */
  targetObjectTypeId?: string;
  /** 表示要修改/删除的对象的参数 ID */
  targetParameterId?: string;
  propertyEdits?: Array<{
    propertyId: string;
    /** 值表达式，如 "parameter.newStatus" 或 "now()" */
    valueExpression: string;
  }>;
}

/** 动作校验规则 */
export interface ActionValidationRule {
  id: string;
  displayName: string;
  /** 可视化公式描述 */
  expression: string;
  errorMessage: string;
}

/** 动作表单布局 */
export interface ActionFormLayout {
  sections: Array<{
    title: string;
    parameterIds: string[];
  }>;
  buttonText?: string;
}

/** 动作类型 — 对本体对象的写操作定义 */
export interface ActionType {
  id: string;
  displayName: string;
  apiName: string;
  description: string;
  parameters: ActionParameter[];
  rules: ActionRule[];
  validationRules: ActionValidationRule[];
  formLayout?: ActionFormLayout;
}

// ================================================================
// 函数类型 (FunctionType)
// ================================================================

/** 函数参数 */
export interface FunctionParameter {
  name: string;
  /** 如 "string" | "integer" | "decimal" | "boolean" | "date" | "ObjectType" | "ObjectTypeSet" */
  dataType: string;
  objectTypeId?: string;
  description: string;
  isRequired: boolean;
}

/** 函数类型 — 对本体对象的只读计算逻辑定义 */
export interface FunctionType {
  id: string;
  displayName: string;
  apiName: string;
  description: string;
  /** 如 "string" | "integer" | "boolean" | "date" | "ObjectType" | "ObjectTypeSet" */
  returnType: string;
  returnObjectTypeId?: string;
  parameters: FunctionParameter[];
  code: string;
  associatedObjectType?: string;
}

// ================================================================
// 接口类型 (InterfaceType)
// ================================================================

/** 接口属性 */
export interface InterfaceProperty {
  id: string;
  displayName: string;
  apiName: string;
  dataType: PropertyDataType;
  isRequired: boolean;
  description: string;
}

/** 接口类型 — 跨对象类型的契约定义 */
export interface InterfaceType {
  id: string;
  displayName: string;
  apiName: string;
  description: string;
  properties: InterfaceProperty[];
}

// ================================================================
// 共享属性 (SharedProperty)
// ================================================================

/** 共享属性 — 可被多个对象类型复用的属性定义 */
export interface SharedProperty {
  id: string;
  displayName: string;
  apiName: string;
  dataType: PropertyDataType;
  description: string;
}

// ================================================================
// 数据集 (Dataset)
// ================================================================

/** 数据集列定义 */
export interface DatasetColumn {
  name: string;
  type: string;
}

/** 数据集 — 物理数据表的元数据描述 */
export interface Dataset {
  id: string;
  name: string;
  path: string;
  columns: DatasetColumn[];
  sampleData: Record<string, any>[];
}

// ================================================================
// 本体映射 (Ontology Mapping) — T2.1
// ================================================================

export interface OntologyMappingRecord {
  id: string;
  objectId: string;
  objectTypeId: string;
  datasetId: string;
  objectType: string;
  sourceType: string;
  sourceName: string;
  sourceUri: string;
  propertyMappings: Record<string, string>;
  fieldMappings: Array<{ source: string; target: string }>;
  description: string;
  status: string;
  createdAt: string;
  updatedAt: string;
  /** 非结构化文档锚点 JSON 字符串（W2 新增，列 doc_anchor） */
  docAnchorJson?: string;
  /** 锚点类型：TABLE / DOC_ONLY / MIXED（W2 新增，列 doc_anchor_type） */
  docAnchorType?: string;
  /** 非结构化文档锚点解析态：{docId, source, docChunkCount}（W2 新增） */
  docAnchor?: { docId: string; source: string; docChunkCount?: number };
}

/** 锚点类型 — 与后端 ecos_entity_table_mapping.doc_anchor_type 对齐（W2 新增） */
export type DocAnchorType = "TABLE" | "DOC_ONLY" | "MIXED";

/** 非结构化文档锚点载荷 — 序列化为 docAnchorJson 传给后端（W2 新增） */
export interface DocAnchor {
  docId: string;
  source: string;
  docChunkCount?: number;
}

/** 映射校验（C4）问题项 — 对齐后端 OntologyMappingIssueVO */
export interface MappingValidationIssue {
  entityCode?: string;
  tableName?: string;
  columnName?: string;
  code: string;
  message: string;
}

/** 映射校验（C4）报告 — 对齐后端 OntologyMappingValidationVO */
export interface MappingValidationReport {
  valid: boolean;
  checkedCount: number;
  rejectCode?: string;
  issues: MappingValidationIssue[];
}

export interface CreateMappingDTO {
  objectTypeId: string;
  datasetId?: string;
  propertyMappings?: Record<string, string>;
  sourceType?: string;
  sourceName?: string;
  sourceUri?: string;
  description?: string;
  /** E55：契约状态；K 层抽取只消费 published（后端缺省 ACTIVE） */
  status?: string;
  /** 非结构化文档锚点 JSON 字符串（W2 新增，可选） */
  docAnchorJson?: string;
  /** 锚点类型：TABLE / DOC_ONLY / MIXED（W2 新增，可选） */
  docAnchorType?: string;
}

export interface UpdateMappingDTO {
  objectType?: string;
  sourceType?: string;
  sourceName?: string;
  sourceUri?: string;
  fieldMappings?: Array<{ source: string; target: string }>;
  propertyMappings?: Record<string, string>;
  description?: string;
  status?: string;
  /** 非结构化文档锚点 JSON 字符串（W2 新增，可选；不传则后端不覆盖） */
  docAnchorJson?: string;
  /** 锚点类型（W2 新增，可选；不传则后端不覆盖） */
  docAnchorType?: string;
}

// ================================================================
// 本体导出 (Ontology Export) — T2.2
// ================================================================

export interface OntologyExportPayload {
  objectTypes: ObjectType[];
  linkTypes: LinkType[];
  actionTypes: ActionType[];
  functionTypes: FunctionType[];
  mappings: OntologyMappingRecord[];
}

export interface ExportTaskSummary {
  id: string;
  ontologyId: string;
  format: "JSON" | "CSV" | "DDL";
  scope: "FULL" | "ENTITIES" | "RELATIONSHIPS";
  status: "PENDING" | "RUNNING" | "COMPLETED" | "FAILED";
  objectCount: number;
  createdAt: string;
}

export interface ExportTask extends ExportTaskSummary {
  payload: OntologyExportPayload;
  error?: string;
}

export interface CreateExportDTO {
  ontologyId: string;
  format?: "JSON" | "CSV" | "DDL";
  scope?: "FULL" | "ENTITIES" | "RELATIONSHIPS";
}

// ================================================================
// 本体数据 (Ontology Data) — T2.3
// ================================================================

export interface PaginatedDataResponse {
  data: DataRecord[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
}

export interface DataRecord {
  id: string;
  objectTypeId: string;
  objectTypeName: string;
  properties: Record<string, any>;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateDataDTO {
  objectTypeId: string;
  objectTypeName?: string;
  properties?: Record<string, any>;
  createdBy?: string;
}

export interface UpdateDataDTO {
  objectTypeName?: string;
  properties?: Record<string, any>;
  createdBy?: string;
}

// ================================================================
// 本体提案 (Ontology Proposal) — T2.4
// ================================================================

export type ProposalStatus = "DRAFT" | "PENDING" | "APPROVED" | "REJECTED" | "EXECUTED" | "VERIFIED";

export interface Proposal {
  id: string;
  title: string;
  targetType: string;
  targetId: string;
  changeType: "CREATE" | "UPDATE" | "DELETE";
  description: string;
  proposedBy: string;
  payload: Record<string, any>;
  status: ProposalStatus;
  reviewer?: string;
  reviewComment?: string;
  createdAt: string;
  updatedAt: string;
  submittedAt?: string;
  reviewedAt?: string;
}

export interface CreateProposalDTO {
  title: string;
  /**
   * 变更目标本体（对象类型 id）。
   * 仅作 UI 归属展示与列表过滤使用；后端 proposal_type 由 proposalType 承载，
   * 不再从 targetType 兜底解析（历史契约错位已修正）。
   */
  targetType: string;
  /**
   * 提案类型（后端 ecos_ontology_proposals.proposal_type）。
   * 取值 UPDATE_ENTITY / CREATE_ENTITY / ADD_PROPERTY / MODIFY_PROPERTY / DELETE_PROPERTY / ADD_RELATIONSHIP。
   */
  proposalType: string;
  /** 目标实体 id（后端 target_entity） */
  targetEntity?: string;
  /** 本体 id（写入 payload，执行时定位实体所属本体） */
  ontologyId?: string;
  /** 业务域编码（后端 domain_code；缺省时后端回退 default） */
  domainCode?: string;
  changeType?: "CREATE" | "UPDATE" | "DELETE";
  payload?: Record<string, any>;
  description?: string;
  /** 提案人 — 后端以登录态为准，此字段仅作降级兜底 */
  proposedBy?: string;
}

export interface UpdateProposalDTO {
  title?: string;
  targetType?: string;
  targetId?: string;
  changeType?: string;
  description?: string;
  proposedBy?: string;
  payload?: Record<string, any>;
}

export interface VerifyProposalResult {
  valid: boolean;
  issues: string[];
  proposal: Proposal;
}

export interface ReviewProposalDTO {
  reviewer?: string;
  reviewComment?: string;
}

// ================================================================
// 数据血缘 (Lineage) — T2.5
// ================================================================

export interface LineageEdge {
  id: string;
  source: string;
  target: string;
  lineageType: "DERIVED" | "COPIED" | "TRANSFORMED";
  transform: string;
  description: string;
  createdAt: string;
  updatedAt: string;
}

export interface CreateLineageDTO {
  source: string;
  target: string;
  lineageType?: string;
  transform?: string;
  description?: string;
}

export interface UpdateLineageDTO {
  source?: string;
  target?: string;
  lineageType?: string;
  transform?: string;
  description?: string;
}

export interface LineageGraph {
  nodes: Array<{ id: string }>;
  edges: Array<{ id: string; source: string; target: string; lineageType: string }>;
}

export interface LineageTraceResult {
  nodeId: string;
  upstream: string[];
  downstream: string[];
}

export interface LineageImpactResult {
  rootObject: string;
  impactedObjects: Array<{ id: string; type: string; path: string[] }>;
  depth: number;
}

export interface ParseLineageResult {
  format: string;
  parsed: boolean;
  nodesCount: number;
  edgesCount: number;
}
