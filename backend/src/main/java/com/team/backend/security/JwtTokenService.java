package com.team.backend.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.team.backend.entity.Utilisateur;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class JwtTokenService {

    private static final String HMAC_ALGO = "HmacSHA256";
    private static final long TOKEN_TTL_SECONDS = 7L * 24 * 3600; // 7 days

    private final byte[] secretKey;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JwtTokenService(
        @Value("${talentflow.jwt.secret:${JWT_SECRET:TalentFlow-HMAC-SHA256-Signing-Key-2026-Prod-Secret}}") String secret
    ) {
        this.secretKey = secret.getBytes(StandardCharsets.UTF_8);
    }

    public record JwtClaims(String uid, Long userId, String email, String name, String role) {}

    public String generateToken(Utilisateur u) {
        try {
            String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
            long now = Instant.now().getEpochSecond();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sub", u.getFirebaseUid());
            payload.put("uid", u.getId());
            payload.put("email", u.getEmail());
            payload.put("name", u.getNom());
            payload.put("role", u.getRole() != null ? u.getRole().name() : "CANDIDAT");
            payload.put("iat", now);
            payload.put("exp", now + TOKEN_TTL_SECONDS);

            String headerB64 = base64UrlEncode(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = base64UrlEncode(objectMapper.writeValueAsBytes(payload));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = base64UrlEncode(hmacSha256(signingInput));

            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("Impossible de générer le jeton JWT.", e);
        }
    }

    public Optional<JwtClaims> verifyToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] providedSig = Base64.getUrlDecoder().decode(parts[2]);

            if (!MessageDigest.isEqual(expectedSig, providedSig)) {
                return Optional.empty();
            }

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode node = objectMapper.readTree(payloadBytes);

            long exp = node.hasNonNull("exp") ? node.get("exp").asLong(0L) : 0L;
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }

            String sub = node.hasNonNull("sub") ? node.get("sub").asText() : null;
            Long userId = node.hasNonNull("uid") ? node.get("uid").asLong() : null;
            String email = node.hasNonNull("email") ? node.get("email").asText() : null;
            String name = node.hasNonNull("name") ? node.get("name").asText() : null;
            String role = node.hasNonNull("role") ? node.get("role").asText() : null;

            if (sub == null && email == null) {
                return Optional.empty();
            }
            return Optional.of(new JwtClaims(sub, userId, email, name, role));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private byte[] hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALGO);
        mac.init(new SecretKeySpec(secretKey, HMAC_ALGO));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private String base64UrlEncode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
