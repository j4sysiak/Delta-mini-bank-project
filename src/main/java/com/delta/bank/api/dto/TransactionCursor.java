package com.delta.bank.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * Cursor used to continue paginated transaction queries.
 *
 * @param createdAt timestamp of the last returned transaction
 * @param id        ID of the last returned transaction
 */
public record TransactionCursor(
        @Schema(description = "Time of the last returned transaction",
                example = "2025-01-01T10:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Id of the last returned transaction",
                example = "42", minimum = "1")
        Long id
) {}