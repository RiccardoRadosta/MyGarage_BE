-- ==============================================================================
-- Migrazione V9: Modello dati Google Play Billing e registro permanente ownership
-- ==============================================================================

-- 1. Registro permanente di proprietà dei purchase token (disaccoppiato da users, no PII, no CASCADE)
CREATE TABLE IF NOT EXISTS google_purchase_ownerships (
    id UUID PRIMARY KEY,
    provider VARCHAR(30) NOT NULL DEFAULT 'GOOGLE_PLAY',
    purchase_token_hash VARCHAR(64) NOT NULL,
    owner_account_hash VARCHAR(64) NOT NULL,
    linked_token_hash VARCHAR(64),
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    first_associated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_verified_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_google_purchase_ownership_provider_token UNIQUE (provider, purchase_token_hash)
);

CREATE INDEX IF NOT EXISTS idx_gpo_owner_hash ON google_purchase_ownerships (owner_account_hash);
CREATE INDEX IF NOT EXISTS idx_gpo_linked_token_hash ON google_purchase_ownerships (linked_token_hash);

-- 2. Estensione tabella user_subscriptions per collegamento hash, token precedente e acknowledge
ALTER TABLE user_subscriptions ADD COLUMN IF NOT EXISTS purchase_token_hash VARCHAR(64);
ALTER TABLE user_subscriptions ADD COLUMN IF NOT EXISTS linked_token_hash VARCHAR(64);
ALTER TABLE user_subscriptions ADD COLUMN IF NOT EXISTS acknowledged BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_user_subscriptions_token_hash ON user_subscriptions (purchase_token_hash);
