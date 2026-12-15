package com.delta.bank.api.controller

import com.delta.bank.application.service.BankAccountService
import com.delta.bank.domain.BankAccountEntity
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Specification

import com.delta.bank.observability.TransferMetrics
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(controllers = BankAccountController)  // @WebMvcTest konfiguruje elementy potrzebne do obsługi MVC
@ContextConfiguration(classes = [BankAccountController, GlobalExceptionHandler])
@Import([GlobalExceptionHandler, TransferMetrics, BankAccountControllerWebSpec.MetricsTestConfiguration])
class BankAccountControllerWebSpec extends Specification {

    @Autowired
    MockMvc mockMvc

    @Autowired
    MeterRegistry meterRegistry

    @SpringBean
    // @SpringBean pozwala wstrzyknąć mocka do kontekstu Springa, aby zastąpić prawdziwy bean
    // Dzięki temu testy sprawdzają granicę HTTP i nie wykonują operacji w bazie.
    // W tym przypadku mockujemy BankAccountService, aby kontroler mógł go używać, ale nie wykonywał rzeczywistych operacji biznesowych.
    // czyli nie uruchomimy logiki biznesowej ani nie będziemy odwoływać się do bazy danych.
    BankAccountService service = Mock()

    /**
     * Konfiguracja rejestru metryk używana wyłącznie w teście webowym.
     * {@link SimpleMeterRegistry} przechowuje metryki w pamięci, dzięki czemu
     * test może sprawdzać liczniki bez zewnętrznego systemu monitorowania.
     */
    @TestConfiguration
    static class MetricsTestConfiguration {

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry()
        }
    }

    /**
     * Helper do odczytu licznika wyników przelewów z rejestru metryk.
     * Zwraca bieżącą wartość licznika wyników przelewów dla wskazanego rezultatu.
     *
     * @param outcome rezultat przelewu, np. {@code "executed"} lub {@code "duplicate"}
     * @return liczba przelewów z podanym rezultatem
     *
     * Example usage:
     PS C:\dev\Delta-mini-bank-project> Invoke-RestMethod 'http://127.0.0.1:8080/actuator/metrics/bank.transfer.results?tag=outcome:executed' |
     >>     Select-Object -ExpandProperty measurements

     statistic value
     --------- -----
     COUNT       1,0


     PS C:\dev\Delta-mini-bank-project> Invoke-RestMethod 'http://127.0.0.1:8080/actuator/metrics/bank.transfer.results?tag=outcome:duplicate' |
     >>     Select-Object -ExpandProperty measurements

     statistic value
     --------- -----
     COUNT       1,0
     */
    private double transferCount(String outcome) {
        return meterRegistry.get("bank.transfer.results")
                .tag("outcome", outcome)
                .counter()
                .count()
    }

    def "creates an account and maps the service result to HTTP response"() {
        given:
        def account = new BankAccountEntity(
                "PLN-9001", "Alice", new BigDecimal("150.00"), "PLN")

        when:
        def response = mockMvc.perform(post("/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content('''
                    {
                      "number": "PLN-9001",
                      "owner": "Alice",
                      "balance": "150.00",
                      "currency": "PLN"
                    }
                '''))

        then:
        1 * service.openAccount(
                "PLN-9001", "Alice", new BigDecimal("150.00"), "PLN") >> account

        and:
        response.andExpect(status().isCreated())
                .andExpect(jsonPath('$.number').value("PLN-9001"))
                .andExpect(jsonPath('$.owner').value("Alice"))
                .andExpect(jsonPath('$.balance').value(150.0))
                .andExpect(jsonPath('$.currency').value("PLN"))
    }

    def "Bean Validation rejects an invalid request before calling the service"() {
        when:
        def response = mockMvc.perform(post("/accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .content('''
                    {
                      "number": "",
                      "owner": "Alice",
                      "balance": "150.00",
                      "currency": "PLN"
                    }
                '''))

        then:
        0 * service._

        and:
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.errorCode').value("VALIDATION_ERROR"))
                .andExpect(jsonPath('$.message').value("Account number is required"))
    }

    def "business exception is translated to a conflict response"() {
        given:
        double executedBefore = transferCount("executed")
        double duplicateBefore = transferCount("duplicate")

        when:
        /*
        Ten fragment przygotowuje żądanie HTTP `POST /accounts/transfer` w teście MVC.
        Ustawia typ treści na JSON i wysyła dane przelewu:
         - identyfikator żądania,
         - konto źródłowe
         - konto docelowe
         - kwotę `500.00`.
        Wynik żądania trafia do `response`, by dalsza część testu mogła sprawdzić odpowiedź kontrolera.
        MockMvc wykonuje to w teście, bez uruchamiania prawdziwego serwera.

        To po prostu test kontraktu `HTTP kontrolera`.
        `MockMvc` przekazuje żądanie do kontrolera bez uruchamiania serwera, a `BankAccountService` jest mockiem.
        Numery kont w JSON-ie to tylko dane wejściowe: nie tworzymy kont w bazie i nie wykonujemy przelewu.

        W tym scenariuszu test sprawdza, czy kontroler przekazuje właściwe argumenty do `service.transfer(...)`
        i czy wyjątek zasymulowany przez mocka daje odpowiedź **`409 Conflict`** z kodem `INSUFFICIENT_FUNDS`,
        bez zwiększania liczników.
        Nie sprawdza, czy serwis faktycznie wykrywa brak środków.
        */
        def response = mockMvc.perform(post("/accounts/transfer")
                .contentType(MediaType.APPLICATION_JSON)
                .content('''
                {
                  "requestId": "req-web-1",
                  "fromAccount": "PLN-9001",
                  "toAccount": "PLN-9002",
                  "amount": "500.00"
                }
            '''))

        then:
        1 * service.transfer(
                "req-web-1", "PLN-9001", "PLN-9002", new BigDecimal("500.00")) >>
                { throw new IllegalStateException("Insufficient funds for transfer") }

        and:
        response.andExpect(status().isConflict())
                .andExpect(jsonPath('$.status').value(409))
                .andExpect(jsonPath('$.errorCode').value("INSUFFICIENT_FUNDS"))

        and: "odrzucony przelew nie zwiększa żadnego licznika, ani wykonanych, ani duplikatów"
        transferCount("executed") == executedBefore
        transferCount("duplicate") == duplicateBefore
    }

    def "transfer z executed=#executed zwiększa tylko odpowiedni licznik"() {
        given:
        def account = new BankAccountEntity(
                "PLN-9001",
                "Alice",
                new BigDecimal("150.00"),
                "PLN")

        double executedBefore = transferCount("executed")
        double duplicateBefore = transferCount("duplicate")

        when:
        def response = mockMvc.perform(post("/accounts/transfer")
                .contentType(MediaType.APPLICATION_JSON)
                .content('''
                {
                  "requestId": "req-web-metrics",
                  "fromAccount": "PLN-9001",
                  "toAccount": "PLN-9002",
                  "amount": "50.00"
                }
            '''))

        then:
        1 * service.transfer(
                "req-web-metrics", "PLN-9001", "PLN-9002", new BigDecimal("50.00")) >> executed
        1 * service.find("PLN-9001") >> account

        and:
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.executed').value(executed))

        and:
        transferCount("executed") - executedBefore == executedDelta
        transferCount("duplicate") - duplicateBefore == duplicateDelta

        where:
        executed || executedDelta | duplicateDelta
        true     || 1             | 0
        false    || 0             | 1
    }
}