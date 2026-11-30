package com.delta.bank.domain;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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

    private final NamedParameterJdbcTemplate  jdbcTemplate;

    public TransactionSummaryRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TransactionSummaryTotals summarize(
            String accountNumber, LocalDateTime from, LocalDateTime to) {

        StringBuilder sql = new StringBuilder("""
            SELECT COUNT(*) AS transaction_count,
                   COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0)
                       AS total_deposits,
                   COALESCE(SUM(amount) FILTER (WHERE type = 'WITHDRAW'), 0)
                       AS total_withdrawals
            FROM bank_transactions
            WHERE account_number = :accountNumber
            """);

        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("accountNumber", accountNumber);

        if (from != null) {
            sql.append(" AND created_at >= :from");
            parameters.addValue(
                    "from", Timestamp.valueOf(from), Types.TIMESTAMP);
        }

        if (to != null) {
            sql.append(" AND created_at <= :to");
            parameters.addValue(
                    "to", Timestamp.valueOf(to), Types.TIMESTAMP);
        }

        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                sql.toString(),
                parameters,
                (rs, rowNum) -> new TransactionSummaryTotals(
                        rs.getLong("transaction_count"),
                        rs.getBigDecimal("total_deposits"),
                        rs.getBigDecimal("total_withdrawals")
                )
        ));
    }
}