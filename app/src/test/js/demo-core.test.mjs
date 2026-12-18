// Runs the "try to cheat" logic on the real /api/demo/batch response saved by DemoWebTest.
// Imports the files exactly as served (target/classes/static/js).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  normaliseMark, checkBatch, recomputePath, locate, recomputedNodes,
} from '../../../target/classes/static/js/demo-core.js';
import { height } from '../../../target/classes/static/js/markseal-merkle.js';

const batch = JSON.parse(readFileSync(new URL('../../../target/demo-fixture.json', import.meta.url), 'utf8'));
const n = batch.recordCount;
const h = height(n);
const otherMark = (marks) => (marks === '55.00' ? '56.00' : '55.00');

test('marks typed by a visitor are normalised, or refused', () => {
  assert.equal(normaliseMark('74'), '74.00');
  assert.equal(normaliseMark(' 074.5 '), '74.50');
  assert.equal(normaliseMark('0'), '0.00');
  assert.equal(normaliseMark('9999.99'), '9999.99');
  for (const bad of ['', '-1', '1.234', '10000', 'abc', '1e2', '7,5', '.5']) {
    assert.equal(normaliseMark(bad), null, bad);
  }
});

test('the browser rebuilds exactly the tree the Java server built', async () => {
  assert.equal(n, 60);
  assert.equal(await checkBatch(batch), true);
});

test('checkBatch notices a changed record or a changed stored hash', async () => {
  const record = structuredClone(batch);
  record.records[7].marks = otherMark(record.records[7].marks);
  assert.equal(await checkBatch(record), false);
  const node = structuredClone(batch);
  node.levels[2][3] = node.levels[2][3].replace(/^./, (c) => (c === '0' ? '1' : '0'));
  assert.equal(await checkBatch(node), false);
});

test('changing any one mark changes every hash up to the root, and only O(log n) are recomputed', async () => {
  for (let leaf = 0; leaf < n; leaf++) {
    const record = { ...batch.records[leaf], marks: otherMark(batch.records[leaf].marks) };
    const result = await recomputePath(batch, leaf, record);
    assert.equal(result.rootMatches, false, `leaf ${leaf}`);
    assert.equal(result.path.length, h + 1);
    assert.ok(result.path.every((p) => p.changed), `every node on the path changes (leaf ${leaf})`);
    assert.equal(result.hashesComputed, result.siblings.length + 1);
    assert.ok(result.hashesComputed <= h + 1);

    const found = locate(batch, recomputedNodes(result));
    assert.deepEqual(found.leaves, [leaf], 'the altered record is identified');
    assert.ok(found.comparisons <= 2 * h + 1, `${found.comparisons} comparisons for leaf ${leaf}`);
  }
});

test('an unpaired node is promoted without hashing', async () => {
  // 60 leaves: level sizes 60, 30, 15, 8, ... so the last leaf's path is unpaired at level 2.
  const last = n - 1;
  const result = await recomputePath(batch, last, { ...batch.records[last], marks: '1.00' });
  assert.equal(result.siblings.length, h - 1);
  assert.ok(!result.siblings.some((s) => s.level === 2));
  assert.deepEqual(locate(batch, recomputedNodes(result)).leaves, [last]);
});

test('the unchanged mark, or any other field and the salt, behave as expected', async () => {
  const same = await recomputePath(batch, 5, batch.records[5]);
  assert.equal(same.rootMatches, true);
  assert.ok(same.path.every((p) => !p.changed));
  assert.deepEqual(locate(batch, recomputedNodes(same)), {
    leaves: [], steps: [{ level: h, index: 0, differs: false }], comparisons: 1,
  });

  const flip = (hex) => hex.slice(0, -1) + (hex.endsWith('0') ? '1' : '0');
  for (const change of [{ studentName: 'Someone Else' }, { passMarks: '30.00' }, { salt: flip(batch.records[5].salt) }]) {
    const result = await recomputePath(batch, 5, { ...batch.records[5], ...change });
    assert.equal(result.rootMatches, false, JSON.stringify(change));
  }
});
