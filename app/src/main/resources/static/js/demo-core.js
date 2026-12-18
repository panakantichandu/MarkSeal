// "Try to cheat" demo logic. No DOM here, so Node can test it.
// A batch is the /api/demo/batch response: records with salts, and every stored hash by level.
import {
  canonicalBytes, leafHash, nodeHash, levelSize, height, hexToBytes, bytesToHex, equalBytes,
} from './markseal-merkle.js';

const MARK_INPUT = /^([0-9]{1,4})(?:\.([0-9]{1,2}))?$/;

/** "47" -> "47.00", "047.5" -> "47.50"; null if it is not a mark from 0 to 9999.99. */
export function normaliseMark(text) {
  const match = MARK_INPUT.exec(String(text).trim());
  if (!match) return null;
  return `${Number(match[1])}.${(match[2] ?? '').padEnd(2, '0')}`;
}

function sameHash(aHex, bHex) {
  return equalBytes(hexToBytes(aHex), hexToBytes(bHex));
}

async function leafOf(record) {
  return leafHash(hexToBytes(record.salt), canonicalBytes(record));
}

/**
 * Recomputes the whole tree from the records and checks it against every stored hash and the root.
 * Shows that this browser and the Java server hash identically. O(n).
 */
export async function checkBatch(batch) {
  const n = batch.recordCount;
  let level = await Promise.all(batch.records.map(leafOf));
  for (let l = 0; ; l++) {
    if (level.length !== levelSize(n, l) || !level.every((h, i) => sameHash(bytesToHex(h), batch.levels[l][i]))) {
      return false;
    }
    if (level.length === 1) return sameHash(bytesToHex(level[0]), batch.root);
    const next = [];
    for (let i = 0; i < level.length; i += 2) {
      next.push(i + 1 < level.length ? await nodeHash(level[i], level[i + 1]) : level[i]); // promote unpaired
    }
    level = next;
  }
}

/**
 * Recomputes the hashes from one (possibly altered) record up to the root, reusing the stored
 * sibling hashes. Only the path changes, so this is O(log n) hashes.
 * Returns { path: [{level, index, sealed, now, changed}] leaf first, siblings: [{level, index}],
 *           hashesComputed, rootMatches }.
 */
export async function recomputePath(batch, leafIndex, record) {
  const n = batch.recordCount;
  let hash = await leafOf(record);
  let hashesComputed = 1;
  let index = leafIndex;
  const path = [];
  const siblings = [];
  const step = (level) => {
    const now = bytesToHex(hash);
    const sealed = batch.levels[level][index];
    path.push({ level, index, sealed, now, changed: !sameHash(now, sealed) });
  };
  step(0);
  for (let level = 0; level < height(n); level++) {
    const sibling = index ^ 1;
    if (sibling < levelSize(n, level)) {
      const other = hexToBytes(batch.levels[level][sibling]);
      hash = (index & 1) === 0 ? await nodeHash(hash, other) : await nodeHash(other, hash);
      hashesComputed++;
      siblings.push({ level, index: sibling });
    } // else: unpaired, promoted unchanged
    index >>= 1;
    step(level + 1);
  }
  return { path, siblings, hashesComputed, rootMatches: !path.at(-1).changed };
}

/**
 * Finds the altered records the way an auditor would, knowing only the sealed tree and the
 * recomputed one: start at the root and descend only into children whose hashes differ.
 * For one altered record this compares O(log n) nodes, not n.
 * {@code recomputed} maps "level:index" to the recomputed hex hash; other nodes are unchanged.
 */
export function locate(batch, recomputed) {
  const n = batch.recordCount;
  const top = height(n);
  const current = (level, index) => recomputed.get(`${level}:${index}`) ?? batch.levels[level][index];
  const differs = (level, index) => !sameHash(current(level, index), batch.levels[level][index]);
  const steps = [{ level: top, index: 0, differs: differs(top, 0) }];
  if (!steps[0].differs) return { leaves: [], steps, comparisons: 1 };
  let frontier = [0];
  for (let level = top - 1; level >= 0; level--) {
    const next = [];
    for (const parent of frontier) {
      for (const child of [2 * parent, 2 * parent + 1]) {
        if (child >= levelSize(n, level)) continue;
        const d = differs(level, child);
        steps.push({ level, index: child, differs: d });
        if (d) next.push(child);
      }
    }
    frontier = next;
  }
  return { leaves: frontier, steps, comparisons: steps.length };
}

/** Map for {@link locate} from a {@link recomputePath} result. */
export function recomputedNodes(pathResult) {
  return new Map(pathResult.path.map((p) => [`${p.level}:${p.index}`, p.now]));
}
