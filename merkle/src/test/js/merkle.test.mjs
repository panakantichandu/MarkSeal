// Runs the browser implementation (Web Crypto) against the vectors produced by the Java code.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  ALGORITHM, FIELD_ORDER, bytesToHex, canonicalBytes, computeRoot, hexToBytes, leafHash,
  nodeHash, verifyRecord,
} from '../../main/js/markseal-merkle.js';

const vectors = JSON.parse(readFileSync(
  new URL('../resources/test-vectors/ms1-vectors.json', import.meta.url), 'utf8'));

// Computed independently with printf | xxd | sha256sum, not with Java or this module.
const ANCHOR_LEAF_A = '84c2d9cce41d3522d421fea323b8ddce6714a99ff27347555557b644fc91116d';
const ANCHOR_LEAF_B = '0688416563e4d1d449ae7396ebc27f8bbab42ef2d36bf00b9388eddce79bb51c';
const ANCHOR_NODE_AB = 'feb78bb8b22e0ba3e25aa6648a6ea3f3458734876429a5fb49793d0ba0d5c4dd';

const recordOf = (v) => Object.fromEntries(FIELD_ORDER.map((f) => [f, v[f]]));

test('algorithm id matches', () => {
  assert.equal(vectors.algorithm, ALGORITHM);
});

test('independent anchors', async () => {
  const [a, b] = vectors.records;
  const leafA = await leafHash(hexToBytes(a.salt), canonicalBytes(recordOf(a)));
  const leafB = await leafHash(hexToBytes(b.salt), canonicalBytes(recordOf(b)));
  assert.equal(bytesToHex(leafA), ANCHOR_LEAF_A);
  assert.equal(bytesToHex(leafB), ANCHOR_LEAF_B);
  assert.equal(bytesToHex(await nodeHash(leafA, leafB)), ANCHOR_NODE_AB);
});

test('canonical bytes and leaf hashes match Java', async () => {
  for (const v of vectors.records) {
    const canonical = canonicalBytes(recordOf(v));
    assert.equal(bytesToHex(canonical), v.canonical, v.recordId);
    assert.equal(bytesToHex(await leafHash(hexToBytes(v.salt), canonical)), v.leaf, v.recordId);
  }
});

test('every proof in every tree reaches the Java root', async () => {
  let checked = 0;
  for (const tree of vectors.trees) {
    for (const p of tree.proofs) {
      const v = vectors.records[p.leafIndex];
      assert.equal(
        await verifyRecord(recordOf(v), v.salt, p.leafIndex, tree.leafCount, p.siblings, tree.root),
        true, `n=${tree.leafCount} leaf=${p.leafIndex}`);
      checked++;
    }
  }
  assert.equal(checked, 1 + 2 + 3 + 7 + 8);
});

test('any changed field, salt, sibling or position fails', async () => {
  const tree = vectors.trees.find((t) => t.leafCount === 7);
  for (const p of tree.proofs) {
    const v = vectors.records[p.leafIndex];
    const record = recordOf(v);
    const verify = (r, salt, index, siblings) =>
      verifyRecord(r, salt, index, tree.leafCount, siblings, tree.root);

    for (const field of FIELD_ORDER) {
      const changed = { ...record, [field]: field === 'marks' ? bump(record.marks) : `${record[field]}x` };
      assert.equal(await verify(changed, v.salt, p.leafIndex, p.siblings), false, `${field}`);
    }
    assert.equal(await verify(record, flipHex(v.salt), p.leafIndex, p.siblings), false, 'salt');
    for (let s = 0; s < p.siblings.length; s++) {
      const siblings = p.siblings.with(s, flipHex(p.siblings[s]));
      assert.equal(await verify(record, v.salt, p.leafIndex, siblings), false, `sibling ${s}`);
    }
    for (let other = 0; other < tree.leafCount; other++) {
      if (other !== p.leafIndex) {
        assert.equal(await verify(record, v.salt, other, p.siblings), false, `index ${other}`);
      }
    }
    assert.equal(await verifyRecord(record, v.salt, p.leafIndex, tree.leafCount, p.siblings, flipHex(tree.root)),
      false, 'root');
  }
});

test('malformed input is rejected, not trusted', async () => {
  const v = vectors.records[0];
  assert.throws(() => canonicalBytes({ ...recordOf(v), marks: '87.5' }));
  assert.throws(() => canonicalBytes({ ...recordOf(v), studentName: 'bad\uD800' }));
  assert.throws(() => canonicalBytes({ ...recordOf(v), studentName: '\uDC00bad' }));
  assert.throws(() => canonicalBytes({ ...recordOf(v), studentName: 'a\uD800b' }));
  canonicalBytes({ ...recordOf(v), studentName: 'Emoji \uD83D\uDE42 ok' }); // a valid pair is fine
  assert.throws(() => hexToBytes('zz'));
  await assert.rejects(computeRoot(new Uint8Array(32), 0, 2, []), /too short/);
  await assert.rejects(computeRoot(new Uint8Array(32), 0, 1, [new Uint8Array(32)]), /too long/);
});

function bump(mark) {
  const [whole, frac] = mark.split('.');
  const hundredths = Number(whole) * 100 + Number(frac) + 1;
  return `${Math.floor(hundredths / 100)}.${String(hundredths % 100).padStart(2, '0')}`;
}

function flipHex(hex) {
  const bytes = hexToBytes(hex);
  bytes[bytes.length - 1] ^= 1;
  return bytesToHex(bytes);
}
