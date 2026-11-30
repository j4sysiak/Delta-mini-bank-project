package com.delta.bank.domain;

import java.math.BigDecimal;

public record TransactionSummaryTotals(
        long transactionCount,
        BigDecimal totalDeposits,
        BigDecimal totalWithdrawals
) {}