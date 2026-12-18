<h1 align="center">
  <img src="docs/banner.svg" alt="MarkSeal: tamper-evident college results, checked in the student's own browser" width="960">
</h1>

<p align="center">
  <a href="https://github.com/panakantichandu/MarkSeal/actions/workflows/ci.yml"><img src="https://github.com/panakantichandu/MarkSeal/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI status"></a>
</p>

Tamper-evident college results. Staff upload marks as CSV, MarkSeal checks every row, then seals
the batch with a Merkle tree and gives you a small JSON statement containing the tree's root. You
commit that statement to a public GitHub repository. Each student gets a QR code; scanning it
opens a page where **the student's own browser** recomputes their record's hash path and compares
it with the root published on GitHub.

MarkSeal is **tamper-evident, not tamper-proof**: it cannot stop anyone with database access from
changing a mark, but such a change no longer matches the published root, and it is detected.

All data in this repository is synthetic.

## Contents

- [Features](#features)
- [How the seal works](#how-the-seal-works-ms1-sha256)
- [What a green check proves, and what it does not](#what-a-green-check-proves-and-what-it-does-not)
- [Running locally](#running-locally)
- [Staff workflow](#staff-workflow)
- [Deploying (Neon + Render)](#deploying-neon--render)
- [Tests](#tests)
- [Measured performance](#measured-performance)
- [Security](#security)
- [Project layout](#project-layout)

## Features

| Feature | Where |
|---|---|
| **Ingest.** Streams the CSV and validates every row. The report gives row, field, problem and how to fix it. Marks are never changed silently: more than two decimals is an error, not rounding. Any error stores nothing. | `/admin/series/{id}` |
| **Seal.** Turns a draft into an immutable batch (enforced by database triggers) and produces the statement JSON to commit to GitHub. | `/admin/batches/{id}` |
| **Verify.** A QR code holds a 128-bit random token. The page shows only that student's records and checks them in the browser against the GitHub statement: green (verified), amber (statement not yet visible), red (mismatch). | `/v#t=…` |
| **Corrections.** Sealed marks are never updated. A correction creates a new version with a reason, linked to the previous root. QR codes always show the latest sealed version. | `/admin/series/{id}` |
| **Audit.** Rebuilds the whole tree from the stored records, compares it with the sealed root and the GitHub statement, and locates altered records. | `/admin/batches/{id}` |
| **Analytics.** Pass rate, average, median, subject difficulty, term trends and unusual changes between versions, all computed in SQL. | `/admin/analytics`, `/admin/series/{id}/analytics` |
| **"Try to cheat" demo.** Public and stateless. Change one mark of a sealed synthetic batch and watch the hashes change from the record to the root. The page turns red and the altered record is located. | `/demo` |

## How the seal works (MS1-SHA256)

<p align="center">
  <img src="docs/tamper.svg" alt="Animation: four records are hashed up to one root that matches the root published on GitHub. Changing one mark from 37.00 to 87.00 changes every hash above it, so the root no longer matches." width="960">
</p>

This is the complete algorithm, so anyone can check a result without MarkSeal's code.
`merkle/src/test/resources/test-vectors/ms1-vectors.json` holds vectors that both the Java and
the JavaScript implementations are tested against.

- **Record ID:** `studentId:term:subjectCode`. Leaves are ordered by record ID (plain code-point
  order).
- **Canonical record bytes:** these nine fields in this order: `recordId, studentId, studentName,
  term, subjectCode, subjectName, marks, maxMarks, passMarks`. Each is written as a 4-byte
  big-endian length followed by its UTF-8 bytes. Marks are text with exactly two decimals and no
  leading zeros, for example `87.00`.
- **Leaf:** `SHA-256(0x00 ‖ salt ‖ canonical bytes)`. The salt is 16 random bytes per record,
  from `SecureRandom`, so nobody can guess a mark by trying values against a published hash.
- **Node:** `SHA-256(0x01 ‖ left ‖ right)`. The 0x00/0x01 prefixes keep a leaf from ever being
  passed off as a node.
- **Odd levels:** an unpaired last node is promoted to the next level **unchanged**. It is never
  duplicated, because duplicating it would let two different batches share a root.
- **Proof:** the sibling hashes from the leaf up to the root. Whether a sibling is on the left or
  right comes from the leaf's index, never from the server. The verifier takes the record count
  from the published statement, not from the server.

The statement committed to GitHub (`statements/<batchId>.json`):

```json
{
  "format": "markseal-statement/1",
  "batchId": "6c1f…",
  "seriesCode": "BSC-CS-2026-T1",
  "version": 2,
  "recordCount": 1250,
  "algorithm": "MS1-SHA256",
  "root": "64 lowercase hex characters",
  "previousRoot": "the root of version 1, or null for version 1",
  "sealedAt": "2026-12-17T10:00:00.123456Z"
}
```

## What a green check proves, and what it does not

- **Green** means: this record, with its salt and hash path, leads to exactly the root in the
  public statement. If the statement was committed when the batch was sealed, Git's history shows
  that the record has not changed since.
- **A changed mark** cannot produce the same root without breaking SHA-256, so a changed mark
  shows red, and a full audit locates it.
- **The page's JavaScript is served by MarkSeal.** Someone who controls the server could serve a
  page that always shows green. This is why MarkSeal is tamper-*evident*: independent checks (the
  audit, the published algorithm and test vectors above, or your own script) do not depend on the
  server's JavaScript.
- **Amber** means the statement could not be loaded from GitHub (not committed yet, or GitHub's
  cache has not caught up, which can take a few minutes). The record matched only the server's
  own root, so the check is not independent.

## Running locally

**Requirements:** Java 21, Maven 3.9, Node.js 20+ (for the browser-code tests), and PostgreSQL
18. Docker is optional: the tests start their own PostgreSQL through Testcontainers if Docker is
available.

1. **Set the environment.** Copy `.env.example` to `.env` (git-ignored) and fill it in, or export
   the same variables.

   | Variable | Meaning |
   |---|---|
   | `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | JDBC URL, e.g. `jdbc:postgresql://localhost:5432/markseal` |
   | `PUBLIC_BASE_URL` | Address put in QR codes, no trailing slash |
   | `STATEMENTS_BASE_URL` | Raw URL of the statements folder, ending in `/`, e.g. `https://raw.githubusercontent.com/OWNER/REPO/main/statements/` |
   | `ADMIN_USERNAME`, `ADMIN_PASSWORD_HASH` | The single admin account; only a BCrypt hash is configured |
   | `SEED_DEMO_DATA` | `true` loads 5,000 synthetic records (4 terms × 250 students × 5 subjects) on start |

2. **Create the admin password hash.** The command asks twice and does not echo; with a pipe it
   reads the first line instead. It needs at least 12 characters and does not start the web app.

   ```sh
   mvn -B -DskipTests package
   java -jar app/target/markseal-app-0.1.0-SNAPSHOT.jar hash-password
   # or, with the Docker image:
   docker build -t markseal .
   docker run --rm -it markseal hash-password
   ```

3. **Run.**

   ```sh
   java -jar app/target/markseal-app-0.1.0-SNAPSHOT.jar
   ```

   Then open `http://localhost:8080` (the port comes from `PORT`, default 8080). The database
   schema is created by Flyway on start.

## Staff workflow

1. **Create a series** (for example one programme's end-of-term results) at `/admin`.
2. **Upload the CSV.** UTF-8, at most 5 MB, with the header
   `student_id,student_name,subject_code,subject_name,marks,max_marks,pass_marks`. Fix any
   reported rows and upload again; nothing is stored until the file has no problems.
3. **Seal the version.** It cannot be changed afterwards.
4. **Download the statement** and commit it to your public repository as
   `statements/<batchId>.json`. Students see amber until it is visible there.
5. **Issue the QR codes** (`Student QR codes` on the series page) as a printable sheet or a CSV of
   links. Tokens are shown only once, because only their hashes are stored. Issuing again
   replaces every earlier code of the series.
6. **Correct a mark** by uploading only the changed rows with a reason. This creates a new draft
   version; seal it and commit its statement too. Existing QR codes then show the new version.
7. **Run an audit** on a batch at any time.

## Deploying (Neon + Render)

1. **Database:** create a PostgreSQL database on [Neon](https://neon.tech) and note its JDBC URL
   (`jdbc:postgresql://<host>/<db>?sslmode=require`), user and password.
2. **Statements:** create a public GitHub repository with a `statements/` folder.
3. **App:** in Render, create a Blueprint from this repository. `render.yaml` defines one Docker
   web service on the free plan (512 MB), with `/actuator/health` as the health check. Render
   asks for each secret; none is stored in the repository.
4. **First start:** `SEED_DEMO_DATA` is `true` in `render.yaml`, so the first start loads the
   synthetic demo data. Set it to `false` for real use.

How the image is sized for 512 MB: it is a JRE-only Alpine image running as a non-root user,
with `-XX:+UseSerialGC -XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError` and a database pool
of 5 connections.

**Client addresses behind a proxy:** rate limiting uses the client address from
`X-Forwarded-For`. That header is trusted only when the request comes from a private-network
proxy (Tomcat's default list). If your host's proxy uses other addresses, set
`SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES` to a regular expression matching them. Otherwise every
visitor appears to come from the proxy and shares one limit.

## Tests

```sh
mvn -B verify
```

This runs:

- the Merkle library tests: 0/1/2/3/7/8/1000 leaves, empty batches rejected, and a property
  test showing that changing any field, the salt or any proof node fails;
- the shared Java/JavaScript test vectors;
- integration tests against PostgreSQL for upload, seal, verify, correct, audit, analytics, the
  demo, the seeder and the security controls;
- Node tests of the browser code, run on real API responses that the Java tests save.

The integration tests start PostgreSQL 18 with Testcontainers. To use an existing server
instead, set `MARKSEAL_TEST_DB_URL`, `MARKSEAL_TEST_DB_USERNAME` and `MARKSEAL_TEST_DB_PASSWORD`.

CI (`.github/workflows/ci.yml`) runs `mvn verify` and then builds the Docker image. It starts the
image with a 512 MB memory limit and the demo seed, and checks health, the demo API and that the
process is not root. Dependabot (`.github/dependabot.yml`) proposes dependency updates weekly.

The sealing benchmark runs only on request:

```sh
mvn -B -pl app -am test -Dgroups=benchmark -DexcludedTestGroups= -Dtest=SealBenchmarkTest \
    -Dsurefire.failIfNoSpecifiedTests=false
```

## Measured performance

**Test setup:** Intel Core i5-1035G1 (8 logical processors), Windows 11, PostgreSQL 18 on the
same machine, JVM heap limited to 512 MB, median of 3 runs. Your numbers will differ.

| Records | Ingest (CSV → draft) | Seal (copy, hash, store nodes) | Merkle hashing alone |
|---:|---:|---:|---:|
| 1,000 | 106 ms | 78 ms | 4 ms |
| 10,000 | 646 ms | 1,152 ms | 24 ms |
| 100,000 | 7,091 ms | 11,232 ms | 202 ms |

Sealing time is dominated by the database writes. Hashing 100,000 records takes about 0.2 s.

**Memory:** the packaged app ran with the container's heap (`-Xmx307m`, i.e. 60% of 512 MB) and
`-XX:+UseSerialGC`, outside a container. Over the demo seed (5,000 records), a 50,000-row
upload, sealing it, a full audit, the analytics pages and the demo, its peak working set was
266 MB.

**Complexity of the core operations:**

| Operation | Cost |
|---|---|
| Ingest | O(n), in JDBC batches of 500; duplicates are caught by a database constraint |
| Sealing | O(n) hashes, O(log n) memory for the tree; nodes are stored by `(batch_id, level, node_index)` |
| Proof creation | O(log n) node lookups, in one query for all of a student's records |
| Proof verification | O(log n) time, O(1) extra space |
| Demo | O(log n) to recompute a changed path |
| Audit | O(n) to rebuild the tree, then O(k log n) to locate k altered records |

## Security

**Controls in place:**

- **Admin account:** one account from the environment, BCrypt hash only. Failed sign-ins are
  limited per client address (10 per 15 minutes, then HTTP 429). There is deliberately no account
  lock-out, which would let anyone lock the admin out.
- **Web protections:**
  - CSRF protection on every form.
  - Session cookie `HttpOnly` and `SameSite=Strict`, and `Secure` over HTTPS.
  - Content-Security-Policy `script-src 'self'`, with no inline scripts and no CDN.
  - `frame-ancestors 'none'`, `Referrer-Policy: no-referrer`, `nosniff` and a restrictive
    `Permissions-Policy`.
- **Verification tokens:** 128 random bits each. Only SHA-256 hashes are stored. The token sits
  in the URL fragment, so it never reaches server or proxy logs, and the page removes it from the
  address bar. Verification is rate-limited per address (20 per minute), and its request body is
  capped at 1 KB while it is being read.
- **Uploads:** at most 5 MB. All SQL is parameterised. CSV exports neutralise spreadsheet
  formulas.
- **Logs:** no tokens, salts or student details. PostgreSQL error details, which quote row values,
  are kept out of exception messages (`logServerErrorDetail=false`).
- **Sealed data:** append-only, enforced by database triggers. These guard against accidents, not
  against a database owner; the published root is what makes tampering evident.
- **Secrets:** none in the repository; see `.env.example`.

**Known limits:**

- **Single instance:** the rate limits are held in memory, which is correct only for a single
  instance.
- **Server-delivered JavaScript:** the browser check runs code served by MarkSeal (see
  [above](#what-a-green-check-proves-and-what-it-does-not)).
- **Synchronous sealing:** about 11 s for 100,000 records on the machine above.

## Project layout

```
merkle/   MS1-SHA256 in plain Java (no dependencies) and in browser JavaScript, with test vectors
app/      Spring Boot application, one package per feature:
          ingest, seal, verify, analytics, demo, common
Dockerfile, render.yaml, .github/   build, deployment and CI
```
