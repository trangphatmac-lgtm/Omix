import test from 'node:test';
import assert from 'node:assert/strict';
import { Readable } from 'node:stream';
import {
  AssistantStreamAccumulator,
  assistantStreamFirstTokenTime,
  expandAssistantStream,
} from '@deepseek-ai/dsh-llm';
import {
  apply,
  buildCodexModelCatalog,
  projectHistoryEvents,
} from '../plugin/agent-router/index.mjs';

function makeMockHttp(method, url, { headers = {}, body } = {}) {
  const payload = body === undefined ? [] : [Buffer.from(typeof body === 'string' ? body : JSON.stringify(body), 'utf8')];
  const req = Readable.from(payload);
  req.method = method;
  req.url = url;
  req.headers = headers;

  const chunks = [];
  const listeners = new Map();
  let statusCode = 200;
  let responseHeaders = {};
  let resolveEnd;
  const ended = new Promise(resolve => { resolveEnd = resolve; });

  const res = {
    writableEnded: false,
    writeHead(status, hdrs = {}) {
      statusCode = status;
      responseHeaders = hdrs;
    },
    write(chunk) {
      chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(String(chunk), 'utf8'));
      return true;
    },
    end(chunk) {
      if (chunk !== undefined) this.write(chunk);
      this.writableEnded = true;
      resolveEnd();
      for (const fn of listeners.get('close') ?? []) fn();
    },
    once(event, fn) {
      if (!listeners.has(event)) listeners.set(event, []);
      listeners.get(event).push(fn);
    },
    get status() { return statusCode; },
    get headers() { return responseHeaders; },
    text() { return Buffer.concat(chunks).toString('utf8'); },
    json() { return JSON.parse(this.text()); },
    ended,
  };
  return { req, res };
}

