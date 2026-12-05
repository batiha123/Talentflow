package com.team.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.team.backend.controller.CandidatureController;
import com.team.backend.dto.TestEtEvaluationDTO.*;
import com.team.backend.entity.*;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.*;
import com.team.backend.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class TestEtEvaluationService {

    private final TestTechniqueRepository testRepository;
    private final PassageTestRepository passageRepository;
    private final EvaluationIARepository evaluationRepository;
    private final CandidatureRepository candidatureRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final OffreRepository offreRepository;
    private final SecurityUtils securityUtils;
    private final OpenRouterAiService openRouterAiService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TestEtEvaluationService(
        TestTechniqueRepository testRepository,
        PassageTestRepository passageRepository,
        EvaluationIARepository evaluationRepository,
        CandidatureRepository candidatureRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        OffreRepository offreRepository,
        SecurityUtils securityUtils,
        OpenRouterAiService openRouterAiService
    ) {
        this.testRepository = testRepository;
        this.passageRepository = passageRepository;
        this.evaluationRepository = evaluationRepository;
        this.candidatureRepository = candidatureRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.offreRepository = offreRepository;
        this.securityUtils = securityUtils;
        this.openRouterAiService = openRouterAiService;
    }

    // =========================================================================
    // TESTS TECHNIQUES
    // =========================================================================

    @Transactional
    public TestTechniqueDTO creerTestPourOffre(CreateTestRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.ENTREPRISE && u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seule une entreprise ou un administrateur peut créer un test technique.");
        }

        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId()).orElse(null);
        Offre offre = null;
        if (req.offreId() != null) {
            offre = offreRepository.findById(req.offreId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
            verifierProprietaireOffre(offre);
            if (ent == null) ent = offre.getEntreprise();
        } else if (ent == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Profil entreprise requis pour créer un test technique.");
        }

        int duree = req.dureeMinutes() != null ? req.dureeMinutes() : 20;
        if (duree < 1 || duree > 240) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La durée du test doit être comprise entre 1 et 240 minutes.");
        }
        int scoreMin = req.scoreMinimum() != null ? req.scoreMinimum() : 60;
        if (scoreMin < 0 || scoreMin > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le score minimum doit être compris entre 0 et 100%.");
        }

        List<QuestionDTO> questions = (req.questionsCustom() != null && !req.questionsCustom().isEmpty())
            ? req.questionsCustom()
            : req.questions();
        if (questions == null || questions.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Un test technique doit contenir au moins une question.");
        }
        validateQuestions(questions);

        String titre = req.titre() != null && !req.titre().isBlank()
            ? req.titre().trim()
            : (offre != null ? "Test Technique - " + offre.getTitre() : "Test Technique QCM");
        if (titre.length() < 3) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le titre du test technique doit contenir au moins 3 caractères.");
        }
        checkDuplicateTestTitle(titre, ent, null);

        TestTechnique t = new TestTechnique();
        t.setEntreprise(ent);
        t.setOffre(offre);
        t.setTitre(titre);
        t.setDescription(req.description() != null ? req.description().trim() : "");
        t.setDureeMinutes(duree);
        t.setScoreMinimum(scoreMin);
        t.setGenereParIa(false);
        boolean estPublie = (req.publie() != null) ? req.publie() : false;
        String statut = (req.statut() != null && !req.statut().isBlank()) ? req.statut().trim().toUpperCase() : (estPublie ? "PUBLIE" : "BROUILLON");
        t.setPublie("PUBLIE".equals(statut));
        t.setStatut(t.isPublie() ? "PUBLIE" : "BROUILLON");
        try {
            t.setQuestionsJson(objectMapper.writeValueAsString(questions));
        } catch (Exception e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Erreur sérialisation questions.");
        }

        t = testRepository.save(t);
        if (offre != null && t.isPublie()) {
            offre.setTestTechnique(t);
            offreRepository.save(offre);
        }
        return toDTO(t, true);
    }

    @Transactional(readOnly = true)
    public List<TestTechniqueDTO> getTestsPourOffre(Long offreId) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        boolean includeAnswers = (u.getRole() == RoleUtilisateur.ENTREPRISE || u.getRole() == RoleUtilisateur.ADMIN);
        boolean isCandidat = (u.getRole() == RoleUtilisateur.CANDIDAT);

        Offre offre = offreRepository.findById(offreId).orElse(null);
        if (offre == null) return Collections.emptyList();

        if (isCandidat) {
            if (offre.getStatut() != StatutOffre.ACTIVE ||
                (offre.getDateExpiration() != null && offre.getDateExpiration().isBefore(java.time.LocalDate.now()))) {
                return Collections.emptyList();
            }
            Candidat cand = candidatRepository.findByUtilisateurId(u.getId()).orElse(null);
            if (cand == null) return Collections.emptyList();
            Optional<Candidature> appOpt = candidatureRepository.findByCandidatIdAndOffreId(cand.getId(), offreId);
            if (appOpt.isEmpty()) return Collections.emptyList();
            StatutCandidature st = appOpt.get().getStatut();
            if (st != StatutCandidature.EN_ATTENTE && st != StatutCandidature.EN_COURS_EXAMEN) {
                return Collections.emptyList();
            }
        }

        List<TestTechnique> result = new ArrayList<>();
        // 1. Primary: test explicitly selected on the offer
        if (offre.getTestTechnique() != null) {
            TestTechnique linked = offre.getTestTechnique();
            if (!isCandidat || linked.isPublie()) {
                result.add(linked);
            }
        }
        // 2. Legacy fallback: tests pointing directly to offre_id
        List<TestTechnique> legacy = isCandidat
            ? testRepository.findByOffreIdAndPublieTrueOrderByDateCreationDesc(offreId)
            : testRepository.findByOffreIdOrderByDateCreationDesc(offreId);
        for (TestTechnique lt : legacy) {
            if (result.stream().noneMatch(existing -> existing.getId().equals(lt.getId()))) {
                result.add(lt);
            }
        }

        return result.stream()
            .map(t -> toDTO(t, includeAnswers))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<TestTechniqueDTO> getMesTestsEntreprise() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) {
            return testRepository.findAll().stream().map(t -> toDTO(t, true)).toList();
        }
        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès réservé aux entreprises."));
        return testRepository.findAllByEntrepriseId(ent.getId()).stream()
            .map(t -> toDTO(t, true))
            .toList();
    }

    @Transactional(readOnly = true)
    public TestTechniqueDTO getTestById(Long id) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        boolean includeAnswers = (u.getRole() == RoleUtilisateur.ENTREPRISE || u.getRole() == RoleUtilisateur.ADMIN);
        TestTechnique t = testRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Test introuvable."));
        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            if (!t.isPublie()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Ce test n'est pas encore publié.");
            }
            Candidat cand = candidatRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil candidat introuvable."));
            List<Candidature> apps = candidatureRepository.findByCandidatIdOrderByDateCandidatureDesc(cand.getId());
            Candidature matchedApp = apps.stream()
                .filter(app -> isTestLinkedToOffer(t, app.getOffre()))
                .findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Vous devez avoir postulé à une offre associée à ce test."));
            boolean alreadyPassed = passageRepository.existsByTestIdAndCandidatureId(t.getId(), matchedApp.getId());
            if (!alreadyPassed) {
                Offre appOffre = matchedApp.getOffre();
                if (appOffre.getStatut() != StatutOffre.ACTIVE ||
                    (appOffre.getDateExpiration() != null && appOffre.getDateExpiration().isBefore(java.time.LocalDate.now()))) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "L'offre d'emploi associée à ce test n'est plus active.");
                }
                if (matchedApp.getStatut() != StatutCandidature.EN_ATTENTE &&
                    matchedApp.getStatut() != StatutCandidature.EN_COURS_EXAMEN) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "Ce test technique n'est plus accessible à ce stade de votre candidature.");
                }
            }
        }
        return toDTO(t, includeAnswers);
    }

    // =========================================================================
    // AGENT IA DE CONCEPTION DE TEST
    // =========================================================================

    public AgentChatResponse chatAvecAgent(AgentChatRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.ENTREPRISE && u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Action réservée aux entreprises.");
        }
        Offre offre = null;
        if (req.offreId() != null) {
            offre = offreRepository.findById(req.offreId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
            verifierProprietaireOffre(offre);
        }
        return openRouterAiService.processAgentChat(req, offre);
    }

    @Transactional
    public TestTechniqueDTO modifierTest(Long id, UpdateTestRequest req) {
        TestTechnique t = testRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Test introuvable."));

        verifierProprietaireTest(t);

        boolean hasAttempts = passageRepository.countByTestId(t.getId()) > 0;
        boolean attachedToOffer = offreRepository.existsByTestTechniqueId(t.getId());

        Boolean targetPublie = null;
        if (req.publie() != null) {
            targetPublie = req.publie();
        }
        if (req.statut() != null && !req.statut().isBlank()) {
            targetPublie = "PUBLIE".equalsIgnoreCase(req.statut().trim());
        }

        if (Boolean.FALSE.equals(targetPublie)) {
            if (hasAttempts) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Impossible de dépublier ce test car des candidats l'ont déjà passé."
                );
            }
            if (attachedToOffer) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Impossible de passer ce test en brouillon car il est associé à une ou plusieurs offres d'emploi."
                );
            }
        }

        if (hasAttempts && req.questions() != null && !req.questions().isEmpty()) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Impossible de modifier les questions de ce test car des candidats l'ont déjà passé. Créez un nouveau test si nécessaire."
            );
        }

        if (req.titre() != null && !req.titre().isBlank()) {
            String newTitre = req.titre().trim();
            if (newTitre.length() < 3) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Le titre du test technique doit contenir au moins 3 caractères.");
            }
            Entreprise owner = t.getEntreprise() != null ? t.getEntreprise() : (t.getOffre() != null ? t.getOffre().getEntreprise() : null);
            checkDuplicateTestTitle(newTitre, owner, t.getId());
            t.setTitre(newTitre);
        }
        if (req.description() != null) t.setDescription(req.description().trim());
        if (req.dureeMinutes() != null) {
            if (req.dureeMinutes() < 1 || req.dureeMinutes() > 240) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La durée du test doit être comprise entre 1 et 240 minutes.");
            }
            t.setDureeMinutes(req.dureeMinutes());
        }
        if (req.scoreMinimum() != null) {
            if (req.scoreMinimum() < 0 || req.scoreMinimum() > 100) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Le score minimum doit être compris entre 0 et 100%.");
            }
            t.setScoreMinimum(req.scoreMinimum());
        }
        if (targetPublie != null) {
            t.setPublie(targetPublie);
            t.setStatut(targetPublie ? "PUBLIE" : "BROUILLON");
        }

        if (req.questions() != null && !req.questions().isEmpty()) {
            validateQuestions(req.questions());
            try {
                t.setQuestionsJson(objectMapper.writeValueAsString(req.questions()));
            } catch (Exception e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Erreur sérialisation questions.");
            }
        }

        t = testRepository.save(t);
        return toDTO(t, true);
    }

    @Transactional
    public TestTechniqueDTO publierTest(Long id) {
        TestTechnique t = testRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Test introuvable."));

        verifierProprietaireTest(t);
        List<QuestionDTO> existingQuestions = parseQuestions(t.getQuestionsJson());
        if (existingQuestions.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de publier un test sans questions.");
        }
        t.setPublie(true);
        t.setStatut("PUBLIE");
        t = testRepository.save(t);
        return toDTO(t, true);
    }

    @Transactional
    public void supprimerTest(Long id) {
        TestTechnique t = testRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Test introuvable."));
        verifierProprietaireTest(t);
        if (passageRepository.countByTestId(t.getId()) > 0) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Impossible de supprimer ce test car des candidats l'ont déjà passé."
            );
        }
        if (offreRepository.existsByTestTechniqueId(t.getId())) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Impossible de supprimer ce test car il est associé à une ou plusieurs offres d'emploi. Retirez-le d'abord de ces offres."
            );
        }
        testRepository.delete(t);
    }

    @Transactional(readOnly = true)
    public PassageDetailDTO getPassageDetail(Long passageId) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        PassageTest pt = passageRepository.findById(passageId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Passage introuvable."));

        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            if (!pt.getCandidature().getCandidat().getUtilisateur().getId().equals(u.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Accès refusé à ce résultat de test.");
            }
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            verifierProprietaireOffre(pt.getCandidature().getOffre());
        }

        TestTechnique test = pt.getTest();
        List<QuestionDTO> questions = parseQuestions(test.getQuestionsJson());

        List<Integer> reponsesChoisies = Collections.emptyList();
        if (pt.getReponsesJson() != null && !pt.getReponsesJson().isBlank()) {
            try {
                reponsesChoisies = objectMapper.readValue(pt.getReponsesJson(), new TypeReference<List<Integer>>() {});
            } catch (Exception ignored) {}
        }

        List<DetailReponseQuestion> details = new ArrayList<>();
        for (int i = 0; i < questions.size(); i++) {
            QuestionDTO q = questions.get(i);
            int choix = i < reponsesChoisies.size() ? reponsesChoisies.get(i) : -1;
            boolean estCorrect = (choix == q.bonneReponse());
            details.add(new DetailReponseQuestion(
                i + 1,
                q.question(),
                q.options(),
                choix,
                q.bonneReponse(),
                estCorrect,
                q.explication()
            ));
        }

        Candidat cand = pt.getCandidature().getCandidat();
        return new PassageDetailDTO(
            pt.getId(),
            test.getId(),
            test.getTitre(),
            pt.getCandidature().getId(),
            cand.getUtilisateur().getNom(),
            cand.getUtilisateur().getEmail(),
            pt.getScore(),
            pt.getBonnesReponses(),
            pt.getTotalQuestions(),
            pt.isReussi(),
            pt.getDatePassage(),
            details
        );
    }

    private void verifierProprietaireTest(TestTechnique test) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) return;
        if (u.getRole() != RoleUtilisateur.ENTREPRISE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Action réservée aux entreprises.");
        }
        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil entreprise introuvable."));
        Entreprise owner = test.getEntreprise() != null
            ? test.getEntreprise()
            : (test.getOffre() != null ? test.getOffre().getEntreprise() : null);
        if (owner == null || !owner.getId().equals(ent.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Ce test technique ne vous appartient pas.");
        }
    }

    private boolean isTestLinkedToOffer(TestTechnique test, Offre offre) {
        if (test == null || offre == null) return false;
        if (offre.getTestTechnique() != null && offre.getTestTechnique().getId().equals(test.getId())) {
            return true;
        }
        return test.getOffre() != null && test.getOffre().getId().equals(offre.getId());
    }

    private void verifierProprietaireOffre(Offre offre) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) return;
        if (u.getRole() != RoleUtilisateur.ENTREPRISE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Action réservée aux entreprises.");
        }
        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil entreprise introuvable."));
        if (!offre.getEntreprise().getId().equals(ent.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Cette offre ne vous appartient pas.");
        }
    }

    private void checkDuplicateTestTitle(String rawTitle, Entreprise entreprise, Long excludeTestId) {
        if (rawTitle == null || entreprise == null) return;
        String norm = rawTitle.trim().replaceAll("\\s+", " ");
        boolean exists = testRepository.findAllByEntrepriseId(entreprise.getId()).stream()
            .filter(existing -> excludeTestId == null || !existing.getId().equals(excludeTestId))
            .anyMatch(existing -> existing.getTitre() != null
                && existing.getTitre().trim().replaceAll("\\s+", " ").equalsIgnoreCase(norm));
        if (exists) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Un test technique intitulé « " + norm + " » existe déjà dans votre bibliothèque."
            );
        }
    }

    private void validateQuestions(List<QuestionDTO> questions) {
        if (questions.size() > 50) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Un test technique ne peut pas dépasser 50 questions.");
        }
        Set<String> seenQuestions = new HashSet<>();
        for (int i = 0; i < questions.size(); i++) {
            QuestionDTO q = questions.get(i);
            if (q.question() == null || q.question().isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " ne peut pas être vide.");
            }
            if (q.question().trim().length() > 500) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " ne peut pas dépasser 500 caractères.");
            }
            String normQ = q.question().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            if (!seenQuestions.add(normQ)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " est en doublon avec une autre question du test.");
            }
            if (q.options() == null || q.options().size() < 2) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " doit proposer au moins 2 choix.");
            }
            if (q.options().size() > 8) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " ne peut pas dépasser 8 choix.");
            }
            Set<String> seenOpts = new HashSet<>();
            for (int j = 0; j < q.options().size(); j++) {
                String opt = q.options().get(j);
                if (opt == null || opt.isBlank()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Le choix #" + (j + 1) + " de la question #" + (i + 1) + " ne peut pas être vide.");
                }
                if (opt.trim().length() > 250) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Le choix #" + (j + 1) + " de la question #" + (i + 1) + " ne peut pas dépasser 250 caractères.");
                }
                String normOpt = opt.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
                if (!seenOpts.add(normOpt)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "La question #" + (i + 1) + " contient deux choix identiques (« " + opt.trim() + " »).");
                }
            }
            if (q.bonneReponse() < 0 || q.bonneReponse() >= q.options().size()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La bonne réponse de la question #" + (i + 1) + " est invalide.");
            }
        }
    }

    // =========================================================================
    // PASSAGE DE TEST (CANDIDAT)
    // =========================================================================

    @Transactional
    public PassageTestDTO soumettreTest(SoumettreTestRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.CANDIDAT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seul un candidat peut passer un test technique.");
        }

        TestTechnique test = testRepository.findById(req.testId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Test introuvable."));

        if (!test.isPublie()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ce test technique n'est pas encore publié.");
        }

        Candidature candApp = candidatureRepository.findById(req.candidatureId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        Candidat currentCand = candidatRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil candidat introuvable."));
        if (!candApp.getCandidat().getId().equals(currentCand.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Cette candidature ne vous appartient pas.");
        }

        if (candApp.getOffre().getStatut() != StatutOffre.ACTIVE ||
            (candApp.getOffre().getDateExpiration() != null && candApp.getOffre().getDateExpiration().isBefore(java.time.LocalDate.now()))) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de passer ce test technique : l'offre d'emploi associée n'est plus active."
            );
        }

        if (candApp.getStatut() != StatutCandidature.EN_ATTENTE &&
            candApp.getStatut() != StatutCandidature.EN_COURS_EXAMEN) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Le test technique ne peut être passé qu'avant la phase d'entretien (statut actuel : " + candApp.getStatut().name() + ")."
            );
        }

        if (!isTestLinkedToOffer(test, candApp.getOffre())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le test ne correspond pas à l'offre postulée.");
        }

        // Un seul passage par test et candidature
        if (passageRepository.existsByTestIdAndCandidatureId(test.getId(), candApp.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, "Vous avez déjà passé ce test technique pour cette candidature.");
        }

        List<QuestionDTO> questions = parseQuestions(test.getQuestionsJson());
        if (questions.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ce test ne contient aucune question.");
        }
        List<Integer> reponses = req.reponsesChoisies() != null ? req.reponsesChoisies() : Collections.emptyList();

        int bonnes = 0;
        for (int i = 0; i < questions.size(); i++) {
            int repChoisie = i < reponses.size() && reponses.get(i) != null ? reponses.get(i) : -1;
            if (repChoisie == questions.get(i).bonneReponse()) {
                bonnes++;
            }
        }
        int total = questions.size();
        int score = Math.round((bonnes * 100f) / total);
        boolean reussi = score >= (test.getScoreMinimum() != null ? test.getScoreMinimum() : 60);

        PassageTest pt = new PassageTest();
        pt.setTest(test);
        pt.setCandidature(candApp);
        pt.setBonnesReponses(bonnes);
        pt.setTotalQuestions(total);
        pt.setScore(score);
        pt.setReussi(reussi);
        try {
            pt.setReponsesJson(objectMapper.writeValueAsString(reponses));
        } catch (Exception ignored) {}
        pt = passageRepository.save(pt);

        genererOuRecalculerEvaluationIA(candApp, score);

        return toPassageDTO(pt);
    }

    @Transactional(readOnly = true)
    public List<PassageTestDTO> getPassagesCandidat() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidat cand = candidatRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Candidat introuvable."));
        List<Candidature> apps = candidatureRepository.findByCandidatIdOrderByDateCandidatureDesc(cand.getId());
        List<PassageTestDTO> results = new ArrayList<>();
        // Return ONLY real test passages stored in MySQL — zero fake auto-generated 95% scores
        for (Candidature app : apps) {
            List<PassageTest> passages = passageRepository.findByCandidatureIdOrderByDatePassageDesc(app.getId());
            results.addAll(passages.stream().map(this::toPassageDTO).toList());
        }
        return results;
    }

    @Transactional(readOnly = true)
    public List<PassageTestDTO> getPassagesPourEntreprise() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) {
            return passageRepository.findAll().stream().map(this::toPassageDTO).toList();
        }
        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Entreprise introuvable."));
        return passageRepository.findByCandidatureOffreEntrepriseIdOrderByDatePassageDesc(ent.getId())
            .stream().map(this::toPassageDTO).toList();
    }

    // =========================================================================
    // ÉVALUATION IA ET NOTE PROFESSIONNELLE
    // =========================================================================

    @Transactional
    public EvaluationIADTO evaluerCandidatureIA(Long candidatureId) {
        Candidature candApp = candidatureRepository.findById(candidatureId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        verifierProprietaireOffre(candApp.getOffre());

        Optional<PassageTest> pt = passageRepository.findByCandidatureIdOrderByDatePassageDesc(candidatureId).stream().findFirst();
        Integer testScore = pt.map(PassageTest::getScore).orElse(null);

        EvaluationIA eval = genererOuRecalculerEvaluationIA(candApp, testScore);
        return toEvaluationDTO(eval);
    }

    @Transactional
    public EvaluationIADTO getEvaluationPourCandidature(Long candidatureId) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidature candApp = candidatureRepository.findById(candidatureId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            if (!candApp.getCandidat().getUtilisateur().getId().equals(u.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Accès refusé.");
            }
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            verifierProprietaireOffre(candApp.getOffre());
        }

        EvaluationIA eval = evaluationRepository.findByCandidatureId(candidatureId)
            .orElseGet(() -> {
                Optional<PassageTest> pt = passageRepository.findByCandidatureIdOrderByDatePassageDesc(candidatureId).stream().findFirst();
                return genererOuRecalculerEvaluationIA(candApp, pt.map(PassageTest::getScore).orElse(null));
            });
        return toEvaluationDTO(eval);
    }

    @Transactional(readOnly = true)
    public List<EvaluationIADTO> getEvaluationsEntreprise() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) {
            return evaluationRepository.findAll().stream().map(this::toEvaluationDTO).toList();
        }
        Entreprise ent = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Entreprise introuvable."));
        return evaluationRepository.findByCandidatureOffreEntrepriseId(ent.getId())
            .stream().map(this::toEvaluationDTO).toList();
    }

    @Transactional
    public EvaluationIADTO validerDecisionRecruteur(Long candidatureId, ValiderDecisionRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.ENTREPRISE && u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Action réservée aux entreprises et administrateurs.");
        }

        Candidature c = candidatureRepository.findById(candidatureId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        verifierProprietaireOffre(c.getOffre());

        if (req.decision() == null || req.decision().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La décision est obligatoire.");
        }
        String decision = req.decision().trim().toUpperCase();
        StatutCandidature nouveauStatut;
        switch (decision) {
            case "ACCEPTEE" -> nouveauStatut = StatutCandidature.ACCEPTEE;
            case "ENTRETIEN" -> nouveauStatut = StatutCandidature.ENTRETIEN;
            case "REFUSEE" -> nouveauStatut = StatutCandidature.REFUSEE;
            case "EN_COURS_EXAMEN" -> nouveauStatut = StatutCandidature.EN_COURS_EXAMEN;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Décision invalide : " + decision);
        }

        // Enforce the exact same strict state machine as CandidatureController
        CandidatureController.validateStatusTransition(c.getStatut(), nouveauStatut, u.getRole());

        if (nouveauStatut == StatutCandidature.ENTRETIEN || nouveauStatut == StatutCandidature.ACCEPTEE) {
            Offre offre = c.getOffre();
            if (offre.getStatut() != StatutOffre.ACTIVE) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Action impossible : l'offre d'emploi associée n'est pas active (statut : " + offre.getStatut().name() + ")."
                );
            }
            boolean hasRequiredTest = (offre.getTestTechnique() != null && offre.getTestTechnique().isPublie())
                || !testRepository.findByOffreIdAndPublieTrueOrderByDateCreationDesc(offre.getId()).isEmpty();
            if (hasRequiredTest && passageRepository.findByCandidatureIdOrderByDatePassageDesc(c.getId()).isEmpty()) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Action impossible : le candidat doit d'abord passer le test technique QCM requis pour cette offre."
                );
            }
        }

        c.setStatut(nouveauStatut);
        if (req.commentaire() != null && !req.commentaire().isBlank()) {
            c.setNoteRecruteur(req.commentaire().trim());
        }
        final Candidature savedCand = candidatureRepository.save(c);

        Optional<PassageTest> pt = passageRepository.findByCandidatureIdOrderByDatePassageDesc(candidatureId).stream().findFirst();
        EvaluationIA eval = evaluationRepository.findByCandidatureId(candidatureId)
            .orElseGet(() -> genererOuRecalculerEvaluationIA(savedCand, pt.map(PassageTest::getScore).orElse(null)));
        eval.setDecisionRecruteur(decision);
        eval.setCommentaireRecruteur(req.commentaire() != null ? req.commentaire().trim() : null);
        eval.setDateValidation(LocalDateTime.now());
        eval = evaluationRepository.save(eval);

        return toEvaluationDTO(eval);
    }

    // =========================================================================
    // MOTEUR D'ÉVALUATION IA (Calcul réel basé uniquement sur les données fournies)
    // =========================================================================

    public EvaluationIA genererOuRecalculerEvaluationIA(Candidature c, Integer scoreTest) {
        Candidat cand = c.getCandidat();
        Offre offre = c.getOffre();

        // 1. Analyse Compétences (score réel 0-100)
        Set<String> reqSkills = parseTokens(offre.getCompetencesRequises());
        Set<String> candSkills = parseTokens(
            (cand.getCompetences() != null ? cand.getCompetences() : "") + ", " +
            (cand.getBio() != null ? cand.getBio() : "") + ", " +
            (cand.getExperience() != null ? cand.getExperience() : "")
        );

        List<String> trouvees = new ArrayList<>();
        List<String> manquantes = new ArrayList<>();
        for (String r : reqSkills) {
            boolean matched = candSkills.stream().anyMatch(cs -> cs.contains(r) || r.contains(cs));
            if (matched) trouvees.add(capitalize(r));
            else manquantes.add(capitalize(r));
        }

        int scoreComp = reqSkills.isEmpty() ? 0 : Math.round((trouvees.size() * 100f) / reqSkills.size());

        // 2. Analyse Expérience (0 si non renseignée)
        String expText = (cand.getExperience() != null ? cand.getExperience().trim().toLowerCase() : "");
        int scoreExp = 0;
        if (!expText.isEmpty()) {
            if (expText.contains("senior") || expText.contains("lead") || expText.contains("architecte")) scoreExp = 95;
            else if (expText.contains("confirmé") || expText.contains("3") || expText.contains("4") || expText.contains("5")) scoreExp = 80;
            else if (expText.contains("junior") || expText.contains("stage") || expText.length() > 20) scoreExp = 60;
            else scoreExp = 40;
        }

        // 3. Analyse Formation (0 si non renseignée)
        String formText = (cand.getFormation() != null ? cand.getFormation().trim().toLowerCase() : "");
        int scoreForm = 0;
        if (!formText.isEmpty()) {
            if (formText.contains("ingénieur") || formText.contains("master") || formText.contains("doctorat")) scoreForm = 95;
            else if (formText.contains("licence") || formText.contains("bachelor")) scoreForm = 75;
            else scoreForm = 55;
        }

        // 4. Analyse Motivation (0 si vide)
        String motivText = (c.getLettreMotivation() != null ? c.getLettreMotivation().trim() : "");
        int scoreMotiv = 0;
        if (motivText.length() > 250) scoreMotiv = 95;
        else if (motivText.length() > 100) scoreMotiv = 80;
        else if (motivText.length() > 30) scoreMotiv = 60;
        else if (!motivText.isEmpty()) scoreMotiv = 35;

        // 5. Complétude réelle du profil
        int filledFields = 0;
        if (cand.getTitreProfil() != null && !cand.getTitreProfil().isBlank()) filledFields++;
        if (cand.getCompetences() != null && !cand.getCompetences().isBlank()) filledFields++;
        if (!expText.isEmpty()) filledFields++;
        if (!formText.isEmpty()) filledFields++;
        if (cand.getCvUrl() != null && !cand.getCvUrl().isBlank()) filledFields++;
        int scoreProfil = Math.round((filledFields * 100f) / 5f);

        // 6. Score Global Pondéré réel (inclut le test UNIQUEMENT s'il a été passé)
        double globalFloat;
        if (scoreTest != null) {
            globalFloat = (scoreComp * 0.35) + (scoreExp * 0.20) + (scoreTest * 0.25) + (scoreForm * 0.10) + (scoreMotiv * 0.10);
        } else {
            globalFloat = (scoreComp * 0.45) + (scoreExp * 0.25) + (scoreForm * 0.15) + (scoreMotiv * 0.15);
        }
        int scoreGlobal = Math.max(0, Math.min(100, (int) Math.round(globalFloat)));
        double noteSur20 = Math.round((scoreGlobal / 5.0) * 10.0) / 10.0;

        int confidenceSignals = filledFields + (scoreTest != null ? 2 : 0) + (!motivText.isEmpty() ? 1 : 0);
        int niveauConfiance = Math.min(100, Math.round((confidenceSignals * 100f) / 8f));

        String reco;
        if (scoreGlobal >= 80) reco = "ACCEPTER";
        else if (scoreGlobal >= 60) reco = "ENTRETIEN";
        else if (scoreGlobal >= 40) reco = "A_EXAMINER";
        else reco = "REFUSER";

        List<String> pointsForts = new ArrayList<>();
        if (scoreComp >= 70) pointsForts.add("Bonne adéquation avec les compétences requises (" + trouvees.size() + "/" + reqSkills.size() + ")");
        if (scoreExp >= 75) pointsForts.add("Expérience professionnelle renseignée et pertinente");
        if (scoreTest != null && scoreTest >= 70) pointsForts.add("Résultat solide au test technique (" + scoreTest + "%)");
        if (scoreMotiv >= 75) pointsForts.add("Lettre de motivation détaillée");
        if (cand.getCvUrl() != null && !cand.getCvUrl().isBlank()) pointsForts.add("CV PDF joint au dossier");

        List<String> pistes = new ArrayList<>();
        if (!manquantes.isEmpty()) pistes.add("Compétences manquantes à vérifier : " + String.join(", ", manquantes.subList(0, Math.min(5, manquantes.size()))));
        if (scoreTest == null) pistes.add("Aucun test technique passé pour cette candidature");
        if (cand.getCvUrl() == null || cand.getCvUrl().isBlank()) pistes.add("Aucun CV PDF joint");
        if (expText.isEmpty()) pistes.add("Expérience non renseignée dans le profil");

        String synthese = String.format(
            "Note évaluée : %.1f/20 (%d%% de correspondance, confiance %d%%). Recommandation : %s.",
            noteSur20, scoreGlobal, niveauConfiance, reco
        );

        c.setScoreMatching(scoreGlobal);
        candidatureRepository.save(c);

        EvaluationIA eval = evaluationRepository.findByCandidatureId(c.getId()).orElseGet(EvaluationIA::new);
        eval.setCandidature(c);
        eval.setNoteSur20(noteSur20);
        eval.setScoreGlobal(scoreGlobal);
        eval.setScoreCompetences(scoreComp);
        eval.setScoreExperience(scoreExp);
        eval.setScoreFormation(scoreForm);
        eval.setScoreMotivation(scoreMotiv);
        eval.setScoreProfil(scoreProfil);
        eval.setScoreTest(scoreTest);
        eval.setRecommandation(reco);
        eval.setNiveauConfiance(niveauConfiance);
        try {
            eval.setCompetencesTrouvees(objectMapper.writeValueAsString(trouvees));
            eval.setCompetencesManquantes(objectMapper.writeValueAsString(manquantes));
            eval.setPointsForts(objectMapper.writeValueAsString(pointsForts));
            eval.setPointsAmelioration(objectMapper.writeValueAsString(pistes));
        } catch (Exception ignored) {}
        eval.setSynthese(synthese);
        eval.setDateEvaluation(LocalDateTime.now());

        return evaluationRepository.save(eval);
    }

    // =========================================================================
    // MAPPERS ET HELPERS
    // =========================================================================

    private TestTechniqueDTO toDTO(TestTechnique t, boolean includeAnswers) {
        List<QuestionDTO> raw = parseQuestions(t.getQuestionsJson());
        List<QuestionDTO> questions = raw;
        if (!includeAnswers) {
            questions = raw.stream()
                .map(q -> new QuestionDTO(q.id(), q.question(), q.options(), -1, ""))
                .toList();
        }
        long nbPassages = passageRepository.countByTestId(t.getId());
        Offre linkedOffre = t.getOffre();
        Entreprise owner = t.getEntreprise() != null
            ? t.getEntreprise()
            : (linkedOffre != null ? linkedOffre.getEntreprise() : null);
        return new TestTechniqueDTO(
            t.getId(),
            linkedOffre != null ? linkedOffre.getId() : null,
            linkedOffre != null ? linkedOffre.getTitre() : null,
            owner != null ? owner.getNomEntreprise() : null,
            t.getTitre(),
            t.getDescription(),
            t.getDureeMinutes(),
            t.getScoreMinimum(),
            questions,
            t.isGenereParIa(),
            t.isPublie(),
            t.getStatut() != null ? t.getStatut() : (t.isPublie() ? "PUBLIE" : "BROUILLON"),
            t.getDateCreation(),
            nbPassages
        );
    }

    private PassageTestDTO toPassageDTO(PassageTest pt) {
        Candidat c = pt.getCandidature().getCandidat();
        Offre appOffre = pt.getCandidature().getOffre();
        return new PassageTestDTO(
            pt.getId(),
            pt.getTest().getId(),
            pt.getTest().getTitre(),
            pt.getCandidature().getId(),
            c.getId(),
            c.getUtilisateur().getNom(),
            c.getUtilisateur().getEmail(),
            appOffre != null ? appOffre.getId() : null,
            appOffre != null ? appOffre.getTitre() : null,
            pt.getBonnesReponses(),
            pt.getTotalQuestions(),
            pt.getScore(),
            pt.isReussi(),
            pt.getDatePassage()
        );
    }

    private EvaluationIADTO toEvaluationDTO(EvaluationIA eval) {
        Candidature c = eval.getCandidature();
        Candidat cand = c.getCandidat();
        return new EvaluationIADTO(
            eval.getId(),
            c.getId(),
            cand.getId(),
            cand.getUtilisateur().getNom(),
            cand.getUtilisateur().getEmail(),
            cand.getTitreProfil(),
            c.getCvUrlSpecifique() != null ? c.getCvUrlSpecifique() : cand.getCvUrl(),
            c.getOffre().getId(),
            c.getOffre().getTitre(),
            c.getOffre().getEntreprise().getNomEntreprise(),
            eval.getNoteSur20(),
            eval.getScoreGlobal(),
            eval.getScoreCompetences(),
            eval.getScoreExperience(),
            eval.getScoreFormation(),
            eval.getScoreMotivation(),
            eval.getScoreProfil(),
            eval.getScoreTest(),
            eval.getRecommandation(),
            eval.getNiveauConfiance(),
            parseStringList(eval.getCompetencesTrouvees()),
            parseStringList(eval.getCompetencesManquantes()),
            parseStringList(eval.getPointsForts()),
            parseStringList(eval.getPointsAmelioration()),
            eval.getSynthese(),
            eval.getDecisionRecruteur(),
            eval.getCommentaireRecruteur(),
            eval.getDateValidation(),
            eval.getDateEvaluation()
        );
    }

    private List<QuestionDTO> parseQuestions(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<List<QuestionDTO>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private Set<String> parseTokens(String text) {
        if (text == null) return Collections.emptySet();
        return Arrays.stream(text.toLowerCase().split("[,;\\n•·/|]"))
            .map(String::trim)
            .filter(s -> s.length() >= 2)
            .collect(Collectors.toSet());
    }

    private String capitalize(String str) {
        if (str == null || str.isEmpty()) return "";
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }
}
