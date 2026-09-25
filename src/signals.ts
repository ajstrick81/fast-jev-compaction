import type { Message, ToolCall } from './types.js';

/**
 * Deterministic per-call signals computed in code, for the judgments Jev is
 * documented to be weak at (string identity, counting, hex values): whether a
 * later call re-did the same thing, and whether later text reused values that
 * first appeared in this call's output. Only the transcript being compacted is
 * read; nothing here leaves the machine.
 */
export interface CallSignals {
  /** 1 when a later call re-ran the same target (re-read, re-ran command); 0.5 when it edited it. */
  superseded: number;
  /** 0..1: how many values first seen in this result were reused later (3+ saturates). */
  cited: number;
}

const READ_TOOLS = new Set(['Read', 'NotebookRead']);
const WRITE_TOOLS = new Set(['Write', 'NotebookEdit']);
const EDIT_TOOLS = new Set(['Edit', 'MultiEdit']);
const SHELL_TOOLS = new Set(['Bash', 'PowerShell']);

/**
 * Distinctive tokens: hex values (addresses, offsets, hashes), and identifiers
 * long enough, or mixed enough, not to be common words (class/method names,
 * paths, package ids). Case-sensitive on purpose.
 */
const TOKEN = /0x[0-9a-fA-F]{4,}|\b[0-9a-f]{7,40}\b|[A-Za-z_$][\w$]*(?:[./:\\-][\w$]+)+|[A-Za-z_$][\w$]{9,}/g;
const MAX_TOKENS_PER_RESULT = 400;

function distinctive(text: string): Set<string> {
  const tokens = new Set<string>();
  for (const [token] of text.matchAll(TOKEN)) {
    // Plain long lowercase words ("configuration") are prose, not identifiers.
    if (/^[a-z]+$/.test(token)) continue;
    tokens.add(token);
    if (tokens.size >= MAX_TOKENS_PER_RESULT) break;
  }
  return tokens;
}

function normalizePath(value: unknown): string | undefined {
  if (typeof value !== 'string' || value.length === 0) return undefined;
  return value.replace(/\\/g, '/').replace(/\/+/g, '/').toLowerCase();
}

function normalizeCommand(value: unknown): string | undefined {
  if (typeof value !== 'string' || value.length === 0) return undefined;
  return value.replace(/\s+/g, ' ').trim();
}

/** What a call acted on, and how: `read`, `write`, `edit` or `run`. */
function target(call: Pick<ToolCall, 'tool' | 'input'>): { key: string; kind: string } | undefined {
  const input = call.input;
  const path = normalizePath(input['file_path'] ?? input['notebook_path'] ?? input['path']);
  if (READ_TOOLS.has(call.tool) && path) return { key: `file:${path}`, kind: 'read' };
  if (WRITE_TOOLS.has(call.tool) && path) return { key: `file:${path}`, kind: 'write' };
  if (EDIT_TOOLS.has(call.tool) && path) return { key: `file:${path}`, kind: 'edit' };
  if (SHELL_TOOLS.has(call.tool)) {
    const command = normalizeCommand(input['command']);
    if (command) return { key: `cmd:${command}`, kind: 'run' };
  }
  if (call.tool === 'Grep' || call.tool === 'Glob') {
    const pattern = typeof input['pattern'] === 'string' ? input['pattern'] : '';
    return { key: `${call.tool}:${pattern}:${path ?? ''}`, kind: 'run' };
  }
  return undefined;
}

function resultText(messages: readonly Message[], call: ToolCall): string {
  const message = messages[call.resultIndex];
  const result = message?.toolResults?.find((r) => r.tool_use_id === call.tool_use_id);
  if (result) return result.text;
  const use = messages[call.callIndex]?.toolUses.find((t) => t.tool_use_id === call.tool_use_id);
  return use?.text ?? '';
}

/** Assistant text and tool inputs of one message: what "using a value" looks like. */
function usageText(message: Message): string {
  if (message.role !== 'assistant') return '';
  const parts = [message.text];
  for (const tool of message.toolUses) {
    try {
      parts.push(JSON.stringify(tool.input));
    } catch {
      // Unserialisable input: nothing to match against.
    }
  }
  return parts.join('\n');
}

export function computeSignals(
  messages: readonly Message[],
  calls: readonly ToolCall[],
): Map<string, CallSignals> {
  const signals = new Map<string, CallSignals>();
  const targets = calls.map((call) => target(call));

  // Tokens already present before a result arrived are not "first seen" there.
  const seenBefore: Set<string>[] = [];
  const running = new Set<string>();
  messages.forEach((message, index) => {
    seenBefore[index] = new Set(running);
    for (const token of distinctive(usageText(message) || message.text)) running.add(token);
    for (const result of message.toolResults ?? []) {
      for (const token of distinctive(result.text)) running.add(token);
    }
  });
  const laterUsage = messages.map(usageText);

  calls.forEach((call, i) => {
    let superseded = 0;
    const own = targets[i];
    if (own) {
      for (let j = i + 1; j < calls.length; j++) {
        const other = targets[j];
        if (!other || other.key !== own.key) continue;
        if (own.kind === 'read' && other.kind === 'edit') superseded = Math.max(superseded, 0.5);
        else superseded = 1;
        if (superseded === 1) break;
      }
    }

    const before = seenBefore[call.resultIndex] ?? new Set<string>();
    let inputText = '';
    try {
      inputText = JSON.stringify(call.input);
    } catch {
      inputText = '';
    }
    const novel = [...distinctive(resultText(messages, call))].filter(
      (token) => !before.has(token) && !inputText.includes(token),
    );
    let reused = 0;
    if (novel.length > 0) {
      const later = laterUsage.slice(call.resultIndex + 1).join('\n');
      for (const token of novel) {
        if (later.includes(token)) reused++;
        if (reused >= 3) break;
      }
    }
    signals.set(call.id, { superseded, cited: Math.min(1, reused / 3) });
  });
  return signals;
}
