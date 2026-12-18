// "Try to cheat" page. All text is inserted with textContent, never as HTML.
import {
  normaliseMark, checkBatch, recomputePath, locate, recomputedNodes,
} from './demo-core.js';

const $ = (id) => document.getElementById(id);
const short = (hex) => `${hex.slice(0, 16)}…`;
let batch;

function show(state, title, detail) {
  document.body.dataset.state = state;
  $('status-title').textContent = title;
  $('status-detail').textContent = detail;
}

function cells(row, ...texts) {
  for (const text of texts) {
    const td = document.createElement('td');
    td.textContent = text;
    row.appendChild(td);
  }
}

/** One grid column per leaf; a node at level L spans the 2^L leaves below it. */
function drawTree() {
  const n = batch.recordCount;
  const tree = $('tree');
  tree.replaceChildren();
  tree.style.setProperty('--leaves', n);
  for (let level = batch.levels.length - 1; level >= 0; level--) {
    batch.levels[level].forEach((hash, index) => {
      const node = document.createElement('div');
      const start = index * 2 ** level;
      node.className = 'node';
      node.id = `node-${level}-${index}`;
      node.title = `Level ${level}, node ${index}: ${hash}`;
      node.style.gridColumn = `${start + 1} / span ${Math.min(2 ** level, n - start)}`;
      node.style.gridRow = `${batch.levels.length - level}`;
      tree.appendChild(node);
    });
  }
}

/** alteredLeaves come from locate(); shown marks are the visitor's version of those records. */
function drawRecords(alteredLeaves = [], shownMarks = new Map()) {
  const tbody = $('records');
  tbody.replaceChildren();
  for (const r of batch.records) {
    const row = document.createElement('tr');
    if (alteredLeaves.includes(r.leafIndex)) row.className = 'bad';
    cells(row, String(r.leafIndex), r.recordId, `${r.studentId} ${r.studentName}`,
      `${r.subjectCode} ${r.subjectName}`,
      shownMarks.has(r.leafIndex) ? `${r.marks} → ${shownMarks.get(r.leafIndex)} (altered)` : r.marks);
    tbody.appendChild(row);
  }
}

function reset() {
  for (const node of $('tree').children) {
    node.className = 'node';
    node.style.transitionDelay = '';
  }
  $('path').replaceChildren();
  $('path-note').textContent = 'Change a mark to see the hashes on its path.';
  $('locate-steps').replaceChildren();
  $('locate-summary').textContent = 'An auditor starts at the root and only looks inside the parts whose '
    + 'hashes no longer match.';
  $('form-error').hidden = true;
  drawRecords();
  show('verified', `Sealed: all ${batch.recordCount} records match the root`,
    `Your browser recomputed every record hash and every node up to the root, and all of them match `
    + `the sealed root ${short(batch.root)}. Now pick a result and change its mark.`);
}

async function cheat(event) {
  event.preventDefault();
  const leafIndex = Number($('record').value);
  const original = batch.records[leafIndex];
  const marks = normaliseMark($('mark').value);
  if (marks === null) {
    $('form-error').textContent = 'Enter a mark from 0 to 9999.99, with at most two decimals, for example 74 or 74.5.';
    $('form-error').hidden = false;
    return;
  }
  reset();
  const altered = { ...original, marks };
  const result = await recomputePath(batch, leafIndex, altered);
  const found = locate(batch, recomputedNodes(result));

  for (const s of result.siblings) $(`node-${s.level}-${s.index}`).classList.add('sibling');
  for (const p of result.path) {
    if (!p.changed) continue;
    const node = $(`node-${p.level}-${p.index}`);
    node.style.transitionDelay = `${p.level * 90}ms`; // the change climbs from the record to the root
    node.classList.add('changed');
  }

  const tbody = $('path');
  for (const p of [...result.path].reverse()) {
    const row = document.createElement('tr');
    if (p.changed) row.className = 'bad';
    cells(row, p.level === batch.levels.length - 1 ? `${p.level} (root)` : p.level === 0 ? '0 (record)' : String(p.level),
      String(p.index), short(p.sealed), p.changed ? short(p.now) : 'unchanged');
    tbody.appendChild(row);
  }
  $('path-note').textContent = `${result.hashesComputed} hashes recomputed for ${batch.recordCount} records: `
    + 'only the path from the record to the root, not the whole tree.';

  for (const step of found.steps) {
    const li = document.createElement('li');
    li.textContent = `Level ${step.level}, node ${step.index}: ${step.differs ? 'differs, look inside' : 'matches, skip'}`;
    if (step.differs) li.className = 'differs';
    $('locate-steps').appendChild(li);
  }
  drawRecords(found.leaves, new Map(found.leaves.includes(leafIndex) ? [[leafIndex, marks]] : []));

  if (result.rootMatches) {
    show('verified', 'No change: the seal still matches',
      `${marks} is the sealed mark of ${original.recordId}, so every hash is the same. Try a different mark.`);
    $('locate-summary').textContent = 'The root matches, so there is nothing to look for.';
    return;
  }
  const names = found.leaves.map((i) => batch.records[i].recordId).join(', ');
  $('locate-summary').textContent = `Found in ${found.comparisons} comparisons instead of ${batch.recordCount}: `
    + `leaf ${found.leaves.join(', ')}, ${names}.`;
  show('mismatch', 'Caught: the seal no longer matches',
    `Changing ${original.recordId} from ${original.marks} to ${marks} changed ${result.path.filter((p) => p.changed).length} `
    + `hashes, all the way up to the root. The recomputed root ${short(result.path.at(-1).now)} is not the `
    + `published root ${short(batch.root)}, so anyone holding the published root can tell the batch was altered.`);
}

async function main() {
  if (!globalThis.crypto?.subtle) {
    show('error', 'Your browser cannot run this demo', 'Open the page in an up-to-date browser over HTTPS.');
    return;
  }
  try {
    const response = await fetch('/api/demo/batch', { credentials: 'omit' });
    if (!response.ok) throw new Error(String(response.status));
    batch = await response.json();
  } catch {
    show('error', 'Could not load the demo', 'Check your connection and reload the page.');
    return;
  }
  const select = $('record');
  for (const r of batch.records) {
    const option = document.createElement('option');
    option.value = String(r.leafIndex);
    option.textContent = `${r.studentId} ${r.studentName} · ${r.subjectCode} ${r.subjectName}: ${r.marks}`;
    select.appendChild(option);
  }
  select.addEventListener('change', () => { $('mark').value = batch.records[Number(select.value)].marks; });
  $('mark').value = batch.records[0].marks;
  drawTree();

  if (!(await checkBatch(batch))) {
    show('mismatch', 'The demo batch does not match its root',
      'The recomputed hashes differ from the stored ones, so this browser or the server is not working correctly.');
    return;
  }
  $('cheat').addEventListener('submit', cheat);
  $('undo').addEventListener('click', () => {
    $('mark').value = batch.records[Number(select.value)].marks;
    reset();
  });
  $('cheat').hidden = false;
  $('explain').hidden = false;
  reset();
}

main();
