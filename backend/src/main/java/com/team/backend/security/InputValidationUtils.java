package com.team.backend.security;

import com.team.backend.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.regex.Pattern;

public final class InputValidationUtils {

    // At least 8 chars, 1 uppercase, 1 lowercase, 1 digit
    private static final Pattern STRONG_PASSWORD = Pattern.compile("^(?=.*[A-Z])(?=.*[a-z])(?=.*\\d).{8,128}$");
    // After stripping spaces, dots, dashes, parentheses: optional + followed by 8 to 15 digits
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?\\d{8,15}$");

    private InputValidationUtils() {}

    public static void validateStrongPassword(String password) {
        if (password == null || !STRONG_PASSWORD.matcher(password).matches()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Mot de passe trop faible : il doit contenir au moins 8 caractères, dont une majuscule, une minuscule et un chiffre."
            );
        }
    }

    public static String normalizeAndValidatePhone(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            return null;
        }
        String trimmed = rawPhone.trim();
        String compact = trimmed.replaceAll("[\\s.\\-()]", "");
        if (!PHONE_PATTERN.matcher(compact).matches()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Numéro de téléphone invalide : saisissez au moins 8 chiffres (ex: 22123456 ou +216 22 123 456)."
            );
        }
        return trimmed;
    }

    public static String normalizeSpaces(String raw) {
        if (raw == null) return null;
        return raw.trim().replaceAll("\\s+", " ");
    }

    public static String deduplicateCsvSkills(String raw) {
        if (raw == null || raw.isBlank()) return raw != null ? raw.trim() : null;
        java.util.LinkedHashMap<String, String> unique = new java.util.LinkedHashMap<>();
        for (String part : raw.split("[,;]")) {
            String cleaned = normalizeSpaces(part);
            if (cleaned != null && !cleaned.isEmpty()) {
                unique.putIfAbsent(cleaned.toLowerCase(java.util.Locale.ROOT), cleaned);
            }
        }
        return String.join(", ", unique.values());
    }
}
