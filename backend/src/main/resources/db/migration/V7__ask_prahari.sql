-- Ask Prahari: embeddings of the documentation chunks, kept across restarts.
-- The chunks themselves ship inside the application (ask/docs-chunks.jsonl) and are searched in
-- memory; only the vectors are stored, because computing them takes minutes on a small CPU.
-- Rows are keyed by a hash of the embedded text, so an edited chunk gets a new row and the
-- indexer deletes rows that no chunk uses any more.
CREATE TABLE doc_embeddings (
    model       TEXT        NOT NULL,
    text_hash   TEXT        NOT NULL,
    embedding   vector(384) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (model, text_hash)
);
