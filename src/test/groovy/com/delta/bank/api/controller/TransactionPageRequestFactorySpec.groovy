package com.delta.bank.api.controller

import org.springframework.data.domain.Sort
import spock.lang.Specification
import spock.lang.Unroll

class TransactionPageRequestFactorySpec extends Specification {

    def "tworzy stronę z żądanym sortowaniem i stabilnym rozstrzyganiem po identyfikatorze"() {
        when:
        def pageable = TransactionPageRequestFactory
                .create(2, 25, "amount", "DESC")

        then:
        pageable.pageNumber == 2
        pageable.pageSize == 25
        pageable.sort.getOrderFor("amount").direction == Sort.Direction.DESC
        pageable.sort.getOrderFor("id").direction == Sort.Direction.DESC
    }

    def "nie dodaje duplikatu rozstrzygającego po identyfikatorze podczas sortowania po id"() {
        when:
        def pageable = TransactionPageRequestFactory
                .create(0, 10, "id", "ASC")

        then:
        // Test oczekuje zatem listy ["id"], a nie np. ["id", "id"],
        // sprawdzając, że identyfikator nie został dodany jako dodatkowe duplikowane rozstrzygnięcie sortowania.

        // Ta linijka sprawdza, że sortowanie zawiera wyłącznie pole id:
        // a)  toList()   — zamienia obiekt sortowania w listę obiektów Sort.Order.
        // b)  *.property — operator spread: pobiera właściwość property z każdego elementu listy.
        // c)  == ["id"]  — porównuje wynik z listą zawierającą jeden element "id".
        pageable.sort.toList() *.property == ["id"]
    }

    @Unroll
    def "odrzuca nieprawidłową paginację: page=#page size=#size sortBy=#sortBy direction=#direction"() {
        when:
        TransactionPageRequestFactory
                .create(page, size, sortBy, direction)

        then:
        thrown(IllegalArgumentException)

        where:
        page | size | sortBy      | direction
        -1   | 10   | "createdAt" | "DESC"   // to oznacza, że strona nie może być ujemna
        0    | 0    | "createdAt" | "DESC"   // to oznacza, że rozmiar strony nie może być zerowy
        0    | 101  | "createdAt" | "DESC"   // to oznacza, że rozmiar strony nie może być większy niż 100
        0    | 10   | "owner"     | "DESC"  // to oznacza, że sortowanie może być tylko po określonych polach (np. createdAt, amount, id)
        0    | 10   | "amount"    | "SIDEWAYS"  // to oznacza, że kierunek sortowania może być tylko ASC lub DESC
    }
}