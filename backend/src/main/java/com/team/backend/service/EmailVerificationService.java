package com.team.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.team.backend.entity.EmailVerificationCode;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.EmailVerificationCodeRepository;
import com.team.backend.repository.UtilisateurRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final int CODE_EXPIRY_MINUTES = 10;
    private static final int RESEND_COOLDOWN_SECONDS = 30;
    private static final int MAX_ATTEMPTS = 5;

    private final EmailVerificationCodeRepository codeRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    @Value("${talentflow.mail.webhook-url:}")
    private String mailWebhookUrl;

    @Value("${talentflow.mail.webhook-secret:}")
    private String mailWebhookSecret;

    @Value("${talentflow.mail.brevo-api-key:}")
    private String brevoApiKey;

    @Value("${talentflow.mail.resend-api-key:}")
    private String resendApiKey;

    @Value("${talentflow.mail.from:}")
    private String mailFrom;

    @Value("${talentflow.mail.from-name:TalentFlow}")
    private String mailFromName;

    public EmailVerificationService(
        EmailVerificationCodeRepository codeRepository,
        UtilisateurRepository utilisateurRepository
    ) {
        this.codeRepository = codeRepository;
        this.utilisateurRepository = utilisateurRepository;
    }

    @Transactional
    public void sendVerificationCode(String rawEmail) {
        String email = normalizeAndValidateEmail(rawEmail);

        if (utilisateurRepository.findByEmail(email).isPresent()) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Un compte existe déjà avec cette adresse e-mail. Veuillez vous connecter."
            );
        }

        // Prevent rapid spam resends
        Optional<EmailVerificationCode> latest = codeRepository.findTopByEmailOrderByCreatedAtDesc(email);
        if (latest.isPresent() && latest.get().getCreatedAt().plusSeconds(RESEND_COOLDOWN_SECONDS).isAfter(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Un code vient déjà d'être envoyé. Veuillez patienter 30 secondes avant de redemander un code."
            );
        }

        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(CODE_EXPIRY_MINUTES);

        // Send the real email BEFORE persisting (if delivery fails, don't store a dead code)
        deliverVerificationEmail(email, code);

        codeRepository.deleteByEmail(email);
        codeRepository.save(new EmailVerificationCode(email, code, expiresAt));
    }

    @Transactional
    public void sendPasswordResetCode(String rawEmail) {
        String email = normalizeAndValidateEmail(rawEmail);
        var userOpt = utilisateurRepository.findByEmail(email);
        if (userOpt.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Aucun compte trouvé avec cette adresse e-mail.");
        }
        if (!userOpt.get().isActif()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Ce compte a été désactivé par un administrateur.");
        }

        Optional<EmailVerificationCode> latest = codeRepository.findTopByEmailOrderByCreatedAtDesc(email);
        if (latest.isPresent() && latest.get().getCreatedAt().plusSeconds(RESEND_COOLDOWN_SECONDS).isAfter(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Un code vient déjà d'être envoyé. Veuillez patienter 30 secondes avant de redemander un code."
            );
        }

        String code = String.format("%06d", secureRandom.nextInt(1_000_000));
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(CODE_EXPIRY_MINUTES);

        String subject = "TalentFlow — Réinitialisation de votre mot de passe";
        String html = "<div style=\"font-family:Arial,sans-serif;max-width:520px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
            + "<h2 style=\"color:#1967d2;margin-top:0;\">Réinitialisation du mot de passe</h2>"
            + "<p>Vous avez demandé à réinitialiser le mot de passe de votre compte TalentFlow.</p>"
            + "<p>Voici votre code de sécurité à 6 chiffres (valable 10 minutes) :</p>"
            + "<div style=\"font-size:32px;font-weight:800;letter-spacing:8px;text-align:center;background:#f1f5f9;padding:16px;border-radius:10px;color:#0f172a;margin:18px 0;\">" + code + "</div>"
            + "<p style=\"color:#64748b;font-size:13px;\">Si vous n'êtes pas à l'origine de cette demande, ignorez simplement cet e-mail.</p>"
            + "</div>";
        deliverEmail(email, subject, html, code);

        codeRepository.deleteByEmail(email);
        codeRepository.save(new EmailVerificationCode(email, code, expiresAt));
    }

    @Transactional
    public void verifyAndConsumeResetCode(String rawEmail, String rawCode) {
        verifyCode(rawEmail, rawCode);
        codeRepository.deleteByEmail(normalizeAndValidateEmail(rawEmail));
    }

    @Transactional
    public void verifyCode(String rawEmail, String rawCode) {
        String email = normalizeAndValidateEmail(rawEmail);
        String code = rawCode != null ? rawCode.trim() : "";

        if (!code.matches("^\\d{6}$")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le code de vérification doit contenir exactement 6 chiffres.");
        }

        EmailVerificationCode record = codeRepository.findTopByEmailOrderByCreatedAtDesc(email)
            .orElseThrow(() -> new ApiException(
                HttpStatus.BAD_REQUEST,
                "Aucun code de vérification trouvé pour cette adresse e-mail. Veuillez en demander un nouveau."
            ));

        if (record.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Ce code de vérification a expiré (validité 10 minutes). Veuillez en demander un nouveau."
            );
        }

        if (record.getAttempts() >= MAX_ATTEMPTS) {
            throw new ApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Trop de tentatives incorrectes. Veuillez demander un nouveau code de vérification."
            );
        }

        if (!record.getCode().equals(code)) {
            record.setAttempts(record.getAttempts() + 1);
            codeRepository.save(record);
            int remaining = Math.max(0, MAX_ATTEMPTS - record.getAttempts());
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                remaining > 0
                    ? "Code de vérification incorrect. Il vous reste " + remaining + " tentative(s)."
                    : "Code incorrect. Nombre maximal de tentatives atteint, demandez un nouveau code."
            );
        }

        record.setVerified(true);
        codeRepository.save(record);
    }

    @Transactional
    public void consumeVerifiedCode(String rawEmail, String rawCode) {
        String email = normalizeAndValidateEmail(rawEmail);
        String code = rawCode != null ? rawCode.trim() : "";

        if (!code.matches("^\\d{6}$")) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Veuillez vérifier votre adresse e-mail avec le code à 6 chiffres avant de créer votre compte."
            );
        }

        EmailVerificationCode record = codeRepository.findTopByEmailOrderByCreatedAtDesc(email)
            .orElseThrow(() -> new ApiException(
                HttpStatus.BAD_REQUEST,
                "Code de vérification introuvable. Veuillez vérifier votre adresse e-mail."
            ));

        if (record.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Votre code de vérification a expiré. Veuillez en demander un nouveau."
            );
        }

        if (!record.getCode().equals(code) || !record.isVerified()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Veuillez valider le code reçu par e-mail avant de finaliser l'inscription."
            );
        }

        codeRepository.deleteByEmail(email);
    }

    private String normalizeAndValidateEmail(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "L'adresse e-mail est obligatoire.");
        }
        String email = rawEmail.trim().toLowerCase();
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Format d'adresse e-mail invalide.");
        }
        return email;
    }

    protected void deliverVerificationEmail(String toEmail, String code) {
        String subject = "TalentFlow — Code de vérification : " + code;
        String htmlContent =
            "<div style=\"font-family:Arial,sans-serif;max-width:520px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">" +
            "<h2 style=\"color:#1967d2;margin-top:0;\">Vérification de votre adresse e-mail</h2>" +
            "<p style=\"color:#334155;font-size:15px;\">Utilisez le code ci-dessous pour confirmer votre inscription sur <strong>TalentFlow</strong> :</p>" +
            "<div style=\"background:#f1f5f9;padding:18px;border-radius:10px;text-align:center;margin:20px 0;\">" +
            "<span style=\"font-size:32px;font-weight:800;letter-spacing:8px;color:#0f172a;\">" + code + "</span>" +
            "</div>" +
            "<p style=\"color:#64748b;font-size:13px;\">Ce code est valable pendant <strong>10 minutes</strong>. Si vous n'êtes pas à l'origine de cette demande, ignorez cet e-mail.</p>" +
            "</div>";

        deliverEmail(toEmail, subject, htmlContent, code);
    }

    protected void deliverEmail(String toEmail, String subject, String htmlContent, String code) {
        if (mailWebhookUrl != null && !mailWebhookUrl.isBlank()) {
            sendViaWebhook(toEmail, subject, htmlContent, code);
            return;
        }
        if (brevoApiKey != null && !brevoApiKey.isBlank()) {
            sendViaBrevo(toEmail, subject, htmlContent);
            return;
        }
        if (resendApiKey != null && !resendApiKey.isBlank()) {
            sendViaResend(toEmail, subject, htmlContent);
            return;
        }

        throw new ApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "Service d'envoi d'e-mails non configuré sur le serveur. Veuillez définir MAIL_WEBHOOK_URL, BREVO_API_KEY ou RESEND_API_KEY dans les variables d'environnement Render."
        );
    }

    /**
     * Best-effort transactional notification email (e.g., interview invitation or cancellation).
     * Never throws so business actions still succeed even if email delivery is temporarily unavailable or unconfigured in dev.
     */
    public void sendNotificationEmailBestEffort(String toEmail, String subject, String htmlContent, String plainText) {
        if (toEmail == null || toEmail.isBlank()) return;
        try {
            if (mailWebhookUrl != null && !mailWebhookUrl.isBlank()) {
                sendViaWebhookRaw(toEmail.trim().toLowerCase(), subject, htmlContent, plainText);
            } else if (brevoApiKey != null && !brevoApiKey.isBlank()) {
                sendViaBrevo(toEmail.trim().toLowerCase(), subject, htmlContent);
            } else if (resendApiKey != null && !resendApiKey.isBlank()) {
                sendViaResend(toEmail.trim().toLowerCase(), subject, htmlContent);
            }
        } catch (Exception e) {
            log.warn("Notification email skipped for {}: {}", toEmail, e.getMessage());
        }
    }

    private void sendViaWebhook(String toEmail, String subject, String htmlContent, String code) {
        sendViaWebhookRaw(
            toEmail,
            subject,
            htmlContent,
            "Votre code de vérification TalentFlow est : " + code + " (valable 10 minutes)."
        );
    }

    private void sendViaWebhookRaw(String toEmail, String subject, String htmlContent, String plainText) {
        try {
            Map<String, Object> body = Map.of(
                "secret", mailWebhookSecret != null ? mailWebhookSecret.trim() : "",
                "to", toEmail,
                "subject", subject,
                "html", htmlContent,
                "text", plainText != null ? plainText : ""
            );
            String json = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(mailWebhookUrl.trim()))
                .timeout(Duration.ofSeconds(25))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            String respBody = response.body() != null ? response.body() : "";
            String compactBody = respBody.replaceAll("\\s+", "");
            if (response.statusCode() < 200 || response.statusCode() >= 300 || !compactBody.contains("\"ok\":true")) {
                log.error("Mail webhook failed ({}): {}", response.statusCode(), respBody);
                throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "Impossible d'envoyer l'e-mail de vérification pour le moment. Vérifiez l'adresse saisie ou réessayez."
                );
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Mail webhook error", e);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Erreur lors de l'envoi de l'e-mail de vérification.");
        }
    }

    private void sendViaBrevo(String toEmail, String subject, String htmlContent) {
        if (mailFrom == null || mailFrom.isBlank()) {
            throw new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Variable MAIL_FROM manquante sur le serveur pour l'envoi via Brevo."
            );
        }
        try {
            Map<String, Object> body = Map.of(
                "sender", Map.of("name", mailFromName, "email", mailFrom.trim()),
                "to", List.of(Map.of("email", toEmail)),
                "subject", subject,
                "htmlContent", htmlContent
            );
            String json = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.brevo.com/v3/smtp/email"))
                .timeout(Duration.ofSeconds(20))
                .header("accept", "application/json")
                .header("content-type", "application/json")
                .header("api-key", brevoApiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("Brevo email failed ({}): {}", response.statusCode(), response.body());
                throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "Impossible d'envoyer l'e-mail de vérification pour le moment. Vérifiez l'adresse saisie ou réessayez."
                );
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Brevo email error", e);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Erreur lors de l'envoi de l'e-mail de vérification.");
        }
    }

    private void sendViaResend(String toEmail, String subject, String htmlContent) {
        String sender = (mailFrom != null && !mailFrom.isBlank()) ? mailFrom.trim() : "onboarding@resend.dev";
        try {
            Map<String, Object> body = Map.of(
                "from", mailFromName + " <" + sender + ">",
                "to", List.of(toEmail),
                "subject", subject,
                "html", htmlContent
            );
            String json = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.resend.com/emails"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + resendApiKey.trim())
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("Resend email failed ({}): {}", response.statusCode(), response.body());
                throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    "Impossible d'envoyer l'e-mail de vérification pour le moment. Vérifiez l'adresse saisie ou réessayez."
                );
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Resend email error", e);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Erreur lors de l'envoi de l'e-mail de vérification.");
        }
    }
}
