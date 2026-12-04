package in.pearlsociety.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

@Service
public class JwtService {
    private final String secret;
    private final long accessMinutes;

    public JwtService(@Value("${pearl.auth.jwt-secret:}") String secret,
                      @Value("${pearl.auth.access-token-minutes:15}") long accessMinutes) {
        this.secret = secret;
        this.accessMinutes = accessMinutes;
    }

    public String issueAccessToken(long userId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(Long.toString(userId))
                .claim("token_use", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessMinutes, ChronoUnit.MINUTES)))
                .signWith(key())
                .compact();
    }

    public Claims parseAccessToken(String token) {
        Claims claims = Jwts.parser().verifyWith(key()).build().parseSignedClaims(token).getPayload();
        if (!"access".equals(claims.get("token_use", String.class))) {
            throw new IllegalArgumentException("Wrong token type");
        }
        return claims;
    }

    private SecretKey key() {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET must be configured");
        }
        try {
            SecretKey key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
            if (key.getEncoded().length < 32) throw new IllegalStateException("JWT_SECRET must decode to at least 32 bytes");
            return key;
        } catch (IllegalArgumentException | io.jsonwebtoken.security.SecurityException e) {
            throw new IllegalStateException("JWT_SECRET must be a base64-encoded secret of at least 32 bytes", e);
        }
    }
}