function createHarnessFixture({ activeBackend = 'harness', bridgeHandler } = {}) {
  const routes = [];
  const emitted = [];
  const appendedEvents = [];
  let seq = 0;
  const archived = new Set();
  const savedSelections = [];
  let origPromptCalls = 0;
  let origCancelCalls = 0;
  let origSelectModelCalls = 0;

  const session = {
    id: 'sess-1',
    snapshotEvents: () => [...appendedEvents],
    append(type, data, opts) {
      const ev = { type, seq: seq++, time: Date.now(), data, ...(opts ?? {}) };
      appendedEvents.push(ev);
      return ev;
    },
  };

  const agent = {
    session,
    runMaintenance: async job => {
      const controller = new AbortController();
      return await job(controller.signal);
    },
  };

  const sessionController = {
    async list() {
      return {
        items: [
          {
            sessionId: 'sess-1',
            updatedAt: 1700000000000,
            running: false,
            projections: { values: { title: 'Test Session' } },
          },
          {
            sessionId: 'sub-1',
            origin: 'subagent',
            updatedAt: 1700000001000,
            running: false,
          },
        ],
      };
    },
    async create(req) {
      return { sessionId: req.workspaceId ? 'sess-created-' + req.workspaceId : 'sess-created' };
    },
    async modelCatalog() {
      return {
        default: { provider: 'deepseek', model: 'deepseek-reasoner', reasoningEffort: 'high' },
        routableProviders: ['deepseek'],
        groups: [{
          id: 'deepseek',
          name: 'DeepSeek',
          models: [{
            id: 'deepseek-reasoner',
            name: 'DeepSeek Reasoner',
            reasoning: { efforts: [{ id: 'medium', name: 'Medium' }, { id: 'high', name: 'High' }], defaultEffort: 'high' },
          }],
        }],
        failures: [],
      };
    },
    async selectModel(req) {
      origSelectModelCalls++;
      return { selected: { provider: req.provider, model: req.model, reasoningEffort: req.reasoningEffort } };
    },
    async prompt() {
      origPromptCalls++;
      return { accepted: true };
    },
    cancel() {
      origCancelCalls++;
      return { accepted: true };
    },
    async rename(req) {
      return { title: req.title, seq: 1 };
    },
    async events() {
      return {
        cursor: 2,
        hasMore: false,
        records: [
          { type: 'event', event: { type: 'user/message', seq: 0, time: 1, data: { source: { kind: 'user' }, content: [{ type: 'text', text: 'hello' }] } } },
          { type: 'event', event: { type: 'assistant/message', seq: 1, time: 2, data: { message: { content: [{ type: 'text', text: 'world' }] } } } },
        ],
      };
    },
    async *follow() {
      yield {
        type: 'snapshot',
        cursor: 1,
        hasMore: false,
        records: [
          { type: 'event', event: { type: 'user/message', seq: 0, time: 1, data: { source: { kind: 'user' }, content: [{ type: 'text', text: 'hi' }] } } },
        ],
      };
      yield { type: 'event', event: { type: 'turn/start', seq: 1, time: 2, data: { turn: 1 } } };
      yield { type: 'assistant-stream', frame: { type: 'chunk', chunk: { type: 'reasoning-delta', text: 'think ' } } };
      yield { type: 'assistant-stream', frame: { type: 'chunk', chunk: { type: 'text-delta', text: 'answer' } } };
      yield {
        type: 'event',
        event: {
          type: 'assistant/message',
          seq: 2,
          time: 3,
          data: {
            message: {
              content: [
                { type: 'text', text: 'answer' },
                { type: 'tool-call', id: 'c1', name: 'script_list', arguments: '{}' },
              ],
            },
          },
        },
      };
      yield {
        type: 'event',
        event: {
          type: 'tool/result',
          seq: 3,
          time: 4,
          data: {
            message: {
              toolCallId: 'c1',
              source: { kind: 'tool', callId: 'c1' },
              content: [{ type: 'text', text: '["Demo.java"]' }],
              isError: false,
            },
          },
        },
      };
      yield { type: 'event', event: { type: 'todo/write', seq: 4, time: 5, data: { todos: [{ content: 'Check script', status: 'completed' }] } } };
      yield { type: 'event', event: { type: 'turn/end', seq: 5, time: 6, data: { turn: 1, reason: { kind: 'completed' } } } };
    },
    async state() {
      return { running: false, active: true, cursor: 1, queue: [], pendingInput: [] };
    },
    async resolveAgent() {
      return { agent };
    },
  };

  let backend = activeBackend;
  let frontend = 'harness';
  const bridgeRequests = [];
  let codexEffort = 'high';
  let codexModel = 'gpt-5.4';
  const fetcher = async (url, options = {}) => {
    bridgeRequests.push({ url, options });
    if (bridgeHandler) {
      const custom = await bridgeHandler(url, options, { backend, frontend });
      if (custom) return custom;
    }
    const pathname = new URL(url).pathname;
    if (pathname === '/v2/agent/state') {
      return new Response(JSON.stringify({
        ok: true,
        activeBackend: backend,
        activeFrontend: frontend,
        codex: {
          providerName: 'ChatGPT Codex',
          selectedModel: codexModel,
          effort: codexEffort,
          efforts: ['low', 'medium', 'high', 'xhigh', 'max'],
          models: [{ id: 'gpt-5.4', name: 'gpt-5.4' }],
        },
      }), { status: 200 });
    }
    if (pathname === '/v2/agent/backend') {
      const parsed = JSON.parse(options.body);
      backend = parsed.backend;
      return new Response(JSON.stringify({ ok: true, activeBackend: backend, activeFrontend: frontend }), { status: 200 });
    }
    if (pathname === '/v2/agent/frontend') {
      const parsed = JSON.parse(options.body);
      frontend = parsed.frontend;
      return new Response(JSON.stringify({ ok: true, activeBackend: backend, activeFrontend: frontend }), { status: 200 });
    }
    if (pathname === '/v2/agent/codex/select-model') {
      const parsed = JSON.parse(options.body || '{}');
      if (parsed.model) codexModel = parsed.model;
      if (parsed.effort) codexEffort = parsed.effort;
      return new Response(JSON.stringify({
        ok: true,
        activeBackend: backend,
        activeFrontend: frontend,
        codex: {
          providerName: 'ChatGPT Codex',
          selectedModel: codexModel,
          effort: codexEffort,
          efforts: ['low', 'medium', 'high', 'xhigh', 'max'],
          models: [{ id: 'gpt-5.4', name: 'gpt-5.4' }],
        },
      }), { status: 200 });
    }
    return new Response(JSON.stringify({ ok: true }), { status: 200 });
  };

  const ctx = {
    webServer: {
      register(route) {
        routes.push(route);
        return () => {};
      },
    },
    sessionController,
    workspaceController: {
      async archiveSession({ sessionId }) { archived.add(sessionId); },
      async unarchiveSession({ sessionId }) { archived.delete(sessionId); },
    },
    workspaceRegistry: {
      list: () => [{ id: 'ws-main', path: '/workspace' }],
      get archivedSessionIds() { return [...archived]; },
    },
    agentDefaultModel: {
      async saveSelection(sel) { savedSelections.push(sel); },
    },
    tools: {
      getAll: () => [{ name: 'script_list' }, { name: 'getplayerstate' }],
    },
    emit(event, ...args) {
      emitted.push({ event, args });
    },
    effect() {},
  };

  return {
    ctx,
    routes,
    emitted,
    appendedEvents,
    archived,
    savedSelections,
    bridgeRequests,
    fetcher,
    get origPromptCalls() { return origPromptCalls; },
    get origCancelCalls() { return origCancelCalls; },
    get origSelectModelCalls() { return origSelectModelCalls; },
    setBackend(next) { backend = next; },
  };
}

test('projectHistoryEvents maps user, assistant, reasoning, tool calls/results, todos, and errors', () => {
  const projected = projectHistoryEvents([
    { event: { type: 'user/message', data: { source: { kind: 'user' }, content: [{ type: 'text', text: 'check player' }] } } },
    { event: { type: 'user/message', data: { source: { kind: 'system-inject' }, content: [{ type: 'text', text: 'ignored' }] } } },
    {
      event: {
        type: 'assistant/message',
        data: {
          message: {
            content: [
              { type: 'reasoning', text: 'step 1' },
              { type: 'tool-call', id: 'tc1', name: 'getplayerstate', arguments: '{}' },
            ],
          },
        },
      },
    },
    {
      event: {
        type: 'tool/result',
        data: {
          message: {
            toolCallId: 'tc1',
            content: [{ type: 'text', text: '{"hp":20}' }],
            isError: false,
          },
        },
      },
    },
    { event: { type: 'todo/write', data: { todos: [{ content: 'Verify HP', status: 'completed' }] } } },
    { event: { type: 'assistant/message', data: { message: { content: [{ type: 'text', text: 'HP is 20.' }] } } } },
  ]);

  assert.equal(projected.length, 5);
  assert.equal(projected[0].role, 'user');
  assert.equal(projected[1].role, 'thinking');
  assert.equal(projected[2].role, 'call');
  assert.equal(projected[2].callName, 'getplayerstate');
  assert.equal(projected[2].callResult, '{"hp":20}');
  assert.equal(projected[3].callName, 'update_plan');
  assert.equal(projected[4].role, 'assistant');
  assert.equal(projected[4].text, 'HP is 20.');
});

test('buildCodexModelCatalog formats codex models and reasoning efforts for Harness UI', () => {
  const catalog = buildCodexModelCatalog({
    providerName: 'ChatGPT Codex',
    selectedModel: 'gpt-5.4',
    effort: 'max',
    efforts: ['low', 'medium', 'high', 'xhigh', 'max'],
    models: [{ id: 'gpt-5.4', name: 'GPT-5.4' }],
  });
  assert.equal(catalog.default.provider, 'codex-agent');
  assert.equal(catalog.default.model, 'gpt-5.4');
  assert.equal(catalog.default.reasoningEffort, 'max');
  assert.equal(catalog.groups[0].models[0].reasoning.efforts.at(-1).name, 'Ultra');
});

