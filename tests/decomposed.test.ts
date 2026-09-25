import { describe, expect, it } from 'vitest';
import {
  batchCalls,
  collectToolCalls,
  combineDecomposed,
  compact,
  questionsFor,
  resolveOptions,
  type JevAsker,
  type JevQuestions,
  type Message,
} from '../src/index.js';
import { computeSignals } from '../src/signals.js';

function message(role: Message['role'], text: string, extra: Partial<Message> = {}): Message {
  return { role, text, toolUses: [], ...extra };
}
function call(id: string, tool: string, input: Record<string, unknown>): Message {
  return message('assistant', '', { toolUses: [{ tool_use_id: id, tool, input }] });
}
function result(id: string, text: string): Message {
  return message('user', '', { toolResults: [{ tool_use_id: id, text }] });
}

function transcript(): Message[] {
  return [
    message('user', 'Find the eval descriptor offset in libnetflix.so.'),
    call('r1', 'Read', { file_path: 'C:\\w\\notes.md' }),
    result('r1', 'old notes'),
    call('g1', 'Bash', { command: 'python resolve_eval.py' }),
    result('g1', 'candidate descriptor @0x03d55448 cb=0x010aa264 in V8EvalBridge'),
    message('assistant', 'The descriptor is at 0x03d55448; its callback is 0x010aa264.'),
    call('r2', 'Read', { file_path: 'C:/w/notes.md' }),
    result('r2', 'new notes'),
    call('e1', 'Edit', { file_path: 'C:/w/notes.md', old_string: 'a', new_string: 'b' }),
    result('e1', 'ok'),
    message('user', 'next'),
  ];
}

describe('code-side signals', () => {
  const messages = transcript();
  const calls = collectToolCalls(messages, 0);
  const signals = computeSignals(messages, calls);
  const byTool = (id: string) => signals.get(calls.find((c) => c.tool_use_id === id)!.id)!;

  it('marks a re-read of the same file (path spelling normalised) as superseded', () => {
    expect(byTool('r1').superseded).toBe(1);
  });
  it('marks a read followed only by an edit as half superseded', () => {
    expect(byTool('r2').superseded).toBe(0.5);
  });
  it('counts values first seen in a result that later assistant text reused', () => {
    expect(byTool('g1').cited).toBeCloseTo(2 / 3);
    expect(byTool('r1').cited).toBe(0);
  });
});

describe('decomposed questions', () => {
  it('asks four atomic nouls per call', () => {
    const [first] = collectToolCalls(transcript(), 0);
    const questions = questionsFor(first!, 'decomposed');
    expect(Object.keys(questions)).toEqual(['task_t1', 'open_t1', 'exact_t1', 'effect_t1']);
    expect(Object.values(questions).every((q) => q.type === 'noul')).toBe(true);
  });

  it('gets the larger request budget unless one is set', () => {
    expect(resolveOptions({ questionMode: 'decomposed' }).maxRequestTokens).toBe(56_000);
    expect(resolveOptions({ questionMode: 'decomposed', maxRequestTokens: 9000 }).maxRequestTokens).toBe(9000);
    expect(resolveOptions({}).questionMode).toBe('broad');
    expect(resolveOptions({}).maxRequestTokens).toBe(30_000);
  });

  it('sizes batches with the decomposed questions', () => {
    const calls = collectToolCalls(transcript(), 0);
    const broad = batchCalls(calls, 0, { maxRequestTokens: 400 });
    const decomposed = batchCalls(calls, 0, { maxRequestTokens: 400, questionMode: 'decomposed' });
    expect(decomposed.length).toBeGreaterThan(broad.length);
  });
});

describe('combineDecomposed', () => {
  const low = { task: 0.1, open: 0.1, exact: 0.1, effect: 0.1 };
  it('keeps a cited, needed result', () => {
    const answer = combineDecomposed({ task: 0.9, open: 0.8, exact: 0.9, effect: 0 }, { superseded: 0, cited: 1 });
    expect(answer.keepResult).toBeGreaterThan(0.8);
  });
  it('drops a superseded result even when Jev leans keep', () => {
    const answer = combineDecomposed({ task: 0.9, open: 0.8, exact: 0.8, effect: 0 }, { superseded: 1, cited: 0 });
    expect(answer.keepResult).toBeLessThan(0.5);
  });
  it('keeps the call of a side effect while its output goes', () => {
    const answer = combineDecomposed({ ...low, effect: 0.95 }, { superseded: 1, cited: 0 });
    expect(answer.keepCall).toBeGreaterThan(0.9);
    expect(answer.keepResult).toBeLessThan(0.2);
  });
  it('exposes the parts for the decision log', () => {
    expect(combineDecomposed(low, { superseded: 0, cited: 0 }).parts).toMatchObject({ exact: 0.1, cited: 0 });
  });
});

describe('compact in decomposed mode', () => {
  it('sends the decomposed questions and applies the combined scores', async () => {
    const seen: string[][] = [];
    const asker: JevAsker = {
      async ask(_state, questions: JevQuestions) {
        seen.push(Object.keys(questions));
        return {
          answers: Object.fromEntries(
            Object.keys(questions).map((name) => [name, { noul: name.startsWith('exact_') ? 0.9 : 0.5 }]),
          ),
        };
      },
    };
    const out = await compact(transcript(), asker, { questionMode: 'decomposed', preserveRecentMessages: 1 });
    expect(seen.flat().some((name) => name.startsWith('effect_'))).toBe(true);
    const r1 = out.decisions.find((d) => d.id === 't1')!;
    expect(r1.action).not.toBe('keep'); // re-read later: superseded
    const g1 = out.decisions.find((d) => d.id === 't2')!;
    expect(g1.action).toBe('keep');
    expect(g1.parts?.['cited']).toBeGreaterThan(0);
  });
});

describe('jevAsker retries', () => {
  it('retries load-shedding statuses, then answers', async () => {
    const { jevAsker } = await import('../hooks/fast-jev.js');
    const statuses = [503, 429, 200];
    const slept: number[] = [];
    const asker = jevAsker(
      async () => {
        const status = statuses.shift()!;
        return { status, ok: status === 200, text: status === 200 ? '{"answers":{"q":{"noul":0.9}}}' : 'busy' };
      },
      'k',
      'm',
      undefined,
      async (ms) => {
        slept.push(ms);
      },
    );
    const response = await asker.ask('s', { q: { type: 'noul', instructions: 'x' } });
    expect(response.answers['q']).toEqual({ noul: 0.9 });
    expect(slept).toEqual([1000, 3000]);
  });

  it('gives up after the last delay and reports the status', async () => {
    const { jevAsker } = await import('../hooks/fast-jev.js');
    const asker = jevAsker(async () => ({ status: 503, ok: false, text: 'busy' }), 'k', 'm', undefined, async () => {});
    await expect(asker.ask('s', {})).rejects.toThrow('503');
  });

  it('does not retry an auth error', async () => {
    const { jevAsker } = await import('../hooks/fast-jev.js');
    let calls = 0;
    const asker = jevAsker(async () => (calls++, { status: 401, ok: false, text: 'no' }), 'k', 'm', undefined, async () => {});
    await expect(asker.ask('s', {})).rejects.toThrow('401');
    expect(calls).toBe(1);
  });
});
