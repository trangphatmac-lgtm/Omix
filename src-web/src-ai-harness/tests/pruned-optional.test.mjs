import test from 'node:test';
import assert from 'node:assert/strict';
import { guardPrunedBundles, PRUNED_OPTIONAL_BUNDLES } from '../plugin/pruned-optional.mjs';

test('guardPrunedBundles hides disabled pruned bundles, blocks enabling them, and restores originals on dispose', async () => {
  const calls = [];
  const pluginManager = {
    async listBundles() {
      return [
        { name: '@deepseek-ai/dsh-timeline', enabled: false },
        { name: '@deepseek-ai/dsh-office-frame-forwarding-bundle', enabled: false },
        { name: '@deepseek-ai/dsh-experimental-voice-input-bundle', enabled: false },
        { name: '@deepseek-ai/dsh-cua-bundle', enabled: true },
        { name: '@deepseek-ai/dsh-cua-mcp', enabled: false },
      ];
    },
    async setBundleEnabled(name, enabled) {
      calls.push({ name, enabled });
      return { saved: true, applied: true, restartRequired: false };
    },
  };
  const originalList = pluginManager.listBundles;
  const originalSetEnabled = pluginManager.setBundleEnabled;
  const dispose = guardPrunedBundles(pluginManager);

  const visible = await pluginManager.listBundles();
  assert.deepEqual(
    visible.map(b => b.name),
    ['@deepseek-ai/dsh-timeline', '@deepseek-ai/dsh-cua-bundle'],
  );

  for (const name of PRUNED_OPTIONAL_BUNDLES) {
    const refused = await pluginManager.setBundleEnabled(name, true);
    assert.equal(refused.saved, false);
    assert.equal(refused.applied, false);
    assert.equal(refused.error.code, 'unsupported-platform');
  }
  assert.equal(calls.length, 0);

  // Disabling a previously enabled pruned bundle or enabling an unpruned bundle passes through.
  assert.equal((await pluginManager.setBundleEnabled('@deepseek-ai/dsh-cua-bundle', false)).applied, true);
  assert.equal((await pluginManager.setBundleEnabled('@deepseek-ai/dsh-timeline', true)).applied, true);
  assert.deepEqual(calls, [
    { name: '@deepseek-ai/dsh-cua-bundle', enabled: false },
    { name: '@deepseek-ai/dsh-timeline', enabled: true },
  ]);

  dispose();
  assert.strictEqual(pluginManager.listBundles, originalList);
  assert.strictEqual(pluginManager.setBundleEnabled, originalSetEnabled);
});
