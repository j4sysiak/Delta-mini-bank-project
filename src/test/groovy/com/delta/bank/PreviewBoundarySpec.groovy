package com.delta.bank

import spock.lang.Specification
import spock.lang.Unroll

class PreviewBoundarySpec extends Specification {

    @Unroll
    def "application class #resource is not marked as preview"() {
        when:
        def stream = getClass().getResourceAsStream(resource)
        assert stream != null : "Class resource not found: ${resource}"

        def versions = stream.withCloseable {
            def input = new DataInputStream(it)
            assert input.readUnsignedShort() == 0xCAFE
            assert input.readUnsignedShort() == 0xBABE
            [minor: input.readUnsignedShort(), major: input.readUnsignedShort()]
        }

        then:
        versions.major == 65
        versions.minor == 0

        where:
        resource << [
                "/com/delta/bank/api/controller/GlobalExceptionHandler.class",
                "/com/delta/bank/application/service/TransactionHistoryService.class",
                "/com/delta/bank/application/service/BankAccountService.class"
        ]
    }
}