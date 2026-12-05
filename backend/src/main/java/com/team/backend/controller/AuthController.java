package com.team.backend.controller;

import com.team.backend.dto.CandidatDTO;
import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.EntrepriseDTO;
import com.team.backend.dto.UtilisateurDTO;
import com.team.backend.entity.Candidat;
import com.team.backend.entity.Entreprise;
import com.team.backend.entity.StatutOffre;
import com.team.backend.entity.Utilisateur;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.OffreRepository;
import com.team.backend.repository.UtilisateurRepository;
import com.team.backend.security.InputValidationUtils;
import com.team.backend.security.JwtTokenService;
import com.team.backend.security.RateLimitService;
import com.team.backend.service.EmailVerificationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final EmailVerificationService emailVerificationService;
    private final UtilisateurRepository utilisateurRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final OffreRepository offreRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final RateLimitService rateLimitService;
    private final DtoMapper mapper;

    public AuthController(
        EmailVerificationService emailVerificationService,
        UtilisateurRepository utilisateurRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        OffreRepository offreRepository,
        PasswordEncoder passwordEncoder,
        JwtTokenService jwtTokenService,
        RateLimitService rateLimitService,
        DtoMapper mapper
    ) {
        this.emailVerificationService = emailVerificationService;
        this.utilisateurRepository = utilisateurRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.offreRepository = offreRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.rateLimitService = rateLimitService;
        this.mapper = mapper;
    }

    public record SendCodeRequest(String email, String nomEntreprise) {}
    public record VerifyCodeRequest(String email, String code) {}
    public record LoginRequest(String email, String password) {}
    public record ResetPasswordRequest(String email, String code, String newPassword) {}

    @PostMapping("/forgot-password")
    public Map<String, Object> forgotPassword(@RequestBody SendCodeRequest req, HttpServletRequest httpRequest) {
        rateLimitService.checkRateLimit("otp-email", httpRequest, 6, 600);
        emailVerificationService.sendPasswordResetCode(req != null ? req.email() : null);
        return Map.of(
            "sent", true,
            "message", "Un code de réinitialisation à 6 chiffres a été envoyé à votre adresse e-mail."
        );
    }

    @PostMapping("/reset-password")
    @Transactional
    public Map<String, Object> resetPassword(@RequestBody ResetPasswordRequest req) {
        if (req == null || req.email() == null || req.email().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "L'adresse e-mail est obligatoire.");
        }
        InputValidationUtils.validateStrongPassword(req.newPassword());
        String normalizedEmail = req.email().trim().toLowerCase();
        emailVerificationService.verifyAndConsumeResetCode(normalizedEmail, req.code());

        Utilisateur u = utilisateurRepository.findByEmail(normalizedEmail)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Compte introuvable."));
        if (!u.isActif()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Votre compte a été désactivé par un administrateur.");
        }
        u.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        utilisateurRepository.save(u);

        return Map.of(
            "reset", true,
            "message", "Votre mot de passe a été réinitialisé avec succès. Vous pouvez maintenant vous connecter."
        );
    }

    @PostMapping("/send-verification-code")
    public Map<String, Object> sendVerificationCode(@RequestBody SendCodeRequest req, HttpServletRequest httpRequest) {
        rateLimitService.checkRateLimit("otp-email", httpRequest, 6, 600);
        if (req != null && req.nomEntreprise() != null && !req.nomEntreprise().isBlank()) {
            String cleanComp = InputValidationUtils.normalizeSpaces(req.nomEntreprise());
            boolean compExists = entrepriseRepository.findAll().stream()
                .anyMatch(existing -> existing.getNomEntreprise() != null
                    && InputValidationUtils.normalizeSpaces(existing.getNomEntreprise()).equalsIgnoreCase(cleanComp));
            if (compExists) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Une entreprise portant le nom « " + cleanComp + " » existe déjà."
                );
            }
        }
        emailVerificationService.sendVerificationCode(req != null ? req.email() : null);
        return Map.of(
            "sent", true,
            "message", "Un code de vérification à 6 chiffres a été envoyé à votre adresse e-mail."
        );
    }

    @PostMapping("/verify-code")
    public Map<String, Object> verifyCode(@RequestBody VerifyCodeRequest req) {
        emailVerificationService.verifyCode(
            req != null ? req.email() : null,
            req != null ? req.code() : null
        );
        return Map.of(
            "verified", true,
            "message", "Adresse e-mail vérifiée avec succès."
        );
    }

    @PostMapping("/login")
    @Transactional(readOnly = true)
    public Map<String, Object> login(@RequestBody LoginRequest req, HttpServletRequest httpRequest) {
        if (req == null || req.email() == null || req.email().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Veuillez saisir votre adresse e-mail.");
        }
        String normalizedEmail = req.email().trim().toLowerCase();
        String rawPassword = req.password() != null ? req.password() : "";

        // Block IP or account if already locked after 5 failed password attempts
        rateLimitService.assertLoginNotLocked(httpRequest, normalizedEmail);

        Utilisateur u = utilisateurRepository.findByEmail(normalizedEmail)
            .orElseThrow(() -> {
                int attempts = rateLimitService.recordFailedLogin(httpRequest, normalizedEmail);
                if (attempts >= RateLimitService.MAX_LOGIN_FAILURES) {
                    return new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Trop de tentatives de connexion échouées (" + attempts + "/" + RateLimitService.MAX_LOGIN_FAILURES
                            + "). Connexion temporairement bloquée pendant 5 minutes."
                    );
                }
                return new ApiException(
                    HttpStatus.NOT_FOUND,
                    "Aucun compte trouvé avec cette adresse e-mail. Veuillez d'abord créer un compte via l'onglet « S'inscrire »."
                );
            });

        if (!u.isActif()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Votre compte a été désactivé par un administrateur.");
        }

        // Verify password if the account has a stored BCrypt hash
        if (u.getPasswordHash() != null && !u.getPasswordHash().isBlank()) {
            if (rawPassword.isBlank() || !passwordEncoder.matches(rawPassword, u.getPasswordHash())) {
                int attempts = rateLimitService.recordFailedLogin(httpRequest, normalizedEmail);
                if (attempts >= RateLimitService.MAX_LOGIN_FAILURES) {
                    throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Trop de tentatives de connexion échouées (" + attempts + "/" + RateLimitService.MAX_LOGIN_FAILURES
                            + "). Connexion temporairement bloquée pendant 5 minutes."
                    );
                }
                int remaining = RateLimitService.MAX_LOGIN_FAILURES - attempts;
                throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "Adresse e-mail ou mot de passe incorrect (" + remaining + " tentative(s) restante(s) avant blocage)."
                );
            }
        } else if (rawPassword.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Veuillez saisir votre mot de passe.");
        }

        // Successful login resets failure counters
        rateLimitService.clearFailedLogins(httpRequest, normalizedEmail);

        String token = jwtTokenService.generateToken(u);

        Map<String, Object> result = new HashMap<>();
        result.put("token", token);

        Candidat c = candidatRepository.findByUtilisateurId(u.getId()).orElse(null);
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId()).orElse(null);

        UtilisateurDTO userDto = mapper.toUtilisateurDTO(
            u,
            c != null ? c.getId() : null,
            e != null ? e.getId() : null
        );
        result.put("user", userDto);

        if (c != null) {
            CandidatDTO candidatDto = mapper.toCandidatDTO(c);
            result.put("candidat", candidatDto);
        }
        if (e != null) {
            long activeOffers = offreRepository.countByEntrepriseIdAndStatut(e.getId(), StatutOffre.ACTIVE);
            EntrepriseDTO entrepriseDto = mapper.toEntrepriseDTO(e, activeOffers);
            result.put("entreprise", entrepriseDto);
        }
        return result;
    }
}
