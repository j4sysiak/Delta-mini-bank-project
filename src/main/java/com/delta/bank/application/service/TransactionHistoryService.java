package com.delta.bank.application.service;

import com.delta.bank.api.dto.TransactionSummaryResponse;
import com.delta.bank.domain.AccountTransactionEntity;
import com.delta.bank.domain.AccountTransactionRepository;
import com.delta.bank.domain.AccountTransactionSpecifications;
import com.delta.bank.domain.TransactionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import java.time.format.DateTimeParseException;
import com.delta.bank.domain.TransactionSummaryRepository;
import com.delta.bank.domain.TransactionSummaryTotals;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Service
public class TransactionHistoryService {

    private final AccountTransactionRepository repository;
    private final TransactionSummaryRepository summaryRepository;

    public TransactionHistoryService(
            AccountTransactionRepository repository,
            TransactionSummaryRepository summaryRepository) {
        this.repository = repository;
        this.summaryRepository = summaryRepository;
    }

    public Page<AccountTransactionEntity> getTransactions(String accountNumber,
                                                          Pageable pageable,
                                                          TransactionType type,
                                                          String from,
                                                          String to,
                                                          String minAmount,
                                                          String maxAmount) {
        LocalDateTime fromDate = parseDateTime(from, "from");
        LocalDateTime toDate = parseDateTime(to, "to");
        BigDecimal min = parseAmount(minAmount, "minAmount");
        BigDecimal max = parseAmount(maxAmount, "maxAmount");
        validateDateRange(fromDate, toDate);

        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new IllegalArgumentException("'from' must not be after 'to'");
        }

        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new IllegalArgumentException(
                    "'minAmount' must not be greater than 'maxAmount'");
        }

        var specification = AccountTransactionSpecifications.forHistory(
                accountNumber, type, fromDate, toDate, min, max);

        return repository.findAll(specification, pageable);
    }

    /**
     * Zwraca podsumowanie transakcji dla danego konta w określonym przedziale czasu.
     *
     * @param accountNumber numer konta
     * @param from          początek przedziału czasu (w formacie ISO 8601)
     * @param to            koniec przedziału czasu (w formacie ISO 8601)
     * @return obiekt TransactionSummaryResponse zawierający liczbę transakcji, sumę depozytów, sumę wypłat i saldo netto
     */
    public TransactionSummaryResponse getSummary(String accountNumber, String from, String to) {
        LocalDateTime fromDate = parseDateTime(from, "from");
        LocalDateTime toDate = parseDateTime(to, "to");
        validateDateRange(fromDate, toDate);

        TransactionSummaryTotals totals = summaryRepository.summarize(
                accountNumber, fromDate, toDate);

        return new TransactionSummaryResponse(
                accountNumber,
                Math.toIntExact(totals.transactionCount()),
                totals.totalDeposits(),
                totals.totalWithdrawals(),
                totals.totalDeposits().subtract(totals.totalWithdrawals())
        );
    }

    private static LocalDateTime parseDateTime(String value, String parameterName) {
        if (value == null) {
            return null;
        }

        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                    //STR."Parameter '\{parameterName}' must be a valid ISO local date-time",  ex);
                    "Parameter '" + parameterName + "' must be a valid ISO local date-time",  ex);
        }
    }

    private static BigDecimal parseAmount(String value, String parameterName) {
        if (value == null) {
            return null;
        }

        try {
            return new BigDecimal(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(
                    // STR."Parameter '\{parameterName}' must be a valid decimal number", ex);
                    "Parameter '" + parameterName + "' must be a valid decimal number", ex);
        }
    }

    private static void validateDateRange(LocalDateTime from, LocalDateTime to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("'from' must not be after 'to'");
        }
    }
}