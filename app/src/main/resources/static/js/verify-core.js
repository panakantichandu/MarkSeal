// Decides whether a student's records match the published seal. No DOM here, so Node can test it.
import { ALGORITHM, verifyRecord } from './markseal-merkle.js';

export const STATEMENT_FORMAT = 'markseal-statement/1';

/** Outcomes, from most to least trustworthy. */
export const Status = Object.freeze({
  VERIFIED: 'verified',       // proofs reach the root published on GitHub
  UNPUBLISHED: 'unpublished', // statement unavailable; proofs reach only this server's root
  MISMATCH: 'mismatch',       // something does not match: treat the result as altered
});

/**
 * Returns a problem description if the published statement does not describe this server's
 * batch, or null if it is consistent.
 */
export function statementProblem(statement, api) {
  if (statement === null || typeof statement !== 'object') return 'The published statement is not valid JSON.';
  if (statement.format !== STATEMENT_FORMAT) return 'The published statement has an unknown format.';
  if (statement.batchId !== api.batchId) return 'The published statement is for a different batch.';
  if (statement.algorithm !== ALGORITHM) return 'The published statement uses a different algorithm.';
  if (typeof statement.root !== 'string' || !/^[0-9a-f]{64}$/.test(statement.root)) {
    return 'The published statement has no valid root.';
  }
  if (!Number.isInteger(statement.recordCount) || statement.recordCount < 1) {
    return 'The published statement has no valid record count.';
  }
  if (statement.recordCount !== api.recordCount) {
    return 'The number of records differs from the published statement.';
  }
  if (statement.root !== api.root) {
    return 'This server\'s root differs from the published root.';
  }
  return null;
}

/**
 * Recomputes every record's proof in the browser.
 * With a published statement, the root and record count come from it, never from the server.
 * Without one, the server's root is used and the result is only "unpublished".
 *
 * @returns {Promise<{status: string, reason: string|null, records: {recordId: string, ok: boolean}[]}>}
 */
export async function evaluate(api, statement) {
  const published = statement !== null && statement !== undefined;
  if (published) {
    const problem = statementProblem(statement, api);
    if (problem) {
      return { status: Status.MISMATCH, reason: problem, records: await check(api, statement.root, statement.recordCount) };
    }
  }
  const root = published ? statement.root : api.root;
  const count = published ? statement.recordCount : api.recordCount;
  const records = await check(api, root, count);
  if (records.length === 0 || records.some((r) => !r.ok)) {
    return { status: Status.MISMATCH, reason: 'At least one record does not match the sealed root.', records };
  }
  return { status: published ? Status.VERIFIED : Status.UNPUBLISHED, reason: null, records };
}

async function check(api, rootHex, leafCount) {
  const out = [];
  for (const r of api.records ?? []) {
    const ok = await verifyRecord(r, r.salt, r.leafIndex, leafCount, r.siblings, rootHex);
    out.push({ recordId: r.recordId, ok });
  }
  return out;
}
