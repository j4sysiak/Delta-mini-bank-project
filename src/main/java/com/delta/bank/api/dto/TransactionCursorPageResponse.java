package com.delta.bank.api.dto;

import java.util.List;

public record TransactionCursorPageResponse(
        List<TransactionResponse> content,
        boolean hasNext,
        TransactionCursor nextCursor
) {}