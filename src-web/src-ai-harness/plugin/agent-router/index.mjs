import { randomUUID, timingSafeEqual } from 'node:crypto';
import {
  AssistantStreamAccumulator,
  createAssistantMessage,
  createToolResultMessage,
  createUserMessage,
} from '@deepseek-ai/dsh-llm';

export const name = 'omix-agent-router';
export const inject = [
  'webServer',
  'sessionController',
  'workspaceController',
  'workspaceRegistry',
  'agentDefaultModel',
  'tools',
];

const EFFORT_LABELS = {
  low: '轻度',
  medium: '中等',
  high: '高',
  xhigh: '极高',
  max: 'Ultra',
};

function safeTokenMatch(actual, expected) {
  if (typeof actual !== 'string' || typeof expected !== 'string' || !expected) return false;
  const a = Buffer.from(actual, 'utf8');
  const b = Buffer.from(expected, 'utf8');
  return a.length === b.length && timingSafeEqual(a, b);
}

async function readJsonBody(req, limit = 1048576) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    if (size > limit) throw new Error('Request body exceeds 1 MiB');
    chunks.push(chunk);
  }
  const raw = Buffer.concat(chunks).toString('utf8').trim();
  return raw ? JSON.parse(raw) : {};
}

function sendJson(res, status, payload) {
  const body = Buffer.from(JSON.stringify(payload), 'utf8');
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Content-Length': String(body.length),
  });
  res.end(body);
}

function extractTextFromContent(content) {
  if (!Array.isArray(content)) return '';
  return content
    .filter(part => part && part.type === 'text' && typeof part.text === 'string')
    .map(part => part.text)
    .join('\n');
}

function extractTitle(item) {
  const raw = item?.projections?.values?.title;
  if (typeof raw === 'string' && raw.trim()) return raw.trim();
  if (raw && typeof raw === 'object') {
    if (typeof raw.title === 'string' && raw.title.trim()) return raw.title.trim();
    if (typeof raw.text === 'string' && raw.text.trim()) return raw.text.trim();
  }
  const id = String(item?.sessionId ?? '');
  return id.length > 20 ? id.slice(0, 20) : id;
}

function truncate(text, max) {
  const str = String(text ?? '');
  return str.length <= max ? str : str.slice(0, max) + '…';
}

function formatToolResultText(message) {
  const content = message?.content;
  if (typeof content === 'string') return content;
  if (Array.isArray(content)) {
    return content
      .map(block => {
        if (block?.type === 'text') return block.text ?? '';
        if (block?.type === 'image') return '[image]';
        return JSON.stringify(block);
      })
      .join('\n');
  }
  return '';
}

export function projectHistoryEvents(records) {
  const messages = [];
  const callIndexById = new Map();
  if (!Array.isArray(records)) return messages;

  for (const record of records) {
    const event = record?.event ?? record;
    if (!event || typeof event !== 'object') continue;
    switch (event.type) {
      case 'user/message': {
        const sourceKind = event.data?.source?.kind;
        if (sourceKind && sourceKind !== 'user' && sourceKind !== 'retry') break;
        const text = extractTextFromContent(event.data?.content);
        if (text) messages.push({ role: 'user', text, error: false });
        break;
      }
      case 'assistant/message': {
        const blocks = event.data?.message?.content ?? [];
        for (const block of blocks) {
          if (block?.type === 'reasoning' && block.text) {
            messages.push({ role: 'thinking', text: block.text, error: false, meta: '1' });
          } else if (block?.type === 'text' && block.text) {
            messages.push({ role: 'assistant', text: block.text, error: false });
          } else if (block?.type === 'tool-call') {
            const name = block.name ?? '?';
            const args = typeof block.arguments === 'string' ? block.arguments : JSON.stringify(block.arguments ?? {});
            const head = `${name}(${truncate(args.replace(/\n/g, ' '), 120)})`;
            const idx = messages.length;
            messages.push({
              role: 'call',
              text: head,
              error: false,
              meta: (name === 'update_plan' || name === 'todo_write') ? args : null,
              callName: name,
              callArgs: args,
              callResult: null,
            });
            if (block.id) callIndexById.set(block.id, idx);
          }
        }
        break;
      }
      case 'tool/call': {
        const callId = event.data?.callId;
        if (callId && callIndexById.has(callId)) break;
        const name = event.data?.name ?? '?';
        const args = event.data?.arguments ?? '{}';
        const head = `${name}(${truncate(String(args).replace(/\n/g, ' '), 120)})`;
        const idx = messages.length;
        messages.push({
          role: 'call',
          text: head,
          error: false,
          meta: (name === 'update_plan' || name === 'todo_write') ? args : null,
          callName: name,
          callArgs: args,
          callResult: null,
        });
        if (callId) callIndexById.set(callId, idx);
        break;
      }
      case 'tool/result': {
        const msg = event.data?.message;
        const callId = msg?.toolCallId ?? msg?.source?.callId;
        const resultText = formatToolResultText(msg);
        const isError = Boolean(msg?.isError || event.data?.error);
        if (callId && callIndexById.has(callId)) {
          const idx = callIndexById.get(callId);
          const prev = messages[idx];
          prev.text = `${prev.callName}(${truncate(String(prev.callArgs ?? '{}').replace(/\n/g, ' '), 120)}) → ${truncate(resultText.replace(/\n/g, ' '), 160)}`;
          prev.error = isError;
          prev.callResult = resultText;
        }
        break;
      }
      case 'todo/write': {
        const todos = event.data?.todos;
        if (Array.isArray(todos)) {
          const plan = todos.map(t => ({ step: t.content ?? t.step ?? '', status: t.status ?? 'pending' }));
          const args = JSON.stringify({ plan });
          messages.push({
            role: 'call',
            text: `update_plan(${truncate(args, 120)})`,
            error: false,
            meta: args,
            callName: 'update_plan',
            callArgs: args,
            callResult: null,
          });
        }
        break;
      }
      case 'turn/end': {
        if (event.data?.reason?.kind === 'error' && event.data?.reason?.error?.message) {
          messages.push({ role: 'assistant', text: event.data.reason.error.message, error: true });
        }
        break;
      }
      default:
        break;
    }
  }
  return messages;
}