test('/omix-agent/v1 enforces bearer auth + origin check and serves full Java-frontend -> Harness API + SSE', async () => {
  const f = createHarnessFixture();
  await apply(f.ctx, {
    bridgeEndpoint: 'http://127.0.0.1:9999',
    bridgeToken: 'secret-token',
    workspacePath: '/workspace',
    fetcher: f.fetcher,
  });
  const javaRoute = f.routes.find(r => r.path === '/omix-agent/v1');
  assert.ok(javaRoute);

  // Reject unauthenticated & browser-origin requests
  const unauth = makeMockHttp('GET', '/omix-agent/v1/status');
  await javaRoute.handler(unauth.req, unauth.res);
  assert.equal(unauth.res.status, 403);

  const crossOrigin = makeMockHttp('GET', '/omix-agent/v1/status', {
    headers: { authorization: 'Bearer secret-token', origin: 'https://evil.test' },
  });
  await javaRoute.handler(crossOrigin.req, crossOrigin.res);
  assert.equal(crossOrigin.res.status, 403);

  const authHeaders = { authorization: 'Bearer secret-token' };

  // Status + tools + catalog
  const st = makeMockHttp('GET', '/omix-agent/v1/status', { headers: authHeaders });
  await javaRoute.handler(st.req, st.res);
  assert.equal(st.res.status, 200);
  const stJson = st.res.json();
  assert.equal(stJson.workspaceId, 'ws-main');
  assert.deepEqual(stJson.tools, ['script_list', 'getplayerstate']);
  assert.equal(stJson.catalog.default.model, 'deepseek-reasoner');

  // Sessions filter out subagents
  const list = makeMockHttp('GET', '/omix-agent/v1/sessions', { headers: authHeaders });
  await javaRoute.handler(list.req, list.res);
  assert.equal(list.res.json().sessions.length, 1);
  assert.equal(list.res.json().sessions[0].title, 'Test Session');

  // Create session binds default workspace
  const created = makeMockHttp('POST', '/omix-agent/v1/sessions', { headers: authHeaders });
  await javaRoute.handler(created.req, created.res);
  assert.equal(created.res.json().sessionId, 'sess-created-ws-main');

  // Messages & prompt & rename & archive/unarchive & model
  const msgs = makeMockHttp('GET', '/omix-agent/v1/sessions/sess-1/messages', { headers: authHeaders });
  await javaRoute.handler(msgs.req, msgs.res);
  assert.equal(msgs.res.json().messages.length, 2);

  const prompt = makeMockHttp('POST', '/omix-agent/v1/sessions/sess-1/prompt', {
    headers: authHeaders,
    body: { text: 'hello harness', provider: 'deepseek', model: 'deepseek-reasoner', reasoningEffort: 'high' },
  });
  await javaRoute.handler(prompt.req, prompt.res);
  assert.equal(prompt.res.status, 200);
  assert.equal(f.origPromptCalls, 1);
  assert.equal(f.origSelectModelCalls, 1);

  const archive = makeMockHttp('POST', '/omix-agent/v1/sessions/sess-1/archive', { headers: authHeaders });
  await javaRoute.handler(archive.req, archive.res);
  assert.ok(f.archived.has('sess-1'));

  const unarchive = makeMockHttp('POST', '/omix-agent/v1/sessions/sess-1/unarchive', { headers: authHeaders });
  await javaRoute.handler(unarchive.req, unarchive.res);
  assert.ok(!f.archived.has('sess-1'));

  const setModel = makeMockHttp('POST', '/omix-agent/v1/model', {
    headers: authHeaders,
    body: { provider: 'deepseek', model: 'deepseek-reasoner', reasoningEffort: 'medium' },
  });
  await javaRoute.handler(setModel.req, setModel.res);
  assert.equal(f.savedSelections.length, 1);

  // SSE stream relays snapshot + thinking/text deltas + tool call/result + plan_update + turn_end
  const sse = makeMockHttp('GET', '/omix-agent/v1/sessions/sess-1/stream', { headers: authHeaders });
  await javaRoute.handler(sse.req, sse.res);
  const events = sse.res.text()
    .split('\n\n')
    .filter(chunk => chunk.startsWith('data: '))
    .map(chunk => JSON.parse(chunk.slice(6)));
  assert.deepEqual(
    events.map(e => e.type),
    ['snapshot', 'turn_start', 'thinking_delta', 'text_delta', 'tool_call', 'assistant_message', 'tool_result', 'plan_update', 'turn_end'],
  );
  assert.equal(events[6].name, 'script_list');
  assert.equal(events[6].result, '["Demo.java"]');
});

