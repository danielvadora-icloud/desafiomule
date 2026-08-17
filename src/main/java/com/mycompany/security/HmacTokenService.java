package com.mycompany.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class HmacTokenService {

    private static final String ALGORITHM = "HmacSHA256";

    // Gera o token (Válido por 5 min = 300.000 ms)
    public static String generateToken(String gravacaoId, String secretKey) throws Exception {
        long expiresAt = System.currentTimeMillis() + (5 * 60 * 1000);
        String payload = gravacaoId + ":" + expiresAt;
        String encodedPayload = Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        
        String signature = hmacHex(encodedPayload, secretKey);
        return encodedPayload + "." + signature;
    }

    // Valida o token e confirma se pertence ao gravacaoId correto
    public static boolean validateToken(String token, String expectedGravacaoId, String secretKey) {
        try {
            if (token == null || expectedGravacaoId == null || secretKey == null) {
                return false;
            }

            String[] parts = token.split("\\.");
            if (parts.length != 2) return false;

            String encodedPayload = parts[0];
            String providedSignature = parts[1];

            // 1. Recalcula a assinatura e compara em tempo constante (MessageDigest.isEqual)
            String expectedSignature = hmacHex(encodedPayload, secretKey);
            if (!MessageDigest.isEqual(
                    expectedSignature.getBytes(StandardCharsets.UTF_8),
                    providedSignature.getBytes(StandardCharsets.UTF_8))) {
                return false;
            }

            // 2. Decodifica o payload
            String payload = new String(Base64.getDecoder().decode(encodedPayload), StandardCharsets.UTF_8);
            String[] payloadParts = payload.split(":");
            if (payloadParts.length != 2) return false;

            String tokenGravacaoId = payloadParts[0];
            long expiresAt = Long.parseLong(payloadParts[1]);

            // 3. Valida ID da gravação e Expiração
            if (!tokenGravacaoId.equals(expectedGravacaoId)) return false;
            if (System.currentTimeMillis() > expiresAt) return false;

            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String hmacHex(String data, String key) throws Exception {
        Mac sha256_HMAC = Mac.getInstance(ALGORITHM);
        SecretKeySpec secret_key = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), ALGORITHM);
        sha256_HMAC.init(secret_key);
        byte[] rawHmac = sha256_HMAC.doFinal(data.getBytes(StandardCharsets.UTF_8));
        
        StringBuilder hexString = new StringBuilder();
        for (byte b : rawHmac) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) hexString.append('0');
            hexString.append(hex);
        }
        return hexString.toString();
    }
}