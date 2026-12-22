/**
 * useDirectoryOptions — 属性面板目录下拉数据（2026-12-21 属性面板重构批）。
 *
 * <p>模型目录来自 `models` prop（已由 aiworkbench/index.tsx 加载）；工具/本体对象类型/
 * 本体域从 directoryApi 拉取（一次会话内缓存，面板重开不重复请求）。
 * 拉取失败置 error（面板据此降级为可自由输入的 input + 提示），禁伪装空目录。</p>
 * @license Apache-2.0
 */
import { useEffect, useState } from 'react';
import type { AIPModel } from '../../../types/aiworkbench';
import {
  fetchAgentTools,
  fetchOntologyObjectTypes,
  fetchOntologyDomains,
  type AgentToolCatalogItem,
  type OntologyObjectTypeItem,
  type OntologyDomainItem,
} from '../directoryApi';

export interface OptionItem {
  value: string;
  label: string;
}

export interface DirectoryOptions {
  models: OptionItem[];
  tools: OptionItem[];
  toolCatalog: AgentToolCatalogItem[];
  ontologyObjects: OptionItem[];
  ontologyDomains: OptionItem[];
  loading: boolean;
  error?: string;
}

// 会话级缓存：目录是低频变化数据，面板反复开关不重复请求
let cache: {
  tools?: AgentToolCatalogItem[];
  ontologyObjects?: OntologyObjectTypeItem[];
  ontologyDomains?: OntologyDomainItem[];
} = {};

/** 测试钩子：清缓存（禁生产路径调用）。 */
export function __resetDirectoryCache() {
  cache = {};
}

function toolToOption(t: AgentToolCatalogItem): OptionItem {
  return { value: t.name, label: t.description ? `${t.name} — ${t.description}` : t.name };
}

function objectToOption(o: OntologyObjectTypeItem): OptionItem {
  const label = o.name || o.code || o.id;
  return { value: o.code || o.name || o.id, label };
}

function domainToOption(d: OntologyDomainItem): OptionItem {
  const label = d.name || d.code || d.id;
  return { value: d.code || d.name || d.id, label };
}

export function useDirectoryOptions(models: AIPModel[]): DirectoryOptions {
  const [tools, setTools] = useState<AgentToolCatalogItem[]>(cache.tools ?? []);
  const [objectTypes, setObjectTypes] = useState<OntologyObjectTypeItem[]>(cache.ontologyObjects ?? []);
  const [domains, setDomains] = useState<OntologyDomainItem[]>(cache.ontologyDomains ?? []);
  const [loading, setLoading] = useState(cache.tools == null);
  const [error, setError] = useState<string | undefined>(undefined);

  useEffect(() => {
    let cancelled = false;
    if (cache.tools != null) {
      setLoading(false);
      return () => { cancelled = true; };
    }
    setLoading(true);
    setError(undefined);
    Promise.allSettled([
      fetchAgentTools(),
      fetchOntologyObjectTypes(),
      fetchOntologyDomains(),
    ]).then((results) => {
      if (cancelled) return;
      const errs: string[] = [];
      const [t, o, d] = results;
      if (t.status === 'fulfilled') { cache.tools = t.value; setTools(t.value); } else { errs.push(String(t.reason)); }
      if (o.status === 'fulfilled') { cache.ontologyObjects = o.value; setObjectTypes(o.value); } else { errs.push(String(o.reason)); }
      if (d.status === 'fulfilled') { cache.ontologyDomains = d.value; setDomains(d.value); } else { errs.push(String(d.reason)); }
      setError(errs.length ? errs.join('; ') : undefined);
      setLoading(false);
    });
    return () => { cancelled = true; };
  }, []);

  const modelOptions: OptionItem[] = models
    .map((m) => ({ value: m.id, label: m.displayName || m.name || m.id }))
    .filter((o) => o.value);

  return {
    models: modelOptions,
    tools: tools.map(toolToOption),
    toolCatalog: tools,
    ontologyObjects: objectTypes.map(objectToOption),
    ontologyDomains: domains.map(domainToOption),
    loading,
    error,
  };
}
