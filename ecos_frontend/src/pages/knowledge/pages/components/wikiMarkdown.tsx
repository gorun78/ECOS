/**
 * wikiMarkdown.tsx — Wiki 文档预览的简版 Markdown 渲染（从 WikiPage 抽出，压 800 行上限）。
 *
 * 粗体 + 代码块 + 段落 + @实体 chip 高亮；无 react-markdown 依赖（PRD P2 降级实现）。
 * 主题类全部经 useTheme().styles 注入，0 硬编码色值。
 */
import React from 'react';
import { Tag } from 'lucide-react';
import { useTheme } from '../../../../components/ThemeContext';

type ThemeStyles = ReturnType<typeof useTheme>['styles'];

/** @实体 chips 正则（中/英/数字字符）；PRD §3.2 F6 定义 */
export const ENTITY_REF_RE = /@[\u4e00-\u9fa5A-Za-z0-9_]+/g;

/** 抽取 @xxx 实体 chip（theme-aware 蓝底） */
export function highlightEntityRef(text: string, s: ThemeStyles): React.ReactNode {
  const matches = text.match(ENTITY_REF_RE);
  if (!matches || matches.length === 0) return text;
  const parts: React.ReactNode[] = [];
  let lastIdx = 0;
  for (const m of matches) {
    const startIdx = text.indexOf(m, lastIdx);
    if (startIdx > lastIdx) parts.push(<span key={`t${lastIdx}`}>{text.slice(lastIdx, startIdx)}</span>);
    parts.push(
      <span
        key={`chip${startIdx}`}
        title={m}
        className={`inline-flex items-center gap-0.5 px-1.5 py-0.5 mx-0.5 rounded text-[10px] font-mono font-bold border ${s.infoBg} ${s.infoText} ${s.infoBorder}`}
      >
        <Tag className="w-2.5 h-2.5" />
        {m.slice(1)}
      </span>
    );
    lastIdx = startIdx + m.length;
  }
  if (lastIdx < text.length) parts.push(<span key={`tail`}>{text.slice(lastIdx)}</span>);
  return parts;
}

/** 简版 markdown：粗体 + 代码块 + 段落。无 react-markdown 依赖，降级实现（PRD P2） */
export function renderMarkdownLite(content: string, s: ThemeStyles): React.ReactNode {
  const lines = (content || '').split(/\r?\n/);
  return (
    <div className={`space-y-2 text-xs leading-relaxed ${s.cardText}`}>
      {lines.map((line, i) => {
        const trimmed = line.trim();
        if (trimmed.startsWith('# ')) {
          return <h2 key={i} className={`text-sm font-bold mt-2 ${s.cardText}`}>{trimmed.slice(2)}</h2>;
        }
        if (trimmed.startsWith('## ')) {
          return <h3 key={i} className={`text-xs font-bold mt-2 uppercase tracking-wider ${s.cardTextMuted}`}>{trimmed.slice(3)}</h3>;
        }
        if (trimmed.startsWith('- ')) {
          return <p key={i} className={`pl-3 border-l-2 py-0.5 ${s.inputBorder}`}>{trimmed.slice(2)}</p>;
        }
        if (trimmed === '') return <div key={i} className="h-1" />;
        // Inline: 加粗 + 行内代码 + 换行 chips
        const parts: React.ReactNode[] = [];
        const boldRe = /\*\*(.+?)\*\*/g;
        const codeRe = /`(.+?)`/g;
        let lastIdx = 0;
        let m: RegExpExecArray | null;
        while ((m = boldRe.exec(trimmed)) !== null) {
          if (m.index > lastIdx) parts.push(<span key={`n${i}-${m.index}`}>{highlightEntityRef(trimmed.slice(lastIdx, m.index), s)}</span>);
          parts.push(<strong key={`b${i}-${m.index}`}>{m[1]}</strong>);
          lastIdx = m.index + m[0].length;
        }
        while ((m = codeRe.exec(trimmed)) !== null) {
          if (m.index > lastIdx) parts.push(<span key={`n2${i}-${m.index}`}>{highlightEntityRef(trimmed.slice(lastIdx, m.index), s)}</span>);
          parts.push(<code key={`c${i}-${m.index}`} className={`px-1 py-0.5 font-mono text-[10px] rounded ${s.sidebarBg} ${s.accentText}`}>{m[1]}</code>);
          lastIdx = m.index + m[0].length;
        }
        if (lastIdx < trimmed.length) parts.push(<span key={`tail${i}`}>{highlightEntityRef(trimmed.slice(lastIdx), s)}</span>);
        return <p key={i}>{parts.length > 0 ? parts : trimmed}</p>;
      })}
    </div>
  );
}
