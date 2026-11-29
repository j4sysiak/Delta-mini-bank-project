package com.delta.bank

class TransactionHistoryIndexSpec extends BaseIntegrationSpec {

    def "Flyway creates the transaction history index in the expected column order"() {
        when:
        def definition = jdbcTemplate.queryForObject(
                """select indexdef
                   from pg_indexes
                   where schemaname = current_schema()
                     and tablename = 'bank_transactions'
                     and indexname = 'ix_bank_transactions_account_created_id'""",
                String)

        then:
        definition.contains("USING btree (account_number, created_at, id)")
    }

    def "Flyway records the successful migration"() {
        when:
        def successful = jdbcTemplate.queryForObject(
                """select success
                   from flyway_schema_history
                   where version = ? and type = 'SQL'""",
                Boolean, "7")

        then:
        successful
    }
}