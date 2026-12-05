package com.team.backend.controller;

import com.team.backend.dto.CandidatDTO;
import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.EntrepriseDTO;
import com.team.backend.dto.UtilisateurDTO;
import com.team.backend.entity.Candidat;
import com.team.backend.entity.Entreprise;
import com.team.backend.entity.RoleUtilisateur;
import com.team.backend.entity.StatutOffre;
import com.team.backend.entity.Utilisateur;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.OffreRepository;
import com.team.backend.repository.UtilisateurRepository;
import com.team.backend.security.AuthenticatedUser;
import com.team.backend.security.InputValidationUtils;
import com.team.backend.security.JwtTokenService;
import com.team.backend.security.SecurityUtils;
import com.team.backend.service.EmailVerificationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/users")
public class UtilisateurController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final UtilisateurRepository utilisateurRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final OffreRepository offreRepository;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;
    private final EmailVerificationService emailVerificationService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;

    public UtilisateurController(
        UtilisateurRepository utilisateurRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        OffreRepository offreRepository,
        SecurityUtils securityUtils,
        DtoMapper mapper,
        EmailVerificationService emailVerificationService,
        PasswordEncoder passwordEncoder,
        JwtTokenService jwtTokenService
    ) {
        this.utilisateurRepository = utilisateurRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.offreRepository = offreRepository;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
        this.emailVerificationService = emailVerificationService;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public Map<String, Object> getCurrentUserProfile() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        return buildUserResponse(u);
    }

    @PostMapping("/sync")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> syncUser(@Valid @RequestBody UtilisateurDTO.SyncRequest req) {
        String cleanEmail = req.email().trim().toLowerCase();
        String cleanNom = req.nom().trim();

        if (!EMAIL_PATTERN.matcher(cleanEmail).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Format d'adresse e-mail invalide.");
        }
        if (cleanNom.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le nom doit contenir au moins 2 caractères.");
        }

        // Email is the unique account ID — never allow overwriting an existing user on registration
        if (utilisateurRepository.findByEmail(cleanEmail).isPresent()) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Un compte existe déjà avec cette adresse e-mail. Veuillez vous connecter."
            );
        }

        // Require strong password (8+ chars, uppercase, lowercase, digit) & valid phone if provided
        InputValidationUtils.validateStrongPassword(req.password());
        String validPhone = InputValidationUtils.normalizeAndValidatePhone(req.telephone());

        // Require verified 6-digit OTP email verification code before creating account
        emailVerificationService.consumeVerifiedCode(cleanEmail, req.verificationCode());

        AuthenticatedUser principal = null;
        try {
            principal = securityUtils.getCurrentPrincipal();
        } catch (Exception ignored) {}

        String uid = (req.firebaseUid() != null && !req.firebaseUid().isBlank())
            ? req.firebaseUid().trim()
            : (principal != null && principal.firebaseUid() != null
                ? principal.firebaseUid()
                : "uid-" + cleanEmail.replaceAll("[^a-zA-Z0-9]", "-") + "-" + System.currentTimeMillis());

        if (utilisateurRepository.findByFirebaseUid(uid).isPresent()) {
            uid = "uid-" + cleanEmail.replaceAll("[^a-zA-Z0-9]", "-") + "-" + System.currentTimeMillis();
        }

        // Never allow self-assigning ADMIN from public registration
        RoleUtilisateur assignedRole = (req.role() == RoleUtilisateur.ENTREPRISE)
            ? RoleUtilisateur.ENTREPRISE
            : RoleUtilisateur.CANDIDAT;

        if (assignedRole == RoleUtilisateur.ENTREPRISE) {
            String cleanCompName = InputValidationUtils.normalizeSpaces(req.nomEntreprise());
            if (cleanCompName == null || cleanCompName.length() < 2) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Le nom de l'entreprise est obligatoire (minimum 2 caractères).");
            }
            boolean compExists = entrepriseRepository.findAll().stream()
                .anyMatch(existing -> existing.getNomEntreprise() != null
                    && InputValidationUtils.normalizeSpaces(existing.getNomEntreprise()).equalsIgnoreCase(cleanCompName));
            if (compExists) {
                throw new ApiException(HttpStatus.CONFLICT, "Une entreprise portant le nom « " + cleanCompName + " » existe déjà.");
            }
        }

        Utilisateur u = new Utilisateur(
            uid,
            cleanNom,
            cleanEmail,
            validPhone,
            assignedRole
        );
        u.setPasswordHash(passwordEncoder.encode(req.password()));
        u.setEmailVerifie(true);
        u = utilisateurRepository.save(u);

        if (assignedRole == RoleUtilisateur.CANDIDAT) {
            Candidat c = new Candidat(
                u,
                req.titreProfil() != null && !req.titreProfil().isBlank() ? req.titreProfil().trim() : "",
                "",
                ""
            );
            if (req.photoUrl() != null && !req.photoUrl().isBlank()) {
                c.setPhotoUrl(req.photoUrl().trim());
            }
            candidatRepository.save(c);
        } else {
            Entreprise e = new Entreprise(
                u,
                req.nomEntreprise().trim(),
                req.secteur() != null && !req.secteur().isBlank() ? req.secteur().trim() : "",
                "",
                ""
            );
            if (req.logoUrl() != null && !req.logoUrl().isBlank()) {
                e.setLogoUrl(req.logoUrl().trim());
            }
            entrepriseRepository.save(e);
        }

        Map<String, Object> response = buildUserResponse(u);
        response.put("token", jwtTokenService.generateToken(u));
        return response;
    }

    @PostMapping("/register")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> registerUser(@Valid @RequestBody UtilisateurDTO.SyncRequest req) {
        return syncUser(req);
    }

    @PutMapping("/me")
    @Transactional
    public Map<String, Object> updateMe(@Valid @RequestBody UtilisateurDTO.UpdateUserRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        String cleanNom = req.nom().trim();
        if (cleanNom.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le nom doit contenir au moins 2 caractères.");
        }
        u.setNom(cleanNom);

        if (req.email() != null && !req.email().isBlank() && !req.email().trim().equalsIgnoreCase(u.getEmail())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "La modification directe de l'adresse e-mail n'est pas autorisée sans vérification."
            );
        }
        if (req.telephone() != null) {
            u.setTelephone(InputValidationUtils.normalizeAndValidatePhone(req.telephone()));
        }
        final Utilisateur savedUser = utilisateurRepository.save(u);

        if (savedUser.getRole() == RoleUtilisateur.CANDIDAT) {
            Candidat c = candidatRepository.findByUtilisateurId(savedUser.getId())
                .orElseGet(() -> new Candidat(savedUser, "", "", ""));
            if (req.titreProfil() != null) c.setTitreProfil(req.titreProfil().trim());
            if (req.adresse() != null) c.setAdresse(req.adresse().trim());
            if (req.competences() != null) c.setCompetences(InputValidationUtils.deduplicateCsvSkills(req.competences()));
            if (req.bio() != null) c.setBio(req.bio().trim());
            if (req.photoUrl() != null && !req.photoUrl().isBlank()) c.setPhotoUrl(req.photoUrl().trim());
            candidatRepository.save(c);
        } else if (savedUser.getRole() == RoleUtilisateur.ENTREPRISE) {
            Entreprise e = entrepriseRepository.findByUtilisateurId(savedUser.getId())
                .orElseGet(() -> new Entreprise(savedUser, savedUser.getNom(), "", "", ""));
            if (req.nomEntreprise() != null && !req.nomEntreprise().isBlank()) {
                String cleanCompName = InputValidationUtils.normalizeSpaces(req.nomEntreprise());
                if (cleanCompName.length() < 2) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Le nom de l'entreprise doit contenir au moins 2 caractères.");
                }
                final Long currentEntId = e.getId();
                boolean compExists = entrepriseRepository.findAll().stream()
                    .filter(other -> currentEntId == null || !other.getId().equals(currentEntId))
                    .anyMatch(other -> other.getNomEntreprise() != null
                        && InputValidationUtils.normalizeSpaces(other.getNomEntreprise()).equalsIgnoreCase(cleanCompName));
                if (compExists) {
                    throw new ApiException(HttpStatus.CONFLICT, "Une autre entreprise porte déjà le nom « " + cleanCompName + " ».");
                }
                e.setNomEntreprise(cleanCompName);
            }
            if (req.secteur() != null) e.setSecteur(req.secteur().trim());
            if (req.adresse() != null) e.setAdresse(req.adresse().trim());
            if (req.siteWeb() != null) e.setSiteWeb(req.siteWeb().trim());
            if (req.description() != null) e.setDescription(req.description().trim());
            if (req.logoUrl() != null && !req.logoUrl().isBlank()) e.setLogoUrl(req.logoUrl().trim());
            entrepriseRepository.save(e);
        }

        return buildUserResponse(savedUser);
    }

    private Map<String, Object> buildUserResponse(Utilisateur u) {
        Map<String, Object> result = new HashMap<>();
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
