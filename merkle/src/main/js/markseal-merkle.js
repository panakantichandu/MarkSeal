// MS1-SHA256 verification for the browser (and Node.js 20+), using only Web Crypto.
// Must produce exactly the same bytes as com.markseal.merkle in Java; the shared test vectors
// in merkle/src/test/resources/test-vectors/ms1-vectors.json check this.

export const ALGORITHM = 'MS1-SHA256';

/** Canonical field order. Changing it changes every hash. */
export const FIELD_ORDER = Object.freeze([
  'recordId', 'studentId', 'studentName', 'term', 'subjectCode', 'subjectName',
  'marks', 'maxMarks', 'passMarks',
]);

const MARK_FIELDS = new Set(['marks', 'maxMarks', 'passMarks']);
const MARK = /^(0|[1-9][0-9]{0,3})\.[0-9]{2}$/;
const SALT_LENGTH = 16;
const HASH_LENGTH = 32;
const LEAF_PREFIX = 0x00;
const NODE_PREFIX = 0x01;
const encoder = new TextEncoder();

/** Length-prefixed UTF-8 encoding of a record (4-byte big-endian length per field). */
export function canonicalBytes(record) {
  const parts = FIELD_ORDER.map((name) => {
    const value = record[name];
    // Blank checks are the server's job (Java and JS disagree on what whitespace is);
    // here we only need text to hash.
    if (typeof value !== 'string' || value.length === 0) {
      throw new Error(`${name} must be non-empty text`);
    }
    if (!isWellFormed(value)) {
      throw new Error(`${name} is not valid Unicode`);
    }
    if (MARK_FIELDS.has(name) && !MARK.test(value)) {
      throw new Error(`${name} must look like 87.00`);
    }
    return encoder.encode(value);
  });
  const size = parts.reduce((sum, p) => sum + 4 + p.length, 0);
  const out = new Uint8Array(size);
  const view = new DataView(out.buffer);
  let offset = 0;
  for (const part of parts) {
    view.setUint32(offset, part.length, false);
    out.set(part, offset + 4);
    offset += 4 + part.length;
  }
  return out;
}

async function sha256(...chunks) {
  const size = chunks.reduce((sum, c) => sum + c.length, 0);
  const data = new Uint8Array(size);
  let offset = 0;
  for (const chunk of chunks) {
    data.set(chunk, offset);
    offset += chunk.length;
  }
  return new Uint8Array(await crypto.subtle.digest('SHA-256', data));
}

/** SHA-256(0x00 || salt || canonicalRecord). */
export async function leafHash(salt, canonical) {
  requireLength('salt', salt, SALT_LENGTH);
  return sha256(Uint8Array.of(LEAF_PREFIX), salt, canonical);
}

/** SHA-256(0x01 || left || right). */
export async function nodeHash(left, right) {
  requireLength('left', left, HASH_LENGTH);
  requireLength('right', right, HASH_LENGTH);
  return sha256(Uint8Array.of(NODE_PREFIX), left, right);
}

/** Number of nodes at a level: ceil(leafCount / 2^level). */
export function levelSize(leafCount, level) {
  return Math.floor((leafCount - 1) / 2 ** level) + 1;
}

/** Level of the root. */
export function height(leafCount) {
  let h = 0;
  while (levelSize(leafCount, h) > 1) h++;
  return h;
}

/**
 * Recomputes the root from a leaf hash and its sibling hashes (leaf upwards).
 * Left/right order comes from the leaf position, never from the server.
 * O(log n) time, O(1) extra space beyond the proof.
 */
export async function computeRoot(leaf, leafIndex, leafCount, siblings) {
  if (!Number.isInteger(leafCount) || leafCount < 1) throw new Error('bad leafCount');
  if (!Number.isInteger(leafIndex) || leafIndex < 0 || leafIndex >= leafCount) {
    throw new Error('bad leafIndex');
  }
  let hash = leaf;
  let index = leafIndex;
  let next = 0;
  const h = height(leafCount);
  for (let level = 0; level < h; level++) {
    if ((index ^ 1) < levelSize(leafCount, level)) {
      if (next >= siblings.length) throw new Error('proof is too short');
      const sibling = siblings[next++];
      hash = (index & 1) === 0 ? await nodeHash(hash, sibling) : await nodeHash(sibling, hash);
    }
    index = Math.floor(index / 2);
  }
  if (next !== siblings.length) throw new Error('proof is too long');
  return hash;
}

/** Compares every byte, so timing does not depend on where the first difference is. */
export function equalBytes(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

/**
 * Verifies one record against a published root. All hashes are lowercase hex strings.
 * Returns false (never throws) when the record, salt or proof does not match.
 */
export async function verifyRecord(record, saltHex, leafIndex, leafCount, siblingHexes, rootHex) {
  try {
    const leaf = await leafHash(hexToBytes(saltHex), canonicalBytes(record));
    const root = await computeRoot(leaf, leafIndex, leafCount, siblingHexes.map(hexToBytes));
    return equalBytes(root, hexToBytes(rootHex));
  } catch {
    return false;
  }
}

export function hexToBytes(hex) {
  if (typeof hex !== 'string' || !/^([0-9a-f]{2})*$/.test(hex)) throw new Error('bad hex');
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
  return out;
}

export function bytesToHex(bytes) {
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * True if the string has no unpaired surrogate. Written out instead of using
 * String.prototype.isWellFormed (2023), so older phones do not wrongly report a mismatch.
 */
function isWellFormed(text) {
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff) {
      const next = text.charCodeAt(i + 1);
      if (!(next >= 0xdc00 && next <= 0xdfff)) return false;
      i++;
    } else if (c >= 0xdc00 && c <= 0xdfff) {
      return false;
    }
  }
  return true;
}

function requireLength(name, bytes, length) {
  if (!(bytes instanceof Uint8Array) || bytes.length !== length) {
    throw new Error(`${name} must be ${length} bytes`);
  }
}