export function buildCodexModelCatalog(codexState) {
  const efforts = (codexState?.efforts ?? ['low', 'medium', 'high', 'xhigh', 'max']).map(id => ({
    id,
    name: EFFORT_LABELS[id] ?? id,
  }));
  const defaultEffort = codexState?.effort ?? codexState?.defaultEffort ?? 'high';
  const rawModels = Array.isArray(codexState?.models) ? codexState.models : [];
  const models = rawModels.map(m => ({
    id: m.id,
    name: m.name ?? m.id,
    reasoning: { efforts, defaultEffort },
  }));
  const selectedModel = codexState?.selectedModel || models[0]?.id || 'gpt-6.1-sol';
  if (models.length === 0) {
    models.push({ id: selectedModel, name: selectedModel, reasoning: { efforts, defaultEffort } });
  }
  const providerLabel = `Codex Agent · ${codexState?.providerName ?? 'Codex'}`;
  return {
    default: {
      provider: 'codex-agent',
      model: selectedModel,
      reasoningEffort: defaultEffort,
    },
    routableProviders: ['codex-agent'],
    groups: [
      {
        id: 'codex-agent',
        name: providerLabel,
        models,
      },
    ],
    failures: [],
  };
}

export function createBridgeHelper(endpoint, token, fetcher = fetch) {
  const configured = Boolean(/^http:\/\/127\.0\.0\.1:\d+$/.test(endpoint ?? '') && token);
  async function request(path, { method = 'GET', body, signal } = {}) {
    if (!configured) throw new Error('Omix bridge unavailable');
    const response = await fetcher(endpoint + path, {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(15000)]) : AbortSignal.timeout(15000),
    });
    if (!response.ok) throw new Error(`Bridge HTTP ${response.status}`);
    const data = await response.json();
    if (data?.ok === false) throw new Error(data.error || 'Bridge request failed');
    return data;
  }

  async function openStream(path, { body, signal } = {}) {
    if (!configured) throw new Error('Omix bridge unavailable');
    const response = await fetcher(endpoint + path, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify(body),
      signal,
    });
    if (!response.ok) throw new Error(`Bridge stream HTTP ${response.status}`);
    return response;
  }

  return { configured, request, openStream };
}

