package com.delta.bank.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

public record TransactionCursorPageResponse(
        @Schema(description = "Transactions on this page")
        List<TransactionResponse> content,

        @Schema(description = "True when another page can be requested")
        boolean hasNext,

        @Schema(
                description = "Opaque cursor token for the next page; null when hasNext is false",
                nullable = true
        )
        String nextCursor
) {}