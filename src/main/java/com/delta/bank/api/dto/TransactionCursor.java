package com.delta.bank.api.dto;

import java.time.LocalDateTime;

public record TransactionCursor(LocalDateTime createdAt, Long id) {}