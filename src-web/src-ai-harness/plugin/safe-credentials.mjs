import { randomInt } from 'node:crypto';

export const name = 'omix-safe-credentials';
export const inject = ['credentials'];

const ROOT_PREFIX = 'safe:';
const PREFIX = 'safe:v1:';
const NORMAL_PREFIX = `${PREFIX}normal:`;
const HEAVY_PREFIX = `${PREFIX}heavy:`;
const TWO_BIT_ALPHABET = ['l', 'O', 'I', '0'];
const HEAVY_PADDING_ALPHABET = '123456789ABCDEF';
const HEAVY_XOR_KEY = Buffer.from('8964', 'utf8');
const utf8Decoder = new TextDecoder('utf-8', { fatal: true });

function isTwoBitChar(ch) {
  return ch === 'l' || ch === 'O' || ch === 'I' || ch === '0';
}

function isHeavyPaddingChar(ch) {
  const code = ch.charCodeAt(0);
  return (code >= 0x31 && code <= 0x39) || (code >= 0x41 && code <= 0x46);
}

function decodePair(ch) {
  switch (ch) {
    case 'l': return 0b00;
    case 'O': return 0b01;
    case 'I': return 0b10;
    case '0': return 0b11;
    default: throw new Error('Invalid character in Safe Storage payload.');
  }
}

function encodeTwoBit(bytes) {
  let out = '';
  for (const byte of bytes) {
    out += TWO_BIT_ALPHABET[(byte >>> 6) & 0b11];
    out += TWO_BIT_ALPHABET[(byte >>> 4) & 0b11];
    out += TWO_BIT_ALPHABET[(byte >>> 2) & 0b11];
    out += TWO_BIT_ALPHABET[byte & 0b11];
  }
  return out;
}

function decodeTwoBit(encoded) {
  if (encoded.length % 4 !== 0) {
    throw new Error('Safe Storage payload length must be divisible by four.');
  }
  const out = Buffer.allocUnsafe(encoded.length / 4);
  for (let i = 0; i < out.length; i++) {
    let value = 0;
    for (let pair = 0; pair < 4; pair++) {
      value = (value << 2) | decodePair(encoded[i * 4 + pair]);
    }
    out[i] = value;
  }
  return out;
}

function xorHeavyKey(bytes) {
  const out = Buffer.allocUnsafe(bytes.length);
  for (let i = 0; i < bytes.length; i++) {
    out[i] = bytes[i] ^ HEAVY_XOR_KEY[i % HEAVY_XOR_KEY.length];
  }
  return out;
}

function addHeavyPadding(encoded) {
  if (encoded.length === 0) return '';
  let out = encoded[0];
  for (let i = 1; i < encoded.length; i++) {
    const paddingLength = randomInt(5, 13);
    for (let j = 0; j < paddingLength; j++) {
      out += HEAVY_PADDING_ALPHABET[randomInt(0, HEAVY_PADDING_ALPHABET.length)];
    }
    out += encoded[i];
  }
  return out;
}

function removeAndValidateHeavyPadding(padded) {
  if (padded.length === 0) return '';
  if (!isTwoBitChar(padded[0])) {
    throw new Error('Heavy Safe Storage payload must begin with encoded data.');
  }
  let encoded = '';
  let paddingLength = 0;
  for (let i = 0; i < padded.length; i++) {
    const ch = padded[i];
    if (isTwoBitChar(ch)) {
      if (encoded.length > 0 && (paddingLength < 5 || paddingLength > 12)) {
        throw new Error('Heavy Safe Storage padding must contain 5 to 12 characters.');
      }
      encoded += ch;
      paddingLength = 0;
    } else {
      if (!isHeavyPaddingChar(ch)) {
        throw new Error('Invalid character in heavy Safe Storage padding.');
      }
      paddingLength++;
    }
  }
  if (paddingLength !== 0) {
    throw new Error('Heavy Safe Storage payload cannot end with padding.');
  }
  return encoded;
}

function decodeUtf8(bytes) {
  try {
    return utf8Decoder.decode(bytes);
  } catch {
    throw new Error('Safe Storage payload is not valid UTF-8.');
  }
}

function isPlausiblePlaintext(value) {
  for (const ch of value) {
    const code = ch.codePointAt(0);
    const isIsoControl = (code >= 0x00 && code <= 0x1f) || (code >= 0x7f && code <= 0x9f);
    if (isIsoControl && code !== 0x0a && code !== 0x0d && code !== 0x09) return false;
  }
  return true;
}

