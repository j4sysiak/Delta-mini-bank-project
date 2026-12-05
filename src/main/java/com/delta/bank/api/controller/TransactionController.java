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

import com.delta.bank.api.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * REST controller for account transaction history and account transaction summaries.
 * <p>Exposes transaction retrieval and summary endpoints beneath
 * {@code /accounts/{number}}.</p>
 * */
@Tag(name = "Transaction history")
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

    //doc do Swaggera
    @Operation(
            summary = "Get transaction history using a cursor",
            description = "Returns transactions ordered by createdAt descending and id descending. "
                    + "For the next page, send both cursorCreatedAt and cursorId "
                    + "from the previous response's nextCursor. "
                    + "When hasNext is false, nextCursor is null."
    )
    //doc do Swaggera
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "A page of transactions",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = TransactionCursorPageResponse.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid size or cursor parameters",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ErrorResponse.class)
                    )
            )
    })
    @GetMapping("/{number}/transactions/cursor")
    public TransactionCursorPageResponse getTransactionsAfterCursor (
            @Parameter(description = "Account number", example = "PLN-1")
            @PathVariable String number,

            @Parameter(
                    description = "Maximum number of returned transactions",
                    schema = @Schema(
                            type = "integer",
                            format = "int32",
                            minimum = "1",
                            maximum = "100",
                            defaultValue = "20"
                    )
            )
            @RequestParam(defaultValue = "20") int size,

            @Parameter(
                    description = "Timestamp from nextCursor; provide together with cursorId",
                    example = "2025-01-01T10:00:00")
            @RequestParam(required = false) String cursorCreatedAt,

            @Parameter(
                    description = "Positive id from nextCursor; provide together with cursorCreatedAt",
                    example = "42")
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