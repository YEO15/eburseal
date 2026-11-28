package tn.supcom.eburseal.iam;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountToolTest {

    @Test
    void clientHashIsSha3224OfUtf8() throws Exception {
        // Known answers (FIPS 202): SHA3-224("") and SHA3-224("abc").
        assertEquals("6b4e03423667dbb73b6e15454f0eb1abd4597f9a1b078e3f5b5a6bc7",
                AccountTool.clientHash(new char[0]));
        assertEquals("e642824c3f8cf24ad09234ee7d3c766fc9a3a5168d0c94ad73b46fdf",
                AccountTool.clientHash("abc".toCharArray()));
    }
}
