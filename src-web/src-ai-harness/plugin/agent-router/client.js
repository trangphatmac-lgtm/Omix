// Floating multi-frontend / multi-backend switcher injected into DeepSeek Harness Web UI.
window.__ModuleLoader__.load({
  id: 'omix-agent-router',
  factory: () => ({
    inject: [],
    apply(ctx) {
      ctx.effect(() => {
        if (typeof document === 'undefined') return () => {};
        const root = document.createElement('div');
        root.id = 'omix-agent-router-bar';
        Object.assign(root.style, {
          position: 'fixed',
          top: '8px',
          right: '14px',
          zIndex: '2147483000',
          display: 'flex',
          alignItems: 'center',
          gap: '6px',
          padding: '4px 8px',
          borderRadius: '10px',
          background: 'rgba(30, 31, 41, 0.90)',
          border: '1px solid rgba(255, 255, 255, 0.14)',
          boxShadow: '0 6px 20px rgba(0, 0, 0, 0.35)',
          backdropFilter: 'blur(10px)',
          fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
          fontSize: '11px',
          color: '#e5e7eb',
          userSelect: 'none',
        });

        let state = { activeBackend: 'harness', activeFrontend: 'harness', codex: null };
        let disposed = false;

        const pillStyle = active => ({
          padding: '2px 7px',
          borderRadius: '6px',
          border: 'none',
          cursor: 'pointer',
          fontSize: '11px',
          fontWeight: active ? '600' : '500',
          background: active ? 'rgba(99, 102, 241, 0.85)' : 'rgba(255, 255, 255, 0.08)',
          color: active ? '#ffffff' : '#cbd5e1',
          transition: 'background 120ms ease',
        });

        function render() {
          if (disposed) return;
          root.innerHTML = '';

          const bLabel = document.createElement('span');
          bLabel.textContent = '后端';
          bLabel.style.color = '#94a3b8';
          root.appendChild(bLabel);

          for (const [id, label] of [['harness', 'Harness'], ['codex', 'Codex']]) {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.textContent = label;
            Object.assign(btn.style, pillStyle(state.activeBackend === id));
            btn.onclick = () => void switchBackend(id);
            root.appendChild(btn);
          }

          const sep = document.createElement('span');
          sep.style.width = '1px';
          sep.style.height = '14px';
          sep.style.background = 'rgba(255, 255, 255, 0.16)';
          sep.style.margin = '0 2px';
          root.appendChild(sep);

          const fLabel = document.createElement('span');
          fLabel.textContent = '界面';
          fLabel.style.color = '#94a3b8';
          root.appendChild(fLabel);

          for (const [id, label] of [['harness', 'Harness'], ['codex', 'Codex'], ['zcode', 'ZCode']]) {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.textContent = label;
            Object.assign(btn.style, pillStyle(state.activeFrontend === id));
            btn.onclick = () => void switchFrontend(id);
            root.appendChild(btn);
          }
        }

        async function loadState() {
          try {
            const resp = await fetch('/api/omix-agent/state', { credentials: 'same-origin' });
            if (!resp.ok) return;
            const data = await resp.json();
            if (data && typeof data.activeBackend === 'string') {
              state = data;
              render();
            }
          } catch {
            // Ignore transient polling failures
          }
        }

        async function switchBackend(backend) {
          if (state.activeBackend === backend) return;
          try {
            const resp = await fetch('/api/omix-agent/backend', {
              method: 'POST',
              credentials: 'same-origin',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ backend }),
            });
            if (resp.ok) {
              state = await resp.json();
              render();
            }
          } catch {
            // Ignore
          }
        }

        async function switchFrontend(frontend) {
          try {
            const resp = await fetch('/api/omix-agent/frontend', {
              method: 'POST',
              credentials: 'same-origin',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({ frontend, open: true }),
            });
            if (resp.ok) {
              state = await resp.json();
              render();
            }
          } catch {
            // Ignore
          }
        }

        document.body.appendChild(root);
        render();
        void loadState();
        const timer = setInterval(() => void loadState(), 5000);
        return () => {
          disposed = true;
          clearInterval(timer);
          root.remove();
        };
      });
    },
  }),
});
