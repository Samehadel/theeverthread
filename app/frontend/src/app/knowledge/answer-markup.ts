import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, input } from '@angular/core';
import { hljs } from './code-highlighting';

type InlinePart = {
  kind: 'text' | 'strong' | 'emphasis' | 'code';
  text: string;
};

type Block =
  | { kind: 'code'; language: string; html: string }
  | { kind: 'quote' | 'text'; parts: InlinePart[] };

function inlineParts(text: string): InlinePart[] {
  const parts: InlinePart[] = [];
  let offset = 0;
  const markup = /`([^`\n]+)`|\*\*([^*\n]+)\*\*|__([^_\n]+)__|\*([^*\n]+)\*/g;

  for (const match of text.matchAll(markup)) {
    if (match.index > offset) {
      parts.push({ kind: 'text', text: text.slice(offset, match.index) });
    }
    if (match[1]) parts.push({ kind: 'code', text: match[1] });
    else if (match[2] || match[3]) {
      parts.push({ kind: 'strong', text: match[2] ?? match[3] });
    } else parts.push({ kind: 'emphasis', text: match[4] });
    offset = match.index + match[0].length;
  }

  if (offset < text.length)
    parts.push({ kind: 'text', text: text.slice(offset) });
  return parts;
}

const fence = /^ {0,3}(`{3,}|~{3,})[ \t]*([\w+#.-]*)[ \t]*$/;

function answerBlocks(answer: string): Block[] {
  const lines = answer.replace(/\r\n?/g, '\n').trim().split('\n');
  const firstFence = fence.exec(lines[0]);
  const nextFence = lines
    .slice(1)
    .map((line) => fence.exec(line))
    .find(Boolean);
  // Models sometimes wrap the whole response in Markdown, including its real code fences.
  if (
    firstFence &&
    (/^(markdown|md)$/i.test(firstFence[2]) ||
      (!firstFence[2] && Boolean(nextFence?.[2])))
  ) {
    lines.shift();
  }

  const blocks: Block[] = [];
  let codeFence: RegExpExecArray | null = null;
  let blockKind: 'quote' | 'text' = 'text';
  let buffer: string[] = [];

  function flush() {
    if (codeFence) {
      if (buffer.length && buffer.some((line) => line.trim())) {
        const tag = codeFence[2].toLowerCase();
        const language = tag && hljs.getLanguage(tag) ? tag : 'plaintext';
        const html = hljs.highlight(buffer.join('\n'), { language }).value;
        blocks.push({ kind: 'code', language, html });
      }
    } else if (buffer.length) {
      blocks.push({ kind: blockKind, parts: inlineParts(buffer.join('\n')) });
    }
    buffer = [];
  }

  for (const line of lines) {
    const marker = fence.exec(line);
    if (codeFence) {
      if (
        marker &&
        !marker[2] &&
        marker[1][0] === codeFence[1][0] &&
        marker[1].length >= codeFence[1].length
      ) {
        flush();
        codeFence = null;
      } else buffer.push(line);
    } else if (marker) {
      flush();
      codeFence = marker;
    } else if (!line.trim()) {
      flush();
    } else {
      const quote = /^ {0,3}>[ \t]?/.exec(line);
      const kind = quote ? 'quote' : 'text';
      if (kind !== blockKind) flush();
      blockKind = kind;
      buffer.push(quote ? line.slice(quote[0].length) : line);
    }
  }

  flush();
  return blocks;
}

@Component({
  selector: 'app-answer-markup',
  imports: [NgTemplateOutlet],
  template: `
    <ng-template #inline let-parts>
      @for (part of parts; track $index) {
        @switch (part.kind) {
          @case ('strong') {
            <strong>{{ part.text }}</strong>
          }
          @case ('emphasis') {
            <em>{{ part.text }}</em>
          }
          @case ('code') {
            <code>{{ part.text }}</code>
          }
          @default {
            {{ part.text }}
          }
        }
      }
    </ng-template>
    @for (block of blocks(); track $index) {
      @switch (block.kind) {
        @case ('code') {
          <figure class="knowledge-code">
            <figcaption>{{ block.language }}</figcaption>
            <pre><code class="hljs" [innerHTML]="block.html"></code></pre>
          </figure>
        }
        @case ('quote') {
          <blockquote class="knowledge-answer-text">
            <ng-container
              *ngTemplateOutlet="inline; context: { $implicit: block.parts }"
            />
          </blockquote>
        }
        @default {
          <p class="knowledge-answer-text">
            <ng-container
              *ngTemplateOutlet="inline; context: { $implicit: block.parts }"
            />
          </p>
        }
      }
    }
  `,
})
export class AnswerMarkup {
  readonly text = input.required<string>();
  readonly blocks = computed(() => answerBlocks(this.text()));
}