function decodeNormalPayload(encoded) {
  return decodeUtf8(decodeTwoBit(encoded));
}

function decodeHeavyPayload(padded) {
  return decodeUtf8(xorHeavyKey(decodeTwoBit(removeAndValidateHeavyPadding(padded))));
}

function heuristicModeOf(storedValue) {
  if (storedValue.length === 0) return undefined;
  try {
    const decoded = decodeHeavyPayload(storedValue);
    if (isPlausiblePlaintext(decoded)) return 'HEAVY';
  } catch {
    // Try normal format next.
  }
  if (storedValue.length % 4 !== 0) return undefined;
  for (let i = 0; i < storedValue.length; i++) {
    if (!isTwoBitChar(storedValue[i])) return undefined;
  }
  try {
    const decoded = decodeNormalPayload(storedValue);
    return isPlausiblePlaintext(decoded) ? 'NORMAL' : undefined;
  } catch {
    return undefined;
  }
}

export function encryptSafeStorage(plaintext, mode = 'HEAVY') {
  const bytes = Buffer.from(String(plaintext), 'utf8');
  return mode === 'NORMAL'
    ? encodeTwoBit(bytes)
    : addHeavyPadding(encodeTwoBit(xorHeavyKey(bytes)));
}

export function decryptSafeStorage(storedValue) {
  if (storedValue == null) return storedValue;
  if (storedValue.startsWith(NORMAL_PREFIX)) {
    return decodeNormalPayload(storedValue.slice(NORMAL_PREFIX.length));
  }
  if (storedValue.startsWith(HEAVY_PREFIX)) {
    return decodeHeavyPayload(storedValue.slice(HEAVY_PREFIX.length));
  }
  if (storedValue.startsWith(ROOT_PREFIX)) {
    throw new Error('Unsupported Safe Storage format.');
  }
  const mode = heuristicModeOf(storedValue);
  if (mode === undefined) return storedValue;
  return mode === 'NORMAL'
    ? decodeNormalPayload(storedValue)
    : decodeHeavyPayload(storedValue);
}

export function isEncryptedHeavy(storedValue) {
  if (typeof storedValue !== 'string' || storedValue.startsWith(ROOT_PREFIX)) return false;
  return heuristicModeOf(storedValue) === 'HEAVY';
}

export function maskCredential(value) {
  const chars = Array.from(value);
  const providerEnd = chars.findIndex(char => char === '-' || char === '_') + 1;
  const hidden = chars.length - providerEnd - 5 - 4;
  return hidden < 8
    ? '•'.repeat(chars.length)
    : `${chars.slice(0, providerEnd + 5).join('')}${'•'.repeat(hidden)}${chars.slice(-4).join('')}`;
}

export function wrapCredentials(credentials) {
  if (typeof credentials?.resolve !== 'function' || typeof credentials?.set !== 'function') {
    throw new Error('Unsupported Harness credentials API; review omix-safe-credentials');
  }
  const originalResolve = credentials.resolve;
  const originalDescribe = credentials.describe;
  const originalSet = credentials.set;

  const resolveWrapper = async function (ref, ...rest) {
    const result = await originalResolve.call(this, ref, ...rest);
    if (result?.source === 'file' && typeof result.value === 'string') {
      return { ...result, value: decryptSafeStorage(result.value) };
    }
    return result;
  };

  const describeWrapper = typeof originalDescribe === 'function'
    ? async function (ref, ...rest) {
      const info = await originalDescribe.call(this, ref, ...rest);
      if (info?.configured && info.source === 'file') {
        const resolved = await resolveWrapper.call(this, ref);
        if (resolved?.value !== undefined) {
          return { ...info, masked: maskCredential(resolved.value) };
        }
      }
      return info;
    }
    : undefined;

  const setWrapper = async function (ref, value, ...rest) {
    if (typeof value === 'string' && value.length > 0 && !isEncryptedHeavy(value)) {
      return originalSet.call(this, ref, encryptSafeStorage(value, 'HEAVY'), ...rest);
    }
    return originalSet.call(this, ref, value, ...rest);
  };

  credentials.resolve = resolveWrapper;
  if (describeWrapper) credentials.describe = describeWrapper;
  credentials.set = setWrapper;

  return () => {
    if (credentials.resolve === resolveWrapper) credentials.resolve = originalResolve;
    if (describeWrapper && credentials.describe === describeWrapper) credentials.describe = originalDescribe;
    if (credentials.set === setWrapper) credentials.set = originalSet;
  };
}

export function apply(ctx) {
  ctx.effect(() => wrapCredentials(ctx.credentials));
}
