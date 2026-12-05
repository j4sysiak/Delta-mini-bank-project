package com.delta.bank.api.controller;

import com.delta.bank.api.dto.TransactionResponse;
import com.delta.bank.api.dto.TransactionSummaryResponse;
import com.delta.bank.application.service.TransactionHistoryService;
import com.delta.bank.domain.TransactionType;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.delta.bank.api.dto.TransactionCursorPageResponse;

/**
 * REST controller for account transaction history and account transaction summaries.
 * <p>Exposes transaction retrieval and summary endpoints beneath
 * {@code /accounts/{number}}.</p>
 * */
@RestController
@RequestMapping("/accounts")
public class TransactionController {

    private final TransactionHistoryService service;

    /**
     * Creates a transaction controller with the transaction history service.
     * @param service service used to retrieve transaction history and summaries
     */
    public TransactionController(TransactionHistoryService service) {
        this.service = service;
    }

    @GetMapping("/{number}/transactions")
    public Page<TransactionResponse> getTransactions(
            @PathVariable String number,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "DESC") String direction,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String minAmount,
            @RequestParam(required = false) String maxAmount
    ) {

        return service.getTransactions(
                        number,
                        TransactionPageRequestFactory.create(page, size, sortBy, direction),
                        type != null ? TransactionType.valueOf(type.toUpperCase()) : null,
                        from,
                        to,
                        minAmount,
                        maxAmount
                )
                .map(tx -> new TransactionResponse(
                        tx.getId(),
                        tx.getAccountNumber(),
                        tx.getType(),
                        tx.getAmount(),
                        tx.getCurrency(),
                        tx.getDescription(),
                        tx.getTransferRequestId(),
                        tx.getStatus(),
                        tx.getCreatedAt(),
                        tx.getUpdatedAt()
                ));
    }

    @GetMapping("/{number}/transactions/cursor")
    public TransactionCursorPageResponse getTransactionsAfterCursor(
            @PathVariable String number,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String cursorCreatedAt,
            @RequestParam(required = false) String cursorId) {

        return service.getTransactionsAfterCursor(
                number,
                size,
                cursorCreatedAt,
                cursorId
        );
    }

    @GetMapping("/{number}/summary")
    public TransactionSummaryResponse getSummary(
            @PathVariable String number,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        return service.getSummary(number, from, to);
    }
}