import test from 'node:test';
import assert from 'node:assert/strict';
import {
  decryptSafeStorage,
  encryptSafeStorage,
  isEncryptedHeavy,
  maskCredential,
  wrapCredentials,
} from '../plugin/safe-credentials.mjs';

test('SafeStorage heavy/normal round-trips, legacy headers and plaintext passthrough', () => {
  const secret = 'sk-deepseek-1234567890abcdef';
  const heavy = encryptSafeStorage(secret, 'HEAVY');
  assert.notEqual(heavy, secret);
  assert.equal(isEncryptedHeavy(heavy), true);
  assert.equal(decryptSafeStorage(heavy), secret);
  assert.equal(decryptSafeStorage('safe:v1:heavy:' + heavy), secret);

  const normal = encryptSafeStorage(secret, 'NORMAL');
  assert.equal(isEncryptedHeavy(normal), false);
  assert.equal(decryptSafeStorage(normal), secret);
  assert.equal(decryptSafeStorage('safe:v1:normal:' + normal), secret);

  assert.equal(decryptSafeStorage(secret), secret);
  assert.throws(() => decryptSafeStorage('safe:v2:unknown'), /Unsupported Safe Storage format/);
});

test('wrapCredentials transparently encrypts file writes, decrypts file reads, masks previews and restores originals', async () => {
  const stored = new Map();
  const env = new Map([['ENV_KEY', 'sk-env-plain-value-123456']]);
  const credentials = {
    async resolve(ref) {
      if (stored.has(ref)) return { value: stored.get(ref), source: 'file' };
      if (env.has(ref)) return { value: env.get(ref), source: 'env' };
      return undefined;
    },
    async describe(ref) {
      if (stored.has(ref)) return { configured: true, source: 'file', writable: true, masked: maskCredential(stored.get(ref)) };
      if (env.has(ref)) return { configured: true, source: 'env', writable: true };
      return { configured: false, writable: true };
    },
    async set(ref, value) {
      stored.set(ref, value);
    },
  };
  const originalResolve = credentials.resolve;
  const originalDescribe = credentials.describe;
  const originalSet = credentials.set;
  const dispose = wrapCredentials(credentials);

  const apiKey = 'sk-live-1234567890abcdef9876';
  await credentials.set('DEEPSEEK_API_KEY', apiKey);
  const rawOnDisk = stored.get('DEEPSEEK_API_KEY');
  assert.notEqual(rawOnDisk, apiKey);
  assert.equal(isEncryptedHeavy(rawOnDisk), true);

  assert.deepEqual(await credentials.resolve('DEEPSEEK_API_KEY'), { value: apiKey, source: 'file' });
  const info = await credentials.describe('DEEPSEEK_API_KEY');
  assert.equal(info.configured, true);
  assert.equal(info.source, 'file');
  assert.equal(info.masked, maskCredential(apiKey));
  assert.ok(info.masked.startsWith('sk-live-'));
  assert.ok(info.masked.endsWith('9876'));

  // Plaintext legacy file entries remain readable.
  stored.set('LEGACY_KEY', 'sk-legacy-plaintext-9999');
  assert.deepEqual(await credentials.resolve('LEGACY_KEY'), { value: 'sk-legacy-plaintext-9999', source: 'file' });

  // Environment values pass through untouched.
  assert.deepEqual(await credentials.resolve('ENV_KEY'), { value: 'sk-env-plain-value-123456', source: 'env' });

  dispose();
  assert.strictEqual(credentials.resolve, originalResolve);
  assert.strictEqual(credentials.describe, originalDescribe);
  assert.strictEqual(credentials.set, originalSet);
});
