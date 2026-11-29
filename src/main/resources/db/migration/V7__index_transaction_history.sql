CREATE INDEX ix_bank_transactions_account_created_id
    ON bank_transactions (account_number, created_at, id);