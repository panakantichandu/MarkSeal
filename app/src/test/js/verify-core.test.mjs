// Runs the browser's verification logic on a real /api/verify response and the real statement,
// both saved by VerifyApiTest. Imports the files exactly as served (target/classes/static/js).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { Status, evaluate } from '../../../target/classes/static/js/verify-core.js';

const fixture = JSON.parse(readFileSync(new URL('../../../target/verify-fixture.json', import.meta.url), 'utf8'));
const clone = (value) => structuredClone(value);
const flip = (hex) => hex.slice(0, -1) + (hex.endsWith('0') ? '1' : '0');

test('fixture is a real multi-record response', () => {
  assert.ok(fixture.api.records.length >= 2);
  assert.equal(fixture.statement.batchId, fixture.api.batchId);
});

test('verified against the published statement', async () => {
  const result = await evaluate(fixture.api, fixture.statement);
  assert.equal(result.status, Status.VERIFIED);
  assert.ok(result.records.every((r) => r.ok));
});

test('without a statement the result is only "unpublished"', async () => {
  const result = await evaluate(fixture.api, null);
  assert.equal(result.status, Status.UNPUBLISHED);
});

test('an altered mark is caught and the record identified', async () => {
  const api = clone(fixture.api);
  const target = api.records[1];
  target.marks = target.marks === '99.00' ? '98.00' : '99.00';
  const result = await evaluate(api, fixture.statement);
  assert.equal(result.status, Status.MISMATCH);
  assert.deepEqual(result.records.filter((r) => !r.ok).map((r) => r.recordId), [target.recordId]);
});

test('every altered field, salt or proof node is caught', async () => {
  const mutations = [
    (api) => { api.records[0].studentName += 'x'; },
    (api) => { api.records[0].subjectCode += 'x'; },
    (api) => { api.records[0].passMarks = '0.00'; },
    (api) => { api.records[0].salt = flip(api.records[0].salt); },
    (api) => { api.records[0].siblings[0] = flip(api.records[0].siblings[0]); },
    (api) => { api.records[0].siblings.pop(); },
    (api) => { api.records[0].leafIndex += 1; },
  ];
  for (const mutate of mutations) {
    const api = clone(fixture.api);
    mutate(api);
    const result = await evaluate(api, fixture.statement);
    assert.equal(result.status, Status.MISMATCH, mutate.toString());
  }
});

test('the server cannot substitute its own root or record count', async () => {
  // A server whose root was replaced: its proofs no longer reach the published root.
  const api = clone(fixture.api);
  api.root = flip(api.root);
  assert.equal((await evaluate(api, fixture.statement)).status, Status.MISMATCH);

  const counted = clone(fixture.api);
  counted.recordCount += 1;
  assert.equal((await evaluate(counted, fixture.statement)).status, Status.MISMATCH);
});

test('a statement for another batch, format or root is rejected', async () => {
  const cases = [
    (s) => { s.batchId = '00000000-0000-0000-0000-000000000000'; },
    (s) => { s.format = 'other/1'; },
    (s) => { s.algorithm = 'SHA1'; },
    (s) => { s.root = flip(s.root); },
    (s) => { s.root = 'not hex'; },
    (s) => { s.recordCount = 0; },
  ];
  for (const change of cases) {
    const statement = clone(fixture.statement);
    change(statement);
    const result = await evaluate(fixture.api, statement);
    assert.equal(result.status, Status.MISMATCH, change.toString());
    assert.ok(result.reason);
  }
});

test('a response with no records is never "verified"', async () => {
  const api = clone(fixture.api);
  api.records = [];
  assert.equal((await evaluate(api, fixture.statement)).status, Status.MISMATCH);
});