test('Harness Web UI routes through Codex Agent Backend when activeBackend=codex and passes through on harness', async () => {
  const ndjsonLines = [
    JSON.stringify({ type: 'turn_started', turnId: 'turn-42' }),
    JSON.stringify({ type: 'thinking_delta', delta: 'Inspecting script...' }),
    JSON.stringify({ type: 'thinking_end' }),
    JSON.stringify({ type: 'tool_call', callId: 'call-1', name: 'script_list', arguments: '{}' }),
    JSON.stringify({ type: 'tool_result', callId: 'call-1', name: 'script_list', arguments: '{}', result: '["Auto.java"]', isError: false }),
    JSON.stringify({ type: 'plan_update', arguments: JSON.stringify({ plan: [{ step: 'Check script', status: 'completed' }] }) }),
    JSON.stringify({ type: 'text_delta', delta: 'Found Auto.java.' }),
    JSON.stringify({ type: 'done', cancelled: false }),
  ].join('\n') + '\n';

  const f = createHarnessFixture({
    activeBackend: 'codex',
    bridgeHandler: async url => {
      if (new URL(url).pathname === '/v2/agent/codex/turns') {
        return new Response(ndjsonLines, { status: 200, headers: { 'Content-Type': 'application/x-ndjson' } });
      }
      return null;
    },
  });

  await apply(f.ctx, {
    bridgeEndpoint: 'http://127.0.0.1:9999',
    bridgeToken: 'secret-token',
    fetcher: f.fetcher,
  });

  // Model catalog comes from Codex
  const catalog = await f.ctx.sessionController.modelCatalog();
  assert.equal(catalog.default.provider, 'codex-agent');
  assert.equal(catalog.default.model, 'gpt-5.4');

  // Selecting model updates bridge, persists model/selection, and emits adapters-updated
  const selected = await f.ctx.sessionController.selectModel({
    sessionId: 'sess-1',
    provider: 'codex-agent',
    model: 'gpt-5.4',
    reasoningEffort: 'xhigh',
  });
  assert.equal(selected.selected.provider, 'codex-agent');
  assert.equal(selected.selected.reasoningEffort, 'xhigh');
  assert.ok(f.bridgeRequests.some(r => r.url.endsWith('/v2/agent/codex/select-model')));
  assert.ok(f.appendedEvents.some(e => e.type === 'model/selection' && e.data?.reasoningEffort === 'xhigh'));

  // Prompt streams NDJSON from Java Codex backend into DSH Session events + assistant-stream
  const accepted = await f.ctx.sessionController.prompt({
    sessionId: 'sess-1',
    requestId: 'req-1',
    mode: 'queue',
    content: [{ type: 'text', text: 'list scripts' }],
  });
  assert.deepEqual(accepted, { accepted: true });
  assert.equal(f.origPromptCalls, 0);

  // Wait briefly for the background maintenance turn to finish committing turn/end
  for (let i = 0; i < 40; i++) {
    if (f.appendedEvents.some(e => e.type === 'turn/end')) break;
    await new Promise(r => setTimeout(r, 10));
  }

  const turnReq = f.bridgeRequests.find(r => r.url.endsWith('/v2/agent/codex/turns'));
  assert.ok(turnReq);
  assert.equal(JSON.parse(turnReq.options.body).effort, 'xhigh');

  const types = f.appendedEvents.map(e => e.type);
  assert.ok(types.includes('turn/start'));
  assert.ok(types.includes('user/message'));
  assert.ok(types.includes('assistant/message'));
  assert.ok(types.includes('tool/call'));
  assert.ok(types.includes('tool/result'));
  assert.ok(types.includes('todo/write'));
  assert.ok(types.includes('turn/end'));

  // Validate every live assistant-stream frame through real AssistantStreamAccumulator
  let liveAcc = null;
  let lastRev = 0;
  for (const ev of f.emitted.filter(e => e.event === 'agent/assistant-stream')) {
    const frame = ev.args[0].frame;
    if (frame.type === 'start') {
      assert.equal(frame.revision, 1);
      lastRev = 1;
      liveAcc = new AssistantStreamAccumulator();
    } else if (frame.type === 'chunk') {
      assert.equal(frame.revision, lastRev + 1);
      lastRev = frame.revision;
      liveAcc.push({ time: frame.time, chunk: frame.chunk });
    } else if (frame.type === 'end') {
      assert.equal(frame.revision, lastRev + 1);
      lastRev = frame.revision;
      liveAcc = null;
    }
  }
  // Validate every persisted assistant/message stream with real DSH projection helpers
  const assistantEvents = f.appendedEvents.filter(e => e.type === 'assistant/message');
  assert.equal(assistantEvents.length, 2);
  for (const ae of assistantEvents) {
    assert.ok(Array.isArray(ae.data.stream) && ae.data.stream.length > 0);
    const expanded = expandAssistantStream(ae.data.stream);
    assert.ok(expanded.length > 0);
    assert.notEqual(assistantStreamFirstTokenTime(ae.data.stream), undefined);
  }
  assert.ok(f.emitted.some(e => e.event === 'api-session/status' && e.args[1] === true));
  assert.ok(f.emitted.some(e => e.event === 'api-session/status' && e.args[1] === false));

  // Browser switcher API switches back to Harness and emits adapters-updated
  const browserRoute = f.routes.find(r => r.path === '/api/omix-agent');
  const switchRes = makeMockHttp('POST', '/api/omix-agent/backend', { body: { backend: 'harness' } });
  await browserRoute.handler(switchRes.req, switchRes.res);
  assert.equal(switchRes.res.status, 200);
  assert.equal(switchRes.res.json().activeBackend, 'harness');
  assert.ok(f.emitted.some(e => e.event === 'llm/adapters-updated'));

  // Now modelCatalog and prompt pass through to native Harness
  const harnessCatalog = await f.ctx.sessionController.modelCatalog();
  assert.equal(harnessCatalog.default.provider, 'deepseek');
  await f.ctx.sessionController.prompt({
    sessionId: 'sess-1',
    requestId: 'req-2',
    mode: 'queue',
    content: [{ type: 'text', text: 'back to harness' }],
  });
  assert.equal(f.origPromptCalls, 1);
});

