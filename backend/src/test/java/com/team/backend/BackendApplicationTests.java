package com.team.backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.team.backend.dto.CandidatureDTO;
import com.team.backend.dto.EntretienDTO;
import com.team.backend.dto.OffreDTO;
import com.team.backend.dto.UtilisateurDTO;
import com.team.backend.entity.EmailVerificationCode;
import com.team.backend.entity.RoleUtilisateur;
import com.team.backend.entity.StatutCandidature;
import com.team.backend.entity.Utilisateur;
import com.team.backend.repository.EmailVerificationCodeRepository;
import com.team.backend.repository.UtilisateurRepository;
import com.team.backend.security.JwtTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class BackendApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EmailVerificationCodeRepository verificationCodeRepository;

    @Autowired
    private UtilisateurRepository utilisateurRepository;

    @Autowired
    private JwtTokenService jwtTokenService;

    private String CANDIDAT_TOKEN;
    private String ENTREPRISE_TOKEN;
    private String ADMIN_TOKEN;

    @BeforeEach
    void initSignedTokens() {
        Utilisateur cand = utilisateurRepository.findByEmail("marie.dubois@talentflow.io").orElseThrow();
        Utilisateur ent = utilisateurRepository.findByEmail("recrutement@novastudio.io").orElseThrow();
        Utilisateur adm = utilisateurRepository.findByEmail("admin@talentflow.io").orElseThrow();
        CANDIDAT_TOKEN = "Bearer " + jwtTokenService.generateToken(cand);
        ENTREPRISE_TOKEN = "Bearer " + jwtTokenService.generateToken(ent);
        ADMIN_TOKEN = "Bearer " + jwtTokenService.generateToken(adm);
    }

    @Test
    void shouldListPublicJobOffersAndFilter() throws Exception {
        mockMvc.perform(get("/api/offres")
                .param("keyword", "Java")
                .param("typeContrat", "CDI"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content").isArray())
            .andExpect(jsonPath("$.content[0].titre").exists());
    }

    @Test
    void shouldReturnAuthenticatedCandidateProfile() throws Exception {
        mockMvc.perform(get("/api/users/me")
                .header("Authorization", CANDIDAT_TOKEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.email").value("marie.dubois@talentflow.io"))
            .andExpect(jsonPath("$.user.role").value("CANDIDAT"));
    }

    @Test
    void shouldPreventDuplicateApplicationAndEnforceStateMachine() throws Exception {
        // Offer 1 already applied by Candidat 1 in DataSeeder -> should return 409 CONFLICT
        CandidatureDTO.CreateRequest duplicateReq = new CandidatureDTO.CreateRequest(1L, "Test doublon", null);
        mockMvc.perform(post("/api/candidatures")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(duplicateReq)))
            .andExpect(status().isConflict());

        // Offer 3 not yet applied by Candidat 1 -> should return 201 CREATED
        CandidatureDTO.CreateRequest validReq = new CandidatureDTO.CreateRequest(3L, "Très motivée par Lumen AI", null);
        mockMvc.perform(post("/api/candidatures")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.statut").value("EN_ATTENTE"));

        // Refuse candidature 1 -> 200 OK
        CandidatureDTO.UpdateStatutRequest refuseReq = new CandidatureDTO.UpdateStatutRequest(
            StatutCandidature.REFUSEE,
            "Profil non retenu."
        );
        mockMvc.perform(patch("/api/candidatures/1/statut")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(refuseReq)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statut").value("REFUSEE"));

        // Attempt to ACCEPT after REFUSE -> MUST BE REJECTED with 400 BAD REQUEST
        CandidatureDTO.UpdateStatutRequest acceptAfterRefuse = new CandidatureDTO.UpdateStatutRequest(
            StatutCandidature.ACCEPTEE,
            "Tentative invalide"
        );
        mockMvc.perform(patch("/api/candidatures/1/statut")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(acceptAfterRefuse)))
            .andExpect(status().isBadRequest());

        // Attempt to schedule interview on REFUSED candidature -> MUST BE REJECTED with 400
        EntretienDTO.CreateRequest interviewOnRefused = new EntretienDTO.CreateRequest(
            1L,
            LocalDateTime.now().plusDays(2),
            "Visioconférence",
            "https://meet.jit.si/test",
            null
        );
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(interviewOnRefused)))
            .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRejectPastInterviewDateAndInvalidOffers() throws Exception {
        // Scheduling interview on another company's candidature -> 403 FORBIDDEN
        EntretienDTO.CreateRequest pastInterview = new EntretienDTO.CreateRequest(
            2L,
            LocalDateTime.now().minusDays(1),
            "Visioconférence",
            "https://meet.jit.si/past",
            null
        );
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(pastInterview)))
            .andExpect(status().isForbidden());

        // Scheduling interview in the past (authorized actor) -> MUST BE REJECTED with 400
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ADMIN_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(pastInterview)))
            .andExpect(status().isBadRequest());

        // Offer with salaireMax < salaire -> MUST BE REJECTED with 400
        OffreDTO.SaveRequest invertedSalary = new OffreDTO.SaveRequest(
            "Backend Engineer Test Salary",
            "Description valide de plus de dix caractères.",
            null,
            null,
            "Paris, France",
            "Hybride",
            "Ingénierie & Tech",
            "CDI",
            "Confirmé",
            "Java",
            new BigDecimal("80000"),
            new BigDecimal("50000"),
            LocalDate.now().plusDays(30),
            null,
            null
        );
        mockMvc.perform(post("/api/offres")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invertedSalary)))
            .andExpect(status().isBadRequest());

        // Offer with past expiration date -> MUST BE REJECTED with 400
        OffreDTO.SaveRequest pastExp = new OffreDTO.SaveRequest(
            "Backend Engineer Past Exp",
            "Description valide de plus de dix caractères.",
            null,
            null,
            "Paris, France",
            "Hybride",
            "Ingénierie & Tech",
            "CDI",
            "Confirmé",
            "Java",
            new BigDecimal("50000"),
            new BigDecimal("65000"),
            LocalDate.now().minusDays(2),
            null,
            null
        );
        mockMvc.perform(post("/api/offres")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(pastExp)))
            .andExpect(status().isBadRequest());

        // Valid offer creation -> 201 CREATED, then duplicate title -> 409 CONFLICT
        OffreDTO.SaveRequest validOffer = new OffreDTO.SaveRequest(
            "Cloud Platform Engineer (AWS / Kubernetes)",
            "Concevez et opérez notre infrastructure multi-régions.",
            "Automatisation Terraform et observabilité.",
            "3+ ans sur AWS et Kubernetes.",
            "Paris, France",
            "Hybride",
            "Ingénierie & Tech",
            "CDI",
            "Confirmé",
            "AWS, Kubernetes, Terraform, Docker",
            new BigDecimal("60000"),
            new BigDecimal("72000"),
            LocalDate.now().plusDays(30),
            null,
            null
        );
        mockMvc.perform(post("/api/offres")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validOffer)))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/offres")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(validOffer)))
            .andExpect(status().isConflict());
    }

    @Test
    void shouldRequireVerifiedEmailOtpAndVerifyPasswordOnLogin() throws Exception {
        String newEmail = "qa.tester@example.com";

        // Attempt to register WITHOUT verified OTP -> 400 BAD REQUEST
        UtilisateurDTO.SyncRequest unverifiedReq = new UtilisateurDTO.SyncRequest(
            null, "QA Tester", newEmail, "Secret123!", "000000", null,
            RoleUtilisateur.CANDIDAT, null, null, "QA Engineer", null, null
        );
        mockMvc.perform(post("/api/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(unverifiedReq)))
            .andExpect(status().isBadRequest());

        // Persist a real OTP in DB and verify it through /api/auth/verify-code
        verificationCodeRepository.save(new EmailVerificationCode(newEmail, "654321", LocalDateTime.now().plusMinutes(10)));

        mockMvc.perform(post("/api/auth/verify-code")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", newEmail, "code", "654321"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.verified").value(true));

        // Now register with verified OTP -> 201 CREATED
        UtilisateurDTO.SyncRequest verifiedReq = new UtilisateurDTO.SyncRequest(
            null, "QA Tester", newEmail, "Secret123!", "654321", null,
            RoleUtilisateur.CANDIDAT, null, null, "QA Engineer", null, null
        );
        mockMvc.perform(post("/api/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(verifiedReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.user.email").value(newEmail));

        // Duplicate registration with same email -> 409 CONFLICT
        mockMvc.perform(post("/api/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(verifiedReq)))
            .andExpect(status().isConflict());

        // Login with WRONG password -> 401 UNAUTHORIZED
        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", newEmail, "password", "WrongPass!"))))
            .andExpect(status().isUnauthorized());

        // Login with CORRECT password -> 200 OK
        mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", newEmail, "password", "Secret123!"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.email").value(newEmail))
            .andExpect(jsonPath("$.token").exists());

        // Weak password on registration (no uppercase) -> 400 BAD REQUEST
        UtilisateurDTO.SyncRequest weakPassReq = new UtilisateurDTO.SyncRequest(
            null, "Weak User", "weak.pass@example.com", "weakpass123", "111111", "22123456",
            RoleUtilisateur.CANDIDAT, null, null, "QA", null, null
        );
        mockMvc.perform(post("/api/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(weakPassReq)))
            .andExpect(status().isBadRequest());

        // Invalid phone (< 8 digits) on profile update -> 400 BAD REQUEST
        mockMvc.perform(put("/api/users/me")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("nom", "Marie Dubois", "telephone", "1234"))))
            .andExpect(status().isBadRequest());

        // 5 consecutive wrong password attempts -> 5th attempt triggers 429 lockout
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/api/auth/login")
                    .header("X-Forwarded-For", "198.51.100.77")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("email", newEmail, "password", "WrongPass1!"))))
                .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/auth/login")
                .header("X-Forwarded-For", "198.51.100.77")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", newEmail, "password", "WrongPass1!"))))
            .andExpect(status().isTooManyRequests());
    }

    @Test
    void shouldEnforceRoleBasedAccessControlAndLockEvaluations() throws Exception {
        // Unauthenticated cannot access evaluations-tests anymore -> 401/403
        mockMvc.perform(get("/api/evaluations-tests/entreprise"))
            .andExpect(status().isForbidden());

        // Candidate cannot access Admin endpoints -> 403 FORBIDDEN
        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", CANDIDAT_TOKEN))
            .andExpect(status().isForbidden());

        // Admin can access Admin endpoints -> 200 OK
        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", ADMIN_TOKEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content").isArray());

        // Forged unsigned dev-token MUST BE REJECTED -> 403 FORBIDDEN
        mockMvc.perform(get("/api/users/me")
                .header("Authorization", "Bearer dev-token:uid-admin-1:admin@talentflow.io:Admin"))
            .andExpect(status().isForbidden());

        // Public /api/bd and /bd MUST BE LOCKED DOWN -> 403 FORBIDDEN
        mockMvc.perform(get("/api/bd"))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/bd"))
            .andExpect(status().isForbidden());

        // /api/stats/admin MUST BE LOCKED TO ADMIN -> 403 for Candidate/Company, 200 for Admin
        mockMvc.perform(get("/api/stats/admin").header("Authorization", CANDIDAT_TOKEN))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/stats/admin").header("Authorization", ENTREPRISE_TOKEN))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/stats/admin").header("Authorization", ADMIN_TOKEN))
            .andExpect(status().isOk());

        // javascript: protocol URL injection MUST BE REJECTED -> 400 BAD REQUEST
        mockMvc.perform(patch("/api/candidats/me/photo")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("photoUrl", "javascript:alert(1)"))))
            .andExpect(status().isBadRequest());
    }

    @Test
    void shouldCreateStandaloneTestAndAttachToOffer() throws Exception {
        // 1. Create a standalone published QCM test (offreId = null)
        Map<String, Object> testPayload = Map.of(
            "titre", "QCM Java Reusable",
            "description", "Test technique réutilisable",
            "dureeMinutes", 20,
            "scoreMinimum", 60,
            "publie", true,
            "statut", "PUBLIE",
            "questions", java.util.List.of(
                Map.of(
                    "id", 1,
                    "question", "Quel mot-clé empêche l'héritage d'une classe Java ?",
                    "options", java.util.List.of("final", "static"),
                    "bonneReponse", 0,
                    "explication", "final empêche l'extension"
                )
            )
        );
        String testResp = mockMvc.perform(post("/api/evaluations-tests/tests")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(testPayload)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.titre").value("QCM Java Reusable"))
            .andExpect(jsonPath("$.publie").value(true))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Long createdTestId = objectMapper.readTree(testResp).get("id").asLong();

        // 2. Create a new Offer referencing that reusable QCM test
        OffreDTO.SaveRequest offerWithTest = new OffreDTO.SaveRequest(
            "Java Backend QA Offer",
            "Description détaillée pour tester le QCM attaché.",
            null,
            null,
            "Tunis",
            "Hybride",
            "Ingénierie & Tech",
            "CDI",
            "Confirmé",
            "Java, Spring Boot",
            new BigDecimal("40000"),
            new BigDecimal("50000"),
            LocalDate.now().plusDays(30),
            null,
            createdTestId
        );
        String offerResp = mockMvc.perform(post("/api/offres")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(offerWithTest)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.testTechniqueId").value(createdTestId))
            .andExpect(jsonPath("$.testTechniqueTitre").value("QCM Java Reusable"))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Long createdOfferId = objectMapper.readTree(offerResp).get("id").asLong();

        // 3. Attempting to delete a test currently attached to an offer -> 409 CONFLICT
        mockMvc.perform(delete("/api/evaluations-tests/tests/" + createdTestId)
                .header("Authorization", ENTREPRISE_TOKEN))
            .andExpect(status().isConflict());

        // 4. Candidate applies to this offer
        String appResp = mockMvc.perform(post("/api/candidatures")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CandidatureDTO.CreateRequest(createdOfferId, "Motivé", null))))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
        Long createdAppId = objectMapper.readTree(appResp).get("id").asLong();

        // 5. Strict pipeline: Company CANNOT schedule interview or accept BEFORE candidate takes the QCM test -> 400
        EntretienDTO.CreateRequest earlyInterview = new EntretienDTO.CreateRequest(
            createdAppId, LocalDateTime.now().plusDays(2), "Visioconférence", "https://meet.jit.si/early", null
        );
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(earlyInterview)))
            .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/candidatures/" + createdAppId + "/statut")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CandidatureDTO.UpdateStatutRequest(StatutCandidature.ACCEPTEE, "Trop tôt"))))
            .andExpect(status().isBadRequest());

        // 6. Candidate takes the QCM test -> 200 OK
        mockMvc.perform(post("/api/evaluations-tests/tests/passer")
                .header("Authorization", CANDIDAT_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "testId", createdTestId,
                    "candidatureId", createdAppId,
                    "reponsesChoisies", java.util.List.of(0)
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.score").value(100))
            .andExpect(jsonPath("$.reussi").value(true));

        // 7. Now Company CAN schedule interview -> 201 CREATED
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(earlyInterview)))
            .andExpect(status().isCreated());

        // 7b. Attempting to schedule a SECOND interview on the same candidature -> 409 CONFLICT
        mockMvc.perform(post("/api/entretiens")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(earlyInterview)))
            .andExpect(status().isConflict());

        // 8. Once in ENTRETIEN, GET /tests/offre/{id} for candidate returns empty list
        mockMvc.perform(get("/api/evaluations-tests/tests/offre/" + createdOfferId)
                .header("Authorization", CANDIDAT_TOKEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$").isEmpty());

        // 9. Accepting the candidate automatically marks their pending PLANIFIE interview as TERMINE
        mockMvc.perform(patch("/api/candidatures/" + createdAppId + "/statut")
                .header("Authorization", ENTREPRISE_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CandidatureDTO.UpdateStatutRequest(StatutCandidature.ACCEPTEE, "Bienvenue dans l'équipe !"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statut").value("ACCEPTEE"));

        mockMvc.perform(get("/api/entretiens/me")
                .header("Authorization", CANDIDAT_TOKEN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.candidatureId == " + createdAppId + ")].statut").value(org.hamcrest.Matchers.contains("TERMINE")));
    }
}
