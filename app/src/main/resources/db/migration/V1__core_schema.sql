-- MarkSeal core schema.
-- Sealed data (result_record, merkle_node, sealed batch rows) is append-only, enforced by
-- triggers. This is a guard against accidents and casual edits; it is not a defence against a
-- database owner, who can disable triggers. Tampering is made evident by the root published on
-- GitHub, not by these triggers.

CREATE TABLE result_series (
    id         uuid        PRIMARY KEY,
    code       text        NOT NULL UNIQUE CHECK (code ~ '^[A-Za-z0-9._-]{1,64}$'),
    title      text        NOT NULL CHECK (char_length(title) BETWEEN 1 AND 200),
    term       text        NOT NULL CHECK (term ~ '^[A-Za-z0-9-]{1,20}$'),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE batch (
    id                uuid        PRIMARY KEY,
    series_id         uuid        NOT NULL REFERENCES result_series (id),
    version           int         NOT NULL CHECK (version >= 1),
    status            text        NOT NULL CHECK (status IN ('DRAFT', 'SEALED')),
    previous_batch_id uuid        REFERENCES batch (id),
    previous_root     bytea       CHECK (octet_length(previous_root) = 32),
    root              bytea       CHECK (octet_length(root) = 32),
    record_count      int         CHECK (record_count >= 1),
    algorithm         text,
    correction_reason text        CHECK (char_length(correction_reason) <= 500),
    created_at        timestamptz NOT NULL DEFAULT now(),
    sealed_at         timestamptz,
    UNIQUE (series_id, version),
    CHECK ((status = 'SEALED') = (root IS NOT NULL AND record_count IS NOT NULL
                                  AND algorithm IS NOT NULL AND sealed_at IS NOT NULL)),
    CHECK ((version = 1) = (previous_batch_id IS NULL)),
    CHECK ((previous_batch_id IS NULL) = (previous_root IS NULL)),
    CHECK ((version = 1) = (correction_reason IS NULL))
);

-- At most one unsealed draft per series.
CREATE UNIQUE INDEX batch_one_draft_per_series ON batch (series_id) WHERE status = 'DRAFT';

-- Rows of a draft. Mutable until sealed, then moved to result_record and deleted.
-- record_id uses the "C" collation so its order is plain code-point order on every server.
CREATE TABLE staging_record (
    batch_id     uuid          NOT NULL REFERENCES batch (id) ON DELETE CASCADE,
    record_id    text          COLLATE "C" NOT NULL,
    student_id   text          NOT NULL,
    student_name text          NOT NULL,
    subject_code text          NOT NULL,
    subject_name text          NOT NULL,
    marks        numeric(6, 2) NOT NULL CHECK (marks >= 0),
    max_marks    numeric(6, 2) NOT NULL CHECK (max_marks > 0),
    pass_marks   numeric(6, 2) NOT NULL CHECK (pass_marks >= 0),
    salt         bytea         NOT NULL CHECK (octet_length(salt) = 16),
    source_row   int,          -- CSV row that set this record; NULL if copied from the previous version
    PRIMARY KEY (batch_id, record_id)
);

CREATE TABLE result_record (
    batch_id     uuid          NOT NULL REFERENCES batch (id),
    leaf_index   int           NOT NULL CHECK (leaf_index >= 0),
    record_id    text          COLLATE "C" NOT NULL,
    student_id   text          NOT NULL,
    student_name text          NOT NULL,
    term         text          NOT NULL,
    subject_code text          NOT NULL,
    subject_name text          NOT NULL,
    marks        numeric(6, 2) NOT NULL,
    max_marks    numeric(6, 2) NOT NULL,
    pass_marks   numeric(6, 2) NOT NULL,
    salt         bytea         NOT NULL CHECK (octet_length(salt) = 16),
    PRIMARY KEY (batch_id, leaf_index),
    UNIQUE (batch_id, record_id)
);

CREATE INDEX result_record_student ON result_record (batch_id, student_id);

CREATE TABLE merkle_node (
    batch_id   uuid     NOT NULL REFERENCES batch (id),
    level      smallint NOT NULL CHECK (level >= 0),
    node_index int      NOT NULL CHECK (node_index >= 0),
    hash       bytea    NOT NULL CHECK (octet_length(hash) = 32),
    PRIMARY KEY (batch_id, level, node_index)
);

CREATE TABLE audit_run (
    id                  uuid        PRIMARY KEY,
    batch_id            uuid        NOT NULL REFERENCES batch (id),
    started_at          timestamptz NOT NULL,
    finished_at         timestamptz NOT NULL,
    records_read        int         NOT NULL,
    missing_rows        int         NOT NULL,
    unexpected_rows     int         NOT NULL,
    root_matches        boolean     NOT NULL,  -- rebuilt from records vs batch.root
    node_tree_matches   boolean     NOT NULL,  -- stored merkle_node root vs batch.root
    altered_count       int         NOT NULL,
    unexplained_nodes   int         NOT NULL
);

CREATE INDEX audit_run_batch ON audit_run (batch_id, finished_at DESC);

CREATE TABLE audit_finding (
    audit_id   uuid NOT NULL REFERENCES audit_run (id),
    leaf_index int  NOT NULL,
    record_id  text,  -- NULL when the row at this position is missing
    PRIMARY KEY (audit_id, leaf_index)
);

-- Scratch space for the tree rebuilt during an audit; rows are deleted when the audit ends.
CREATE UNLOGGED TABLE audit_node (
    audit_id   uuid     NOT NULL,
    level      smallint NOT NULL,
    node_index int      NOT NULL,
    hash       bytea    NOT NULL,
    PRIMARY KEY (audit_id, level, node_index)
);

-- Append-only guards ---------------------------------------------------------------------

CREATE FUNCTION markseal_reject_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'sealed data is append-only: % on % is not allowed', TG_OP, TG_TABLE_NAME;
END;
$$;

-- Statement-level, so a 500-row insert costs one check per distinct batch, not one per row.
CREATE FUNCTION markseal_require_draft_batch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1
               FROM (SELECT DISTINCT batch_id FROM new_rows) n
               LEFT JOIN batch b ON b.id = n.batch_id AND b.status = 'DRAFT'
               WHERE b.id IS NULL) THEN
        RAISE EXCEPTION 'rows can only be added to a draft batch; sealed data is append-only';
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION markseal_guard_batch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.status = 'SEALED' THEN
        RAISE EXCEPTION 'batch % is sealed: % is not allowed', OLD.id, TG_OP;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    IF NEW.id <> OLD.id OR NEW.series_id <> OLD.series_id OR NEW.version <> OLD.version
       OR NEW.previous_batch_id IS DISTINCT FROM OLD.previous_batch_id
       OR NEW.previous_root IS DISTINCT FROM OLD.previous_root
       OR NEW.correction_reason IS DISTINCT FROM OLD.correction_reason THEN
        RAISE EXCEPTION 'only sealing may change a draft batch';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER result_record_no_change BEFORE UPDATE OR DELETE ON result_record
    FOR EACH ROW EXECUTE FUNCTION markseal_reject_change();
CREATE TRIGGER result_record_no_truncate BEFORE TRUNCATE ON result_record
    FOR EACH STATEMENT EXECUTE FUNCTION markseal_reject_change();
CREATE TRIGGER result_record_draft_only AFTER INSERT ON result_record
    REFERENCING NEW TABLE AS new_rows
    FOR EACH STATEMENT EXECUTE FUNCTION markseal_require_draft_batch();

CREATE TRIGGER merkle_node_no_change BEFORE UPDATE OR DELETE ON merkle_node
    FOR EACH ROW EXECUTE FUNCTION markseal_reject_change();
CREATE TRIGGER merkle_node_no_truncate BEFORE TRUNCATE ON merkle_node
    FOR EACH STATEMENT EXECUTE FUNCTION markseal_reject_change();
CREATE TRIGGER merkle_node_draft_only AFTER INSERT ON merkle_node
    REFERENCING NEW TABLE AS new_rows
    FOR EACH STATEMENT EXECUTE FUNCTION markseal_require_draft_batch();

CREATE TRIGGER batch_guard BEFORE UPDATE OR DELETE ON batch
    FOR EACH ROW EXECUTE FUNCTION markseal_guard_batch();
CREATE TRIGGER batch_no_truncate BEFORE TRUNCATE ON batch
    FOR EACH STATEMENT EXECUTE FUNCTION markseal_reject_change();