test('Harness Web UI -> Codex text-only turn emits valid non-negative block indices and projectable stream records', async () => {
  const ndjsonLines = [
    JSON.stringify({ type: 'turn_started', turnId: 'turn-text-only' }),
    JSON.stringify({ type: 'text_delta', delta: '你好' }),
    JSON.stringify({ type: 'text_delta', delta: '！有什么可以帮你的？' }),
    JSON.stringify({ type: 'done', cancelled: false }),
  ].join('\n') + '\n';

  const f = createHarnessFixture({
    activeBackend: 'codex',
    bridgeHandler: async url => {
      if (new URL(url).pathname === '/v2/agent/codex/turns') {
        return new Response(ndjsonLines, { status: 200, headers: { 'Content-Type': 'application/x-ndjson' } });
      }
      return null;
    },
  });

  await apply(f.ctx, {
    bridgeEndpoint: 'http://127.0.0.1:9999',
    bridgeToken: 'secret-token',
    fetcher: f.fetcher,
  });

  await f.ctx.sessionController.prompt({
    sessionId: 'sess-1',
    requestId: 'req-hi',
    mode: 'queue',
    content: [{ type: 'text', text: '你好啊👋' }],
  });

  for (let i = 0; i < 40; i++) {
    if (f.appendedEvents.some(e => e.type === 'turn/end')) break;
    await new Promise(r => setTimeout(r, 10));
  }

  const turnEnd = f.appendedEvents.find(e => e.type === 'turn/end');
  assert.equal(turnEnd?.data?.reason?.kind, 'completed');

  const chunks = f.emitted
    .filter(e => e.event === 'agent/assistant-stream' && e.args[0].frame.type === 'chunk')
    .map(e => e.args[0].frame.chunk);
  assert.equal(chunks[0].type, 'block-start');
  assert.equal(chunks[0].index, 0);
  assert.equal(chunks[1].type, 'text-delta');
  assert.equal(chunks[1].index, 0);

  const acc = new AssistantStreamAccumulator();
  for (const ev of f.emitted.filter(e => e.event === 'agent/assistant-stream' && e.args[0].frame.type === 'chunk')) {
    acc.push({ time: ev.args[0].frame.time, chunk: ev.args[0].frame.chunk });
  }
  assert.ok(acc.snapshot().length > 0);

  const assistantMsg = f.appendedEvents.find(e => e.type === 'assistant/message');
  assert.ok(assistantMsg);
  assert.equal(assistantMsg.data.message.content[0].text, '你好！有什么可以帮你的？');
  const expanded = expandAssistantStream(assistantMsg.data.stream);
  assert.ok(expanded.some(entry => entry.chunk.type === 'text-delta' && entry.chunk.index === 0));
  assert.equal(typeof assistantStreamFirstTokenTime(assistantMsg.data.stream), 'number');
});
