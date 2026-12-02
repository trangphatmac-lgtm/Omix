// Guard optional bundles whose heavy native binaries (LibreOffice, Sherpa-ONNX,
// desktop CUA) are intentionally pruned from the Omix runtime archives.
export const name = 'omix-pruned-optional';

export const PRUNED_OPTIONAL_BUNDLES = new Set([
  '@deepseek-ai/dsh-office-frame-forwarding-bundle',
  '@deepseek-ai/dsh-experimental-voice-input-bundle',
  '@deepseek-ai/dsh-cua-bundle',
  '@deepseek-ai/dsh-cua-mcp',
]);

export function guardPrunedBundles(pluginManager) {
  if (typeof pluginManager?.listBundles !== 'function'
      || typeof pluginManager?.setBundleEnabled !== 'function') {
    throw new Error('Unsupported Harness pluginManager API; review omix-pruned-optional');
  }
  const originalList = pluginManager.listBundles;
  const originalSetEnabled = pluginManager.setBundleEnabled;

  const listWrapper = async function (...args) {
    const bundles = await originalList.call(this, ...args);
    return bundles.filter(bundle => !PRUNED_OPTIONAL_BUNDLES.has(bundle?.name) || bundle?.enabled === true);
  };

  const setEnabledWrapper = async function (bundleName, enabled, ...rest) {
    if (enabled === true && PRUNED_OPTIONAL_BUNDLES.has(bundleName)) {
      return {
        saved: false,
        applied: false,
        restartRequired: false,
        error: {
          code: 'unsupported-platform',
          diagnostic: `Optional bundle ${bundleName} is omitted from the Omix Harness runtime.`,
        },
      };
    }
    return originalSetEnabled.call(this, bundleName, enabled, ...rest);
  };

  pluginManager.listBundles = listWrapper;
  pluginManager.setBundleEnabled = setEnabledWrapper;

  return () => {
    if (pluginManager.listBundles === listWrapper) pluginManager.listBundles = originalList;
    if (pluginManager.setBundleEnabled === setEnabledWrapper) pluginManager.setBundleEnabled = originalSetEnabled;
  };
}

export function apply(ctx) {
  ctx.inject(['pluginManager'], scope => {
    scope.effect(() => guardPrunedBundles(scope.pluginManager));
  });
}
