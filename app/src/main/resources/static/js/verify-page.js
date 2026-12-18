// Student verification page. All text is inserted with textContent, never as HTML.
import { Status, evaluate } from './verify-core.js';

const $ = (id) => document.getElementById(id);

function show(state, title, detail) {
  document.body.dataset.state = state;
  $('status-title').textContent = title;
  $('status-detail').textContent = detail;
}

function cell(row, text) {
  const td = document.createElement('td');
  td.textContent = text;
  row.appendChild(td);
  return td;
}

function renderRecords(api, result) {
  const okById = new Map(result.records.map((r) => [r.recordId, r.ok]));
  const tbody = $('records');
  tbody.replaceChildren();
  for (const r of api.records) {
    const row = document.createElement('tr');
    const ok = okById.get(r.recordId) === true;
    row.className = ok ? 'ok' : 'bad';
    cell(row, `${r.subjectCode} ${r.subjectName}`);
    cell(row, `${r.marks} / ${r.maxMarks}`);
    cell(row, Number(r.marks) >= Number(r.passMarks) ? 'Pass' : 'Not passed');
    cell(row, ok ? '✓ matches the seal' : '✗ does not match');
    tbody.appendChild(row);
  }
  const first = api.records[0];
  $('student').textContent = `${first.studentName} (${first.studentId})`;
  $('series').textContent = `${api.seriesTitle} · ${api.term}`;
  $('version').textContent = api.version > 1
    ? `Version ${api.version}, corrected: ${api.correctionReason}`
    : 'Version 1';
  $('batch-id').textContent = api.batchId;
  $('root').textContent = api.root;
  $('sealed-at').textContent = api.sealedAt;
  const link = $('statement-link');
  link.href = api.statementUrl;
  link.textContent = api.statementUrl;
  $('result').hidden = false;
}

async function fetchStatement(url) {
  try {
    const response = await fetch(url, { cache: 'no-store', credentials: 'omit', referrerPolicy: 'no-referrer' });
    return response.ok ? await response.json() : null;
  } catch {
    return null;
  }
}

async function main() {
  const token = new URLSearchParams(location.hash.slice(1)).get('t');
  // Remove the token from the address bar and history so it is not left on shared devices.
  history.replaceState(null, '', location.pathname);
  if (!token) {
    show('error', 'No code found', 'Scan the QR code on your result slip to open this page.');
    return;
  }
  if (!globalThis.crypto?.subtle) {
    show('error', 'Your browser cannot check this page', 'Open the link in an up-to-date browser over HTTPS.');
    return;
  }
  show('working', 'Checking…', 'Fetching your result and the public seal.');

  let response;
  try {
    response = await fetch('/api/verify', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ token }),
      credentials: 'omit',
      cache: 'no-store',
    });
  } catch {
    show('error', 'Could not reach MarkSeal', 'Check your connection and scan the code again.');
    return;
  }
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    show('error', response.status === 429 ? 'Please wait' : 'Code not recognised',
      body.error ?? 'Something went wrong. Please try again later.');
    return;
  }
  const api = await response.json();
  const statement = await fetchStatement(api.statementUrl);
  const result = await evaluate(api, statement);
  renderRecords(api, result);

  if (result.status === Status.VERIFIED) {
    show('verified', 'Verified: your result matches the public seal',
      'Your browser recomputed the seal from your record and it matches the root published on GitHub, '
      + 'which MarkSeal cannot change without it being visible.');
  } else if (result.status === Status.UNPUBLISHED) {
    show('unpublished', 'Not independently verified yet',
      'Your record matches the seal stored by MarkSeal, but the public statement on GitHub could not be '
      + 'loaded, so this check is not independent. Try again later.');
  } else {
    show('mismatch', 'Warning: this result does NOT match the seal', result.reason
      + ' This result may have been altered after publication. Contact the examinations office.');
  }
}

main();
