package com.delta.bank

import com.delta.bank.bootstrap.DeltaApplication
import groovy.json.JsonSlurper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        classes = DeltaApplication
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransactionOpenApiSpec extends BaseIntegrationSpec {

    @Autowired
    MockMvc mockMvc

    def "OpenAPI opisuje endpoint z kursorem"() {
        when:
        def result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()

        def document = new JsonSlurper().parseText(
                result.response.contentAsString)

        // Pobiera z dokumentu OpenAPI opis endpointu GET /accounts/{number}/transactions/cursor:
        //  - document.paths[...] wybiera wpis ścieżki.
        //  - ["get"] wybiera operację HTTP GET dla tej ścieżki.
        // Wynik trafia do operation, z którego test później odczytuje m.in. podsumowanie, parametry i odpowiedzi.
        def operation = document.paths[
                "/accounts/{number}/transactions/cursor"]["get"]   //  --->  TransactionController.getTransactionsAfterCursor(...)
        // Ten fragment zamienia listę parametrów OpenAPI na mapę, w której kluczem jest nazwa parametr:
        //
        // collectEntries łączy mapy zwracane przez closure w jedną mapę.
        //  it to bieżący parametr, a [(it.name): it] tworzy wpis, np. "size" -> cały obiekt parametru.
        //  Dzięki temu test może później sprawdzać parametry bezpośrednio, np. parameters.size.schema.minimum.
        def parameters = operation.parameters.collectEntries { [(it.name): it] }

        def nextCursorSchema = document.components.schemas
                .TransactionCursorPageResponse.properties.nextCursor

        then:
        operation.summary == "Get transaction history using a cursor"
        operation.tags.contains("Transaction history")

        parameters.keySet() == (["number", "size", "cursor"] as Set)

        parameters.number["in"] == "path"
        parameters.number.required == true

        parameters.size["in"] == "query"
        parameters.size.schema.type == "integer"
        parameters.size.schema.minimum.toString() == "1"
        parameters.size.schema.maximum.toString() == "100"
        parameters.size.schema["default"].toString() == "20"

        parameters.cursor["in"] == "query"
        parameters.cursor.required != true
        parameters.cursor.schema.type == "string"

        operation.description.contains("nextCursor as cursor")
        operation.description.contains("nextCursor is null")

        operation.responses["200"].content["application/json"].schema['$ref']
                .endsWith("/TransactionCursorPageResponse")
        operation.responses["400"].content["application/json"].schema['$ref']
                .endsWith("/ErrorResponse")

        nextCursorSchema.type == "string" ||
                (nextCursorSchema.type instanceof Collection &&
                        nextCursorSchema.type.contains("string"))
        nextCursorSchema.description.toLowerCase().contains("token")
    }

    def "nieprawidłowe żądanie kursora naprawdę zwraca udokumentowany kształt błędu"() {
        expect:
        mockMvc.perform(get("/accounts/PLN-1/transactions/cursor")
                .param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').exists())
    }
}