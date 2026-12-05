package com.delta.bank.application.service;

import com.delta.bank.api.dto.TransactionCursor;
import com.delta.bank.api.dto.TransactionCursorPageResponse;
import com.delta.bank.api.dto.TransactionResponse;
import com.delta.bank.api.dto.TransactionSummaryResponse;
import com.delta.bank.domain.*;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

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

    public TransactionCursorPageResponse getTransactionsAfterCursor(
            @Parameter(description = "Account number", example = "PLN-1")
            @PathVariable String accountNumber,

            @Parameter(
                    description = "Maximum number of returned transactions",
                    schema = @Schema(minimum = "1", maximum = "100")
            )
            @RequestParam(defaultValue = "20") int size,

            @Parameter(
                    description = "Timestamp from nextCursor; provide together with cursorId",
                    example = "2025-01-01T10:00:00"
            )
            @RequestParam(required = false) String cursorCreatedAt,

            @Parameter(
                    description = "Positive id from nextCursor; provide together with cursorCreatedAt",
                    example = "42"
            )
            @RequestParam(required = false) String cursorId) {

        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }

        if ((cursorCreatedAt == null) != (cursorId == null)) {
            throw new IllegalArgumentException(
                    "cursorCreatedAt and cursorId must be provided together");
        }

        LocalDateTime createdAt = null;
        Long id = null;

        if (cursorCreatedAt != null) {
            createdAt = parseDateTime(cursorCreatedAt, "cursorCreatedAt");

            try {
                id = Long.valueOf(cursorId);
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(
                        "Parameter 'cursorId' must be a positive integer", ex);
            }

            if (id <= 0) {
                throw new IllegalArgumentException(
                        "Parameter 'cursorId' must be a positive integer");
            }
        }

        Pageable limit = PageRequest.of(0, size + 1);

        List<AccountTransactionEntity> fetched = cursorCreatedAt == null
                ? repository.findByAccountNumberOrderByCreatedAtDescIdDesc(accountNumber, limit)
                : repository.findAfterCursor(accountNumber, createdAt, id, limit);

        boolean hasNext = fetched.size() > size;
        List<AccountTransactionEntity> pageItems = new ArrayList<>(
                fetched.subList(0, Math.min(fetched.size(), size))  // tworzy podlistę od początku do size lub do końca listy, jeśli elementów jest mniej.
        );

        // mapowanie listy encji na listę DTO TransactionResponse
        List<TransactionResponse> content = pageItems.stream()
                .map(t -> new TransactionResponse(
                        t.getId(),
                        t.getAccountNumber(),
                        t.getType(),
                        t.getAmount(),
                        t.getCurrency(),
                        t.getDescription(),
                        t.getTransferRequestId(),
                        t.getStatus(),
                        t.getCreatedAt(),
                        t.getUpdatedAt()))
                .toList();

        /*
        @FunctionalInterface
          public interface Function<T, R> {
          R apply(T t);
        }

        Function<T, R> function = new Function<T, R>() {
            @Override
            public R apply(T t) {
                return new TransactionResponse(
                        t.getId(),
                        t.getAccountNumber(),
                        t.getType(),
                        t.getAmount(),
                        t.getCurrency(),
                        t.getDescription(),
                        t.getTransferRequestId(),
                        t.getStatus(),
                        t.getCreatedAt(),
                        t.getUpdatedAt());
            }
        };

        lambda expression:
        Function<T, R> function = t -> new TransactionResponse(
                t.getId(),
                t.getAccountNumber(),
                t.getType(),
                t.getAmount(),
                t.getCurrency(),
                t.getDescription(),
                t.getTransferRequestId(),
                t.getStatus(),
                t.getCreatedAt(),
                t.getUpdatedAt());


        * */

        TransactionCursor nextCursor = hasNext
                ? new TransactionCursor(
                pageItems.get(pageItems.size() - 1).getCreatedAt(),
                pageItems.get(pageItems.size() - 1).getId())
                : null;

        return new TransactionCursorPageResponse(content, hasNext, nextCursor);
    }
}