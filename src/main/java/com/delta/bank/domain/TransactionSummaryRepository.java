package com.delta.bank.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Repository odpowiedzialny za agregowanie danych transakcyjnych konta bankowego.
 * Oblicza liczbę transakcji oraz sumy depozytów i wypłat w zadanym przedziale czasu.
 */
@Repository
public class TransactionSummaryRepository {

    private final JdbcTemplate jdbcTemplate;

    public TransactionSummaryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TransactionSummaryTotals summarize(
            String accountNumber, LocalDateTime from, LocalDateTime to) {

        // Jeśli from jest null, przekazuje null.
        // W przeciwnym razie konwertuje LocalDateTime na java.sql.Timestamp.
        // java.sql.Timestamp to klasa używana do reprezentowania znacznika czasu w bazach danych SQL.
        var fromParameter = new SqlParameterValue(
                Types.TIMESTAMP, from == null ? null : Timestamp.valueOf(from));

        var toParameter = new SqlParameterValue(
                Types.TIMESTAMP, to == null ? null : Timestamp.valueOf(to));

        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) AS transaction_count,
                       COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0)
                           AS total_deposits,
                       COALESCE(SUM(amount) FILTER (WHERE type = 'WITHDRAW'), 0)
                           AS total_withdrawals
                FROM bank_transactions
                WHERE account_number = ?
                  AND (CAST(? AS timestamp) IS NULL
                       OR created_at >= CAST(? AS timestamp))
                  AND (CAST(? AS timestamp) IS NULL
                       OR created_at <= CAST(? AS timestamp))
                """,
                (rs, rowNum) -> new TransactionSummaryTotals(
                        rs.getLong("transaction_count"),
                        rs.getBigDecimal("total_deposits"),
                        rs.getBigDecimal("total_withdrawals")
                ),
                accountNumber, fromParameter, fromParameter, toParameter, toParameter
        ));
    }
}