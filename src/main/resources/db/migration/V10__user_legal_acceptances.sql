-- ==============================================================================
-- Migrazione V10: Registro storico accettazioni legali (Termini e Privacy)
-- ==============================================================================

CREATE TABLE IF NOT EXISTS user_legal_acceptances (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    document_type VARCHAR(30) NOT NULL,
    document_version VARCHAR(30) NOT NULL,
    flow_origin VARCHAR(20) NOT NULL,
    accepted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_user_legal_doc_version UNIQUE (user_id, document_type, document_version)
);

CREATE INDEX IF NOT EXISTS idx_user_legal_acceptances_user_id ON user_legal_acceptances (user_id);
