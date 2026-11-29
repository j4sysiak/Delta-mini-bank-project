package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import org.springframework.beans.factory.annotation.Autowired
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

class TransactionSummaryAggregationSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-5901"
    private static final String OTHER = "PLN-5902"

    @Autowired
    TransactionHistoryService historyService

    def setup() {
        insertTransaction(ACCOUNT, "DEPOSIT", "50.00", "POSTED",
                "2025-01-01T10:00:00")
        insertTransaction(ACCOUNT, "WITHDRAW", "10.00", "POSTED",
                "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "TRANSFER_IN", "30.00", "POSTED",
                "2025-01-01T12:00:00")
        insertTransaction(ACCOUNT, "TRANSFER_OUT", "8.00", "POSTED",
                "2025-01-01T13:00:00")
        insertTransaction(ACCOUNT, "DEPOSIT", "100.00", "REJECTED",
                "2025-01-01T14:00:00")
        insertTransaction(OTHER, "DEPOSIT", "999.00", "POSTED",
                "2025-01-01T11:00:00")
    }

    private void insertTransaction(String account, String type, String amount,
                                   String status, String date) {
        def timestamp = Timestamp.valueOf(LocalDateTime.parse(date))
        jdbcTemplate.update(
                """insert into bank_transactions
                   (account_number, type, amount, currency, description,
                    status, created_at, updated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
                account, type, new BigDecimal(amount), "PLN", "lab-59",
                status, timestamp, timestamp)
    }

    private Map<String, Object> aggregate(
            String account, String from, String to) {
        Timestamp fromTimestamp =
                from == null ? null : Timestamp.valueOf(LocalDateTime.parse(from))
        Timestamp toTimestamp =
                to == null ? null : Timestamp.valueOf(LocalDateTime.parse(to))

        jdbcTemplate.queryForMap(
                """select count(*) as transaction_count,
                          coalesce(sum(amount) filter (where type = 'DEPOSIT'), 0)
                              as total_deposits,
                          coalesce(sum(amount) filter (where type = 'WITHDRAW'), 0)
                              as total_withdrawals
                   from bank_transactions
                   where account_number = ?
                     and (cast(? as timestamp) is null
                          or created_at >= cast(? as timestamp))
                     and (cast(? as timestamp) is null
                          or created_at <= cast(? as timestamp))""",
                account, fromTimestamp, fromTimestamp, toTimestamp, toTimestamp)
    }

    @Unroll
    def "SQL and service agree for account=#account from=#from to=#to"() {
        when:
        def sql = aggregate(account, from, to)
        def summary = historyService.getSummary(account, from, to)

        then:
        sql.transaction_count == expectedCount
        sql.total_deposits.compareTo(new BigDecimal(expectedDeposits)) == 0
        sql.total_withdrawals.compareTo(new BigDecimal(expectedWithdrawals)) == 0

        summary.accountNumber() == account
        summary.transactionCount() == expectedCount
        summary.totalDeposits().compareTo(new BigDecimal(expectedDeposits)) == 0
        summary.totalWithdrawals().compareTo(new BigDecimal(expectedWithdrawals)) == 0
        summary.netChange().compareTo(new BigDecimal(expectedNet)) == 0

        where:
        account | from                  | to                    | expectedCount | expectedDeposits | expectedWithdrawals | expectedNet
        ACCOUNT | null                  | null                  | 5             | "150.00"         | "10.00"             | "140.00"
        ACCOUNT | "2025-01-01T11:00:00" | null                  | 4             | "100.00"         | "10.00"             | "90.00"
        ACCOUNT | null                  | "2025-01-01T12:00:00" | 3             | "50.00"          | "10.00"             | "40.00"
        ACCOUNT | "2025-01-01T10:00:00" | "2025-01-01T12:00:00" | 3             | "50.00"          | "10.00"             | "40.00"
        ACCOUNT | "2025-01-01T12:00:00" | "2025-01-01T12:00:00" | 1             | "0.00"           | "0.00"              | "0.00"
        ACCOUNT | "2026-01-01T00:00:00" | null                  | 0             | "0.00"           | "0.00"              | "0.00"
        "NONE"  | null                  | null                  | 0             | "0.00"           | "0.00"              | "0.00"
    }
}