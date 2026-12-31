package dev.yucktheslime.tradeofimmersion.security;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class SensitiveTextTest {
    @Test void credentialsAndPiiAreRecognizedWithoutRetainingValues() {
        List<String> inputs=List.of("password is demo-only", "API key: pretend-secret", "sk-proj-abcdefghijklmnopqrstuvwxyz012345", "Bearer abcdefghijklmnop",
                "alice@example.test", "123-45-6789", "(317) 555-0101", "4111 1111 1111 1111",
                "-----BEGIN PRIVATE KEY-----\nTEST\n-----END PRIVATE KEY-----","arbitrary-configured-token-123");
        for(String input:inputs) {
            String r=SensitiveText.redact(input,List.of("arbitrary-configured-token-123"));
            assertTrue(r.contains(SensitiveText.MASK)); assertFalse(r.equals(input));
            assertTrue(SensitiveText.contains(input,List.of("arbitrary-configured-token-123")));
        }
    }
    @Test void ordinaryRoleplayAndCoordinatesAreNotBlocked() {
        for(String s:List.of("Take the sword to x=123 y=64 z=-45", "Hello, can you farm today?", "my magicules are 5000000",
                "The next password puzzle is difficult", "Use the minecraft:iron_sword", "The village has 12 apples"))
            assertEquals(s,SensitiveText.redact(s,List.of()));
    }
    @Test void endpointOriginDoesNotExposeCredentialsOrPath() {
        assertEquals("https://example.test:443", SafeTransport.origin("https://user:pass@example.test:443/secret?token=abc#foo"));
        assertThrows(IllegalArgumentException.class,()->SafeTransport.checked("http://example.test/v1"));
        assertThrows(IllegalArgumentException.class,()->SafeTransport.checked("https://user:pass@example.test/v1"));
        assertDoesNotThrow(()->SafeTransport.checked("http://127.0.0.1:11434/v1"));
        assertDoesNotThrow(()->SafeTransport.checked("http://192.168.1.4:8024"));
        assertDoesNotThrow(()->SafeTransport.checked("https://example.test/v1"));
    }
}