export async function apply(ctx, config = {}) {
  const bridgeEndpoint = config?.bridgeEndpoint ?? process.env.OMIX_AI_BRIDGE ?? '';
  const bridgeToken = config?.bridgeToken ?? process.env.OMIX_AI_TOKEN ?? '';
  const bridge = createBridgeHelper(bridgeEndpoint, bridgeToken, config?.fetcher);
  const defaultWorkspacePath = config?.workspacePath ?? process.env.OMIX_AI_WORKSPACE ?? '';

  let cachedState = { activeBackend: 'harness', activeFrontend: 'harness', codex: null };
  let cachedStateAt = 0;

  async function fetchAgentState(force = false) {
    if (!bridge.configured) return cachedState;
    const now = Date.now();
    if (!force && now - cachedStateAt < 350) return cachedState;
    try {
      const next = await bridge.request('/v2/agent/state');
      if (next && typeof next.activeBackend === 'string') {
        cachedState = next;
        cachedStateAt = now;
      }
    } catch {
      // Keep default/last state (also keeps smoke fixtures working when /v2/agent/state is absent).
    }
    return cachedState;
  }

  const sc = ctx.sessionController;
  const origList = sc.list.bind(sc);
  const origCreate = sc.create.bind(sc);
  const origModelCatalog = sc.modelCatalog.bind(sc);
  const origSelectModel = sc.selectModel.bind(sc);
  const origPrompt = sc.prompt.bind(sc);
  const origCancel = sc.cancel.bind(sc);
  const origRename = sc.rename.bind(sc);
  const origEvents = sc.events.bind(sc);
  const origFollow = sc.follow.bind(sc);
  const origState = sc.state.bind(sc);

  const activeCodexTurns = new Map();
  let attemptCounter = 0;

  function resolveDefaultWorkspaceId() {
    const list = ctx.workspaceRegistry?.list?.() ?? [];
    if (defaultWorkspacePath) {
      const exact = list.find(w => w.path === defaultWorkspacePath);
      if (exact) return exact.id;
    }
    return list[0]?.id;
  }

  function nextTurnNumber(session) {
    let maxTurn = 0;
    const events = typeof session.snapshotEvents === 'function'
      ? session.snapshotEvents()
      : (session.events ?? []);
    for (let i = events.length - 1; i >= 0; i--) {
      if (events[i]?.type === 'turn/start' && typeof events[i].data?.turn === 'number') {
        maxTurn = events[i].data.turn;
        break;
      }
    }
    return maxTurn + 1;
  }

  function latestCodexSelection(session) {
    const events = typeof session.snapshotEvents === 'function'
      ? session.snapshotEvents()
      : (session.events ?? []);
    for (let i = events.length - 1; i >= 0; i--) {
      const ev = events[i];
      if (ev?.type === 'model/selection' && ev.data?.provider === 'codex-agent') {
        return ev.data;
      }
    }
    return null;
  }

  async function runCodexTurnOnSession(sessionId, promptReq, codexState) {
    const resolved = await sc.resolveAgent(sessionId);
    if ('error' in resolved) throw resolved.error;
    const agent = resolved.agent;
    const text = extractTextFromContent(promptReq.content);
    const sessionSelection = latestCodexSelection(agent.session);
    const model = codexState?.selectedModel ?? sessionSelection?.model ?? 'gpt-6.1-sol';
    const effort = codexState?.effort ?? sessionSelection?.reasoningEffort ?? 'high';
    const abortController = new AbortController();
    let bridgeTurnId = null;

    const handle = {
      cancel: () => {
        abortController.abort();
        if (bridgeTurnId) {
          void bridge.request(`/v2/agent/codex/turns/${encodeURIComponent(bridgeTurnId)}`, { method: 'DELETE' }).catch(() => {});
        }
      },
    };
    activeCodexTurns.set(sessionId, handle);

    const run = async () => {
      ctx.emit('api-session/status', sessionId, true);
      const session = agent.session;
      const turn = nextTurnNumber(session);
      let step = 1;
      let turnEndReason = { kind: 'completed' };
      let stepOpen = false;
      let attemptId = null;
      let attemptRevision = 0;
      let chunkIndex = 0;
      let blockIndex = -1;
      let currentBlockType = null;
      let accumulator = null;
      let thinkingBuf = '';
      let textBuf = '';
      let pendingToolCalls = [];

      const emitStream = frame => {
        ctx.emit('agent/assistant-stream', { agent, frame });
      };

      const startAttempt = () => {
        if (attemptId !== null) return;
        attemptId = `${sessionId}:codex-${++attemptCounter}`;
        attemptRevision = 0;
        chunkIndex = 0;
        blockIndex = -1;
        currentBlockType = null;
        accumulator = new AssistantStreamAccumulator();
        emitStream({ type: 'start', attemptId, revision: ++attemptRevision, turn, step });
      };

      const pushChunk = chunk => {
        startAttempt();
        const timed = accumulator.push({ time: Date.now(), chunk });
        emitStream({
          type: 'chunk',
          attemptId,
          revision: ++attemptRevision,
          index: chunkIndex++,
          time: timed.time,
          chunk: timed.chunk,
        });
      };

      const closeActiveBlock = () => {
        if (currentBlockType === 'reasoning') {
          pushChunk({ type: 'block-end', index: blockIndex, block: { type: 'reasoning', text: thinkingBuf } });
        } else if (currentBlockType === 'text') {
          pushChunk({ type: 'block-end', index: blockIndex, block: { type: 'text', text: textBuf } });
        }
        currentBlockType = null;
      };

      const openBlock = blockType => {
        if (currentBlockType === blockType) return;
        closeActiveBlock();
        startAttempt();
        blockIndex += 1;
        currentBlockType = blockType;
        pushChunk({ type: 'block-start', index: blockIndex, blockType });
      };

      const resetAttemptState = () => {
        attemptId = null;
        attemptRevision = 0;
        chunkIndex = 0;
        blockIndex = -1;
        currentBlockType = null;
        accumulator = null;
        thinkingBuf = '';
        textBuf = '';
        pendingToolCalls = [];
      };

      const abandonAttempt = () => {
        if (attemptId !== null) {
          emitStream({
            type: 'end',
            attemptId,
            revision: ++attemptRevision,
            index: chunkIndex,
            outcome: { kind: 'abandoned' },
          });
        }
        resetAttemptState();
      };

      const commitAssistantMessage = (interrupted = false) => {
        const blocks = [];
        if (thinkingBuf) blocks.push({ type: 'reasoning', text: thinkingBuf });
        if (textBuf) blocks.push({ type: 'text', text: textBuf });
        for (const tc of pendingToolCalls) {
          blocks.push({ type: 'tool-call', id: tc.id, name: tc.name, arguments: tc.arguments });
        }
        if (blocks.length === 0) {
          abandonAttempt();
          return;
        }
        closeActiveBlock();
        pushChunk({ type: 'finish', reason: { kind: pendingToolCalls.length > 0 ? 'tool-calls' : 'stop' } });
        const message = createAssistantMessage({
          content: blocks,
          source: { provider: 'codex-agent', model },
        });
        const stream = accumulator ? accumulator.snapshot() : [];
        const appended = session.append('assistant/message', {
          turn,
          step,
          message,
          stream,
          ...(interrupted ? { interrupted: true } : {}),
        }, { surfaceOp: 'append' });
        if (attemptId !== null) {
          emitStream({
            type: 'end',
            attemptId,
            revision: ++attemptRevision,
            index: chunkIndex,
            outcome: { kind: 'committed', eventType: 'assistant/message', seq: appended.seq },
          });
        }
        resetAttemptState();
      };

      try {
        session.append('turn/start', { turn });
        session.append('step/start', { turn, step });
        stepOpen = true;
        const userMessage = createUserMessage({
          content: [{ type: 'text', text }],
          source: { kind: 'user', ...(promptReq.requestId ? { rpcId: promptReq.requestId } : {}) },
        });
        session.append('user/message', userMessage, { surfaceOp: 'append' });

        const response = await bridge.openStream('/v2/agent/codex/turns', {
          body: { sessionId, text, model, effort },
          signal: abortController.signal,
        });
        const reader = response.body.getReader();
        const decoder = new TextDecoder();
        let buffer = '';

        while (true) {
          const { done, value } = await reader.read();
          if (done) break;
          buffer += decoder.decode(value, { stream: true });
          let newline;
          while ((newline = buffer.indexOf('\n')) >= 0) {
            const line = buffer.slice(0, newline).trim();
            buffer = buffer.slice(newline + 1);
            if (!line) continue;
            let ev;
            try { ev = JSON.parse(line); } catch { continue; }
            switch (ev.type) {
              case 'turn_started':
                bridgeTurnId = ev.turnId;
                break;
              case 'thinking_start':
                openBlock('reasoning');
                break;
              case 'thinking_delta':
                if (ev.delta) {
                  openBlock('reasoning');
                  thinkingBuf += ev.delta;
                  pushChunk({ type: 'reasoning-delta', index: blockIndex, text: ev.delta });
                }
                break;
              case 'thinking_end':
                if (currentBlockType === 'reasoning') closeActiveBlock();
                break;
              case 'text_delta':
                if (ev.delta) {
                  openBlock('text');
                  textBuf += ev.delta;
                  pushChunk({ type: 'text-delta', index: blockIndex, text: ev.delta });
                }
                break;
              case 'tool_call': {
                const callId = ev.callId || `codex_${randomUUID()}`;
                const toolName = ev.name || 'tool';
                const args = ev.arguments || '{}';
                closeActiveBlock();
                startAttempt();
                blockIndex += 1;
                pushChunk({ type: 'block-start', index: blockIndex, blockType: 'tool-call' });
                pushChunk({ type: 'tool-call-delta', index: blockIndex, id: callId, name: toolName, argumentsDelta: args });
                pushChunk({
                  type: 'block-end',
                  index: blockIndex,
                  block: { type: 'tool-call', id: callId, name: toolName, arguments: args },
                });
                pendingToolCalls.push({ id: callId, name: toolName, arguments: args });
                commitAssistantMessage(false);
                session.append('tool/call', { turn, step, callId, name: toolName, arguments: args });
                break;
              }
              case 'tool_result': {
                const callId = ev.callId || 'codex_call';
                const toolMsg = createToolResultMessage({
                  callId,
                  content: [{ type: 'text', text: String(ev.result ?? '') }],
                  isError: Boolean(ev.isError),
                });
                session.append('tool/result', { turn, step, message: toolMsg }, { surfaceOp: 'append' });
                if (stepOpen) {
                  session.append('step/end', { turn, step });
                  step++;
                  session.append('step/start', { turn, step });
                }
                break;
              }
              case 'plan_update': {
                try {
                  const parsed = JSON.parse(ev.arguments || '{}');
                  if (Array.isArray(parsed.plan)) {
                    session.append('todo/write', {
                      todos: parsed.plan.map(item => ({
                        content: String(item.step ?? ''),
                        status: item.status === 'completed' || item.status === 'in_progress' ? item.status : 'pending',
                      })),
                    });
                  }
                } catch {
                  // Ignore malformed plan JSON
                }
                break;
              }
              case 'error':
                turnEndReason = { kind: 'error', error: { message: String(ev.message ?? 'Codex Agent 错误'), code: 'CODEX_AGENT_ERROR' } };
                break;
              case 'done':
                if (ev.cancelled) turnEndReason = { kind: 'aborted', reason: { kind: 'user' } };
                else if (ev.error) turnEndReason = { kind: 'error', error: { message: String(ev.error), code: 'CODEX_AGENT_ERROR' } };
                break;
              default:
                break;
            }
          }
        }
        commitAssistantMessage(abortController.signal.aborted);
      } catch (error) {
        if (abortController.signal.aborted) {
          commitAssistantMessage(true);
          turnEndReason = { kind: 'aborted', reason: { kind: 'user' } };
        } else {
          abandonAttempt();
          turnEndReason = {
            kind: 'error',
            error: { message: error instanceof Error ? error.message : String(error), code: 'CODEX_AGENT_ERROR' },
          };
        }
      } finally {
        if (attemptId !== null) abandonAttempt();
        if (stepOpen) {
          try { session.append('step/end', { turn, step }); } catch {}
        }
        try { session.append('turn/end', { turn, reason: turnEndReason }); } catch {}
        activeCodexTurns.delete(sessionId);
        ctx.emit('api-session/status', sessionId, false);
      }
    };

    void agent.runMaintenance(async maintSignal => {
      const onAbort = () => handle.cancel();
      maintSignal.addEventListener('abort', onAbort, { once: true });
      try {
        await run();
      } finally {
        maintSignal.removeEventListener('abort', onAbort);
      }
    }).catch(error => {
      activeCodexTurns.delete(sessionId);
      ctx.emit('api-session/status', sessionId, false);
      ctx.emit('api-session/error', sessionId, error instanceof Error ? error.message : String(error));
    });
  }

  // ---- Wrap SessionController so DeepSeek Harness Web UI can drive Codex Agent Backend ----

  sc.modelCatalog = async function () {
    const state = await fetchAgentState();
    if (state.activeBackend === 'codex' && state.codex) {
      return buildCodexModelCatalog(state.codex);
    }
    return origModelCatalog();
  };

  sc.selectModel = async function (request) {
    const state = await fetchAgentState();
    if (state.activeBackend === 'codex' || request?.provider === 'codex-agent') {
      const updated = await bridge.request('/v2/agent/codex/select-model', {
        method: 'POST',
        body: { model: request?.model, effort: request?.reasoningEffort },
      });
      if (updated && typeof updated.activeBackend === 'string') {
        cachedState = updated;
        cachedStateAt = Date.now();
      } else {
        cachedStateAt = 0;
      }
      const resolvedModel = request?.model ?? updated?.codex?.selectedModel ?? state.codex?.selectedModel ?? 'gpt-6.1-sol';
      const resolvedEffort = request?.reasoningEffort ?? updated?.codex?.effort ?? state.codex?.effort;
      const selected = {
        provider: 'codex-agent',
        model: resolvedModel,
        ...(resolvedEffort ? { reasoningEffort: resolvedEffort } : {}),
      };
      if (request?.sessionId && typeof sc.resolveAgent === 'function') {
        try {
          const resolved = await sc.resolveAgent(request.sessionId);
          if (resolved && !('error' in resolved) && resolved.agent?.session) {
            resolved.agent.session.append('model/selection', selected);
          }
        } catch {
          // Best-effort session projection sync for Codex selections
        }
      }
      ctx.emit('llm/adapters-updated');
      return { selected };
    }
    return origSelectModel(request);
  };

  sc.prompt = async function (request, signal) {
    const state = await fetchAgentState(true);
    if (state.activeBackend === 'codex') {
      await runCodexTurnOnSession(request.sessionId, request, state.codex);
      return { accepted: true };
    }
    return origPrompt(request, signal);
  };

  sc.cancel = function (request) {
    const active = activeCodexTurns.get(request?.sessionId);
    if (active) {
      active.cancel();
      return { accepted: true };
    }
    return origCancel(request);
  };

  ctx.effect(() => () => {
    sc.modelCatalog = origModelCatalog;
    sc.selectModel = origSelectModel;
    sc.prompt = origPrompt;
    sc.cancel = origCancel;
    for (const active of activeCodexTurns.values()) active.cancel();
    activeCodexTurns.clear();
  });

  // ---- Browser-authenticated switcher API for Harness Web UI client plugin ----

  const disposeBrowserApi = ctx.webServer.register({
    kind: 'prefix',
    path: '/api/omix-agent',
    auth: 'required',
    async handler(req, res) {
      const target = new URL(req.url ?? '/', 'http://127.0.0.1');
      const sub = target.pathname.slice('/api/omix-agent'.length) || '/';
      try {
        if (req.method === 'GET' && sub === '/state') {
          const state = await fetchAgentState(true);
          sendJson(res, 200, state);
          return;
        }
        if (req.method === 'POST' && sub === '/backend') {
          const body = await readJsonBody(req);
          const next = await bridge.request('/v2/agent/backend', { method: 'POST', body: { backend: body.backend } });
          cachedState = next;
          cachedStateAt = Date.now();
          ctx.emit('llm/adapters-updated');
          sendJson(res, 200, next);
          return;
        }
        if (req.method === 'POST' && sub === '/frontend') {
          const body = await readJsonBody(req);
          const next = await bridge.request('/v2/agent/frontend', {
            method: 'POST',
            body: { frontend: body.frontend, open: body.open !== false },
          });
          cachedState = next;
          cachedStateAt = Date.now();
          sendJson(res, 200, next);
          return;
        }
        sendJson(res, 404, { ok: false, error: 'Unknown route' });
      } catch (error) {
        sendJson(res, 500, { ok: false, error: error instanceof Error ? error.message : String(error) });
      }
    },
  });

  // ---- Bearer-authenticated HTTP + SSE API for Java Frontends -> DeepSeek Harness Backend ----

  const disposeJavaApi = ctx.webServer.register({
    kind: 'prefix',
    path: '/omix-agent/v1',
    auth: 'anonymous',
    async handler(req, res) {
      if (req.headers.origin !== undefined || !safeTokenMatch(req.headers.authorization, `Bearer ${bridgeToken}`)) {
        sendJson(res, 403, { ok: false, error: 'Forbidden' });
        return;
      }
      const target = new URL(req.url ?? '/', 'http://127.0.0.1');
      const sub = target.pathname.slice('/omix-agent/v1'.length) || '/';
      const abort = new AbortController();
      res.once('close', () => abort.abort());

      try {
        if (req.method === 'GET' && sub === '/status') {
          const catalog = await origModelCatalog();
          const state = await fetchAgentState();
          let registeredTools = [];
          try {
            registeredTools = (ctx.tools?.getAll?.() ?? ctx.tools?.list?.() ?? []).map(t => t.name);
          } catch {
            registeredTools = [];
          }
          sendJson(res, 200, {
            ok: true,
            workspaceId: resolveDefaultWorkspaceId() ?? null,
            activeBackend: state.activeBackend,
            activeFrontend: state.activeFrontend,
            catalog,
            tools: registeredTools,
          });
          return;
        }

        if (req.method === 'GET' && sub === '/sessions') {
          const listed = await origList({}, abort.signal);
          const archivedSet = new Set(ctx.workspaceRegistry?.archivedSessionIds ?? []);
          const items = (listed.items ?? [])
            .filter(item => item.origin !== 'subagent')
            .map(item => ({
              id: item.sessionId,
              title: extractTitle(item),
              updatedAt: item.updatedAt ?? Date.now(),
              archived: archivedSet.has(item.sessionId),
              running: Boolean(item.running),
            }));
          sendJson(res, 200, { ok: true, sessions: items });
          return;
        }

        if (req.method === 'POST' && sub === '/sessions') {
          const workspaceId = resolveDefaultWorkspaceId();
          const created = await origCreate(workspaceId ? { workspaceId } : {});
          sendJson(res, 200, { ok: true, sessionId: created.sessionId });
          return;
        }

        async function applyHarnessModelSelection(sessionId, provider, model, rawEffort) {
          const effort = typeof rawEffort === 'string' && rawEffort.trim() && rawEffort !== 'default'
            ? rawEffort.trim()
            : undefined;
          const selection = {
            provider,
            model,
            ...(effort ? { reasoningEffort: effort } : {}),
          };
          const apply = async sel => {
            if (sessionId) {
              await origSelectModel({ sessionId, ...sel });
            } else if (sel.provider && sel.model) {
              await ctx.agentDefaultModel.saveSelection(sel);
            }
          };
          try {
            await apply(selection);
            return selection;
          } catch (error) {
            if (effort) {
              const fallback = { provider, model };
              await apply(fallback);
              return fallback;
            }
            throw error;
          }
        }

        if (req.method === 'POST' && sub === '/model') {
          const body = await readJsonBody(req);
          const selected = await applyHarnessModelSelection(
            body.sessionId,
            body.provider,
            body.model,
            body.reasoningEffort,
          );
          sendJson(res, 200, { ok: true, selected });
          return;
        }

        const sessionMatch = /^\/sessions\/([^/]+)(?:\/(messages|stream|prompt|cancel|rename|archive|unarchive))?$/.exec(sub);
        if (sessionMatch) {
          const sessionId = decodeURIComponent(sessionMatch[1]);
          const action = sessionMatch[2] ?? '';

          if (req.method === 'GET' && action === 'messages') {
            const page = await origEvents({ address: { kind: 'session', sessionId }, maxMessages: 200 }, abort.signal);
            const st = await origState({ sessionId }, abort.signal).catch(() => ({ running: false }));
            sendJson(res, 200, {
              ok: true,
              messages: projectHistoryEvents(page.records),
              running: Boolean(st.running),
            });
            return;
          }

          if (req.method === 'GET' && action === 'stream') {
            res.writeHead(200, {
              'Content-Type': 'text/event-stream; charset=utf-8',
              'Cache-Control': 'no-store',
              Connection: 'keep-alive',
            });
            const emitSse = payload => {
              if (!res.writableEnded) res.write(`data: ${JSON.stringify(payload)}\n\n`);
            };
            const callMetaById = new Map();
            try {
              for await (const frame of origFollow(
                { address: { kind: 'session', sessionId }, maxMessages: 200, assistantStream: true },
                abort.signal,
              )) {
                if (abort.signal.aborted) break;
                if (frame.type === 'snapshot') {
                  const st = await origState({ sessionId }, abort.signal).catch(() => ({ running: false }));
                  emitSse({
                    type: 'snapshot',
                    messages: projectHistoryEvents(frame.records),
                    running: Boolean(st.running),
                  });
                } else if (frame.type === 'event') {
                  const ev = frame.record?.event ?? frame.event;
                  if (!ev) continue;
                  if (ev.type === 'turn/start') {
                    emitSse({ type: 'turn_start' });
                  } else if (ev.type === 'turn/end') {
                    const errMsg = ev.data?.reason?.kind === 'error' ? ev.data?.reason?.error?.message : null;
                    emitSse({ type: 'turn_end', error: errMsg });
                  } else if (ev.type === 'user/message') {
                    const sourceKind = ev.data?.source?.kind;
                    if (!sourceKind || sourceKind === 'user' || sourceKind === 'retry') {
                      const text = extractTextFromContent(ev.data?.content);
                      if (text) emitSse({ type: 'user_message', text });
                    }
                  } else if (ev.type === 'assistant/message') {
                    const blocks = ev.data?.message?.content ?? [];
                    let fullText = '';
                    for (const block of blocks) {
                      if (block?.type === 'text' && block.text) fullText += block.text;
                      else if (block?.type === 'tool-call') {
                        const args = typeof block.arguments === 'string'
                          ? block.arguments : JSON.stringify(block.arguments ?? {});
                        callMetaById.set(block.id, { name: block.name, args });
                        emitSse({ type: 'tool_call', callId: block.id, name: block.name, arguments: args });
                      }
                    }
                    if (fullText) emitSse({ type: 'assistant_message', text: fullText });
                  } else if (ev.type === 'tool/call') {
                    const args = ev.data?.arguments ?? '{}';
                    if (!callMetaById.has(ev.data?.callId)) {
                      callMetaById.set(ev.data?.callId, { name: ev.data?.name, args });
                      emitSse({ type: 'tool_call', callId: ev.data?.callId, name: ev.data?.name, arguments: args });
                    }
                  } else if (ev.type === 'tool/result') {
                    const msg = ev.data?.message;
                    const callId = msg?.toolCallId ?? msg?.source?.callId;
                    const meta = callMetaById.get(callId) ?? { name: 'tool', args: '{}' };
                    emitSse({
                      type: 'tool_result',
                      callId,
                      name: meta.name,
                      arguments: meta.args,
                      result: formatToolResultText(msg),
                      isError: Boolean(msg?.isError || ev.data?.error),
                    });
                  } else if (ev.type === 'todo/write' && Array.isArray(ev.data?.todos)) {
                    const plan = ev.data.todos.map(t => ({ step: t.content ?? '', status: t.status ?? 'pending' }));
                    emitSse({ type: 'plan_update', arguments: JSON.stringify({ plan }) });
                  }
                } else if (frame.type === 'assistant-stream') {
                  const sf = frame.frame;
                  if (sf?.type === 'chunk') {
                    if (sf.chunk?.type === 'reasoning-delta' && sf.chunk.text) {
                      emitSse({ type: 'thinking_delta', delta: sf.chunk.text });
                    } else if (sf.chunk?.type === 'text-delta' && sf.chunk.text) {
                      emitSse({ type: 'text_delta', delta: sf.chunk.text });
                    }
                  }
                }
              }
            } catch (error) {
              if (!abort.signal.aborted) {
                emitSse({ type: 'error', message: error instanceof Error ? error.message : String(error) });
              }
            } finally {
              if (!res.writableEnded) res.end();
            }
            return;
          }

          if (req.method === 'POST' && action === 'prompt') {
            const body = await readJsonBody(req);
            if (body.provider && body.model) {
              await applyHarnessModelSelection(sessionId, body.provider, body.model, body.reasoningEffort);
            }
            const result = await origPrompt({
              sessionId,
              requestId: randomUUID(),
              content: [{ type: 'text', text: String(body.text ?? '') }],
              mode: 'queue',
            }, abort.signal);
            sendJson(res, 200, { ok: true, result });
            return;
          }

          if (req.method === 'POST' && action === 'cancel') {
            const result = origCancel({ sessionId });
            sendJson(res, 200, { ok: true, result });
            return;
          }

          if (req.method === 'POST' && action === 'rename') {
            const body = await readJsonBody(req);
            const result = await origRename({ sessionId, title: String(body.title ?? '') });
            sendJson(res, 200, { ok: true, result });
            return;
          }

          if (req.method === 'POST' && action === 'archive') {
            await ctx.workspaceController.archiveSession({ sessionId, stopActivity: true });
            sendJson(res, 200, { ok: true });
            return;
          }

          if (req.method === 'POST' && action === 'unarchive') {
            await ctx.workspaceController.unarchiveSession({ sessionId });
            sendJson(res, 200, { ok: true });
            return;
          }
        }

        sendJson(res, 404, { ok: false, error: 'Unknown omix-agent route' });
      } catch (error) {
        sendJson(res, 500, { ok: false, error: error instanceof Error ? error.message : String(error) });
      }
    },
  });

  ctx.effect(() => () => {
    disposeBrowserApi();
    disposeJavaApi();
  });
}
