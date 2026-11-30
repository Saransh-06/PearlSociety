package in.pearlsociety.auth;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String VALID_SECRET = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Test
    void issueAndParseAccessToken_succeeds() {
        JwtService jwtService = new JwtService(VALID_SECRET, 15);
        String token = jwtService.issueAccessToken(42L);

        Claims claims = jwtService.parseAccessToken(token);
        assertEquals("42", claims.getSubject());
        assertEquals("access", claims.get("token_use", String.class));
        assertNotNull(claims.getExpiration());
    }

    @Test
    void blankSecret_throwsIllegalState() {
        JwtService jwtService = new JwtService("", 15);
        assertThrows(IllegalStateException.class, () -> jwtService.issueAccessToken(1L));
    }

    @Test
    void shortSecret_throwsIllegalState() {
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8));
        JwtService jwtService = new JwtService(shortSecret, 15);
        assertThrows(IllegalStateException.class, () -> jwtService.issueAccessToken(1L));
    }
}
