package com.delta.bank.api.controller;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Set;

/**
 * Factory for creating validated transaction {@link Pageable} instances.
 */
public final class TransactionPageRequestFactory {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("createdAt", "amount", "type", "status", "id");

    private TransactionPageRequestFactory() {}

    public static Pageable create(int page, int size, String sortBy, String direction) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be zero or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        if (sortBy == null || !ALLOWED_SORT_FIELDS.contains(sortBy)) {
            throw new IllegalArgumentException("unsupported sortBy field");
        }
        if (direction == null || direction.isBlank()) {
            throw new IllegalArgumentException("direction is required");
        }

        // Sort.Direction.fromString(...) odrzuci inne wartości niż ASC/DESC
        Sort.Direction sortDirection = Sort.Direction.fromString(direction);
        Sort sort = Sort.by(sortDirection, sortBy);
        if (!"id".equals(sortBy)) {
            sort = sort.and(Sort.by(sortDirection, "id"));
        }

        return PageRequest.of(page, size, sort);
    }
}