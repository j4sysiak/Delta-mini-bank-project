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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class TransactionHistoryService {

    private final AccountTransactionRepository repository;

    public TransactionHistoryService(AccountTransactionRepository repository) {

        this.repository = repository;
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

    /*
    public Page<AccountTransactionEntity> getTransactions(String accountNumber,
                                                          Pageable pageable,
                                                          TransactionType type,
                                                          String from,
                                                          String to,
                                                          String minAmount,
                                                          String maxAmount) {
        LocalDateTime fromDate = from == null ? null : LocalDateTime.parse(from);
        LocalDateTime toDate = to == null ? null : LocalDateTime.parse(to);
        BigDecimal min = minAmount == null ? null : new BigDecimal(minAmount);
        BigDecimal max = maxAmount == null ? null : new BigDecimal(maxAmount);

        if (type == null && fromDate == null && toDate == null && min == null && max == null) {
            return repository.findByAccountNumberOrderByCreatedAtDesc(accountNumber, pageable);
        }

        if (type != null && fromDate == null && toDate == null && min == null && max == null) {
            return repository.findByAccountNumberAndTypeOrderByCreatedAtDesc(accountNumber, type, pageable);
        }

        if (type == null && fromDate != null && toDate != null && min == null && max == null) {
            return repository.findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(
                    accountNumber, fromDate, toDate, pageable
            );
        }

        if (type != null && fromDate != null && toDate != null && min == null && max == null) {
            return repository.findByAccountNumberAndTypeAndCreatedAtBetweenOrderByCreatedAtDesc(
                    accountNumber, type, fromDate, toDate, pageable
            );
        }

        if (type == null && fromDate == null && toDate == null) {
            return repository.findByAccountNumberAndAmountBetweenOrderByCreatedAtDesc(
                    accountNumber, min, max, pageable
            );
        }

        if (type != null && fromDate == null && toDate == null) {
            return repository.findByAccountNumberAndTypeAndAmountBetweenOrderByCreatedAtDesc(
                    accountNumber, type, min, max, pageable
            );
        }

        if (type == null) {
            return repository.findByAccountNumberAndCreatedAtBetweenAndAmountBetweenOrderByCreatedAtDesc(
                    accountNumber, fromDate, toDate, min, max, pageable
            );
        }

        return repository.findByAccountNumberAndTypeAndCreatedAtBetweenAndAmountBetweenOrderByCreatedAtDesc(
                accountNumber, type, fromDate, toDate, min, max, pageable
        );
    }

     */

    public TransactionSummaryResponse getSummary(String accountNumber, String from, String to) {
        LocalDateTime fromDate = parseDateTime(from, "from");
        LocalDateTime toDate = parseDateTime(to, "to");
        validateDateRange(fromDate, toDate);

        List<AccountTransactionEntity> transactions;
        if (fromDate == null && toDate == null) {
            transactions = repository.findByAccountNumberOrderByCreatedAtDesc(accountNumber, Pageable.unpaged()).getContent();
        } else {
            transactions = repository.findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(
                    accountNumber,
                    fromDate == null ? LocalDateTime.MIN : fromDate,
                    toDate == null ? LocalDateTime.MAX : toDate,
                    Pageable.unpaged()
            ).getContent();
        }

        BigDecimal totalDeposits = BigDecimal.ZERO;
        BigDecimal totalWithdrawals = BigDecimal.ZERO;

        for (AccountTransactionEntity tx : transactions) {
            if (tx.getType() == TransactionType.DEPOSIT) {
                totalDeposits = totalDeposits.add(tx.getAmount());
            } else if (tx.getType() == TransactionType.WITHDRAW) {
                totalWithdrawals = totalWithdrawals.add(tx.getAmount());
            }
        }

        return new TransactionSummaryResponse(
                accountNumber,
                transactions.size(),
                totalDeposits,
                totalWithdrawals,
                totalDeposits.subtract(totalWithdrawals)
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