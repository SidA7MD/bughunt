import type { ReactNode } from 'react';

/**
 * A chat message as text (frontend guide section 5.2): fenced code as a code block, inline backticks as code, and
 * nothing else. React escapes every string: no HTML, no links, no Markdown beyond code. Direction per message.
 */
export const MessageText = ({ text, lang }: { text: string; lang?: string }) => (
  <div dir="auto" lang={lang} className="whitespace-pre-wrap break-words">
    {blocks(text)}
  </div>
);

const FENCE = /```[^\n]*\n?([\s\S]*?)```/g;

const blocks = (text: string): ReactNode[] => {
  const out: ReactNode[] = [];
  let last = 0;
  for (const match of text.matchAll(FENCE)) {
    if (match.index > last) {
      out.push(...inline(text.slice(last, match.index), out.length));
    }
    out.push(
      <pre
        key={`b${out.length}`}
        dir="ltr"
        className="my-2 overflow-x-auto rounded-[8px] bg-paper p-3 font-mono text-[14px]"
      >
        <code>{(match[1] ?? '').replace(/\n$/, '')}</code>
      </pre>,
    );
    last = match.index + match[0].length;
  }
  if (last < text.length) {
    out.push(...inline(text.slice(last), out.length));
  }
  return out;
};

const inline = (text: string, offset: number): ReactNode[] =>
  text.split(/(`[^`\n]+`)/).map((part, index) =>
    part.startsWith('`') && part.endsWith('`') && part.length > 2 ? (
      <code key={`i${offset}-${index}`} dir="ltr" className="rounded bg-paper px-1 font-mono text-[14px]">
        {part.slice(1, -1)}
      </code>
    ) : (
      part
    ),
  );
