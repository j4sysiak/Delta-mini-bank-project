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
import com.delta.bank.api.dto.TransactionCursorCodec;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

@Service
public class TransactionHistoryService {

    private final AccountTransactionRepository repository;
    private final TransactionSummaryRepository summaryRepository;
    private final TransactionCursorCodec cursorCodec;

    public TransactionHistoryService(
            AccountTransactionRepository repository,
            TransactionSummaryRepository summaryRepository,
            TransactionCursorCodec cursorCodec) {
        this.repository = repository;
        this.summaryRepository = summaryRepository;
        this.cursorCodec = cursorCodec;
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

            @Parameter(description = "Cursor used to retrieve the next page of transactions")
            @RequestParam(name = "cursor", required = false) String cursor) {

        /*
        Przebieg jest teraz taki:
        1. Brak cursor oznacza pierwszą stronę.
        2. Jeśli token jest podany, decode odczytuje z niego datę i ID.
        3. Repozytorium nadal pobiera maksymalnie size + 1 rekordów.
        4. Jeśli jest kolejna strona, encode tworzy token z ostatniego zwróconego rekordu.
        5. Na ostatniej stronie nextCursor pozostaje null.
        * */

        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }

        // Jeśli cursor nie został podany, pobieranie zaczyna się od pierwszej strony; w przeciwnym razie kursor jest dekodowany.
        TransactionCursor decodedCursor = cursor == null
                ? null
                : cursorCodec.decode(cursor);

        Pageable limit = PageRequest.of(0, size + 1);

        // Ten fragment wybiera sposób pobrania transakcji:
        //  - bez kursora pobiera pierwszą stronę,
        //  - a z kursorem — rekordy znajdujące się za wskazaną datą i ID.
        //  limit wynosi size + 1; dodatkowy rekord pozwala później ustalić, czy istnieje następna strona.
        List<AccountTransactionEntity> fetched = decodedCursor == null
                ? repository.findByAccountNumberOrderByCreatedAtDescIdDesc(accountNumber, limit)
                : repository.findAfterCursor(
                        accountNumber,
                        decodedCursor.createdAt(),
                        decodedCursor.id(),
                        limit);

        boolean hasNext = fetched.size() > size;

        // Ten fragment tworzy listę pageItems z maksymalnie size pierwszych transakcji z fetched.
        // Math.min zabezpiecza przed przekroczeniem liczby dostępnych elementów, a new ArrayList<>(...) tworzy nową listę.
        // Jeśli pobrano dodatkowy rekord (size + 1), nie trafia on do bieżącej strony — służy jedynie do sprawdzenia, czy jest następna.
        List<AccountTransactionEntity> pageItems = new ArrayList<>(
                fetched.subList(0, Math.min(fetched.size(), size))  // tworzy podlistę od początku do size lub do końca listy, jeśli elementów jest mniej.
        );

        // mapowanie listy encji na listę DTO TransactionResponse
        // czyli wprost z bazy danych do obiektu, który zostanie zwrócony w odpowiedzi API.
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

        String nextCursor = null;

        // Ten fragment tworzy kursor do pobrania następnej strony, ale tylko wtedy, gdy hasNext wskazuje, że są jeszcze transakcje:
        // 1. Pobiera ostatnią transakcję z bieżącej strony (pageItems).
        // 2. Zapisuje jej datę utworzenia i ID w obiekcie TransactionCursor.
        // 3. Koduje kursor i przypisuje go do nextCursor.
        // 4. Klient może przekazać ten kursor w kolejnym żądaniu. Jeśli kolejnej strony nie ma, nextCursor pozostaje null.
        if (hasNext) {
            AccountTransactionEntity lastItem = pageItems.get(pageItems.size() - 1);   // ostatni element bieżącej strony

            // Tworzy kursor z datą utworzenia i ID ostatniego elementu bieżącej strony.
            TransactionCursor lastCursor = new TransactionCursor(
                    lastItem.getCreatedAt(),
                    lastItem.getId()
            );

            // Koduje kursor i przypisuje go do nextCursor, który zostanie zwrócony w odpowiedzi API.
            nextCursor = cursorCodec.encode(lastCursor);
        }

        // Tworzy i zwraca obiekt TransactionCursorPageResponse,
        // który zawiera listę transakcji, informację o istnieniu następnej strony oraz kursor do pobrania tej strony.
        return new TransactionCursorPageResponse(content, hasNext, nextCursor);
    }
}