package com.team.backend.controller;

import com.team.backend.dto.CandidatureDTO;
import com.team.backend.dto.DtoMapper;
import com.team.backend.entity.*;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.CandidatureRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.EntretienRepository;
import com.team.backend.repository.OffreRepository;
import com.team.backend.repository.PassageTestRepository;
import com.team.backend.repository.TestTechniqueRepository;
import com.team.backend.security.SecurityUtils;
import com.team.backend.service.EmailVerificationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/candidatures")
public class CandidatureController {

    private final CandidatureRepository candidatureRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final EntretienRepository entretienRepository;
    private final OffreRepository offreRepository;
    private final PassageTestRepository passageTestRepository;
    private final TestTechniqueRepository testTechniqueRepository;
    private final EmailVerificationService emailService;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public CandidatureController(
        CandidatureRepository candidatureRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        EntretienRepository entretienRepository,
        OffreRepository offreRepository,
        PassageTestRepository passageTestRepository,
        TestTechniqueRepository testTechniqueRepository,
        EmailVerificationService emailService,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.candidatureRepository = candidatureRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.entretienRepository = entretienRepository;
        this.offreRepository = offreRepository;
        this.passageTestRepository = passageTestRepository;
        this.testTechniqueRepository = testTechniqueRepository;
        this.emailService = emailService;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
    }

    public static void validateStatusTransition(
        StatutCandidature current,
        StatutCandidature target,
        RoleUtilisateur actorRole
    ) {
        if (target == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le nouveau statut est obligatoire.");
        }
        if (current == target) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cette candidature possède déjà le statut « " + target.name() + " ».");
        }

        // Terminal states cannot be modified by anyone
        if (current == StatutCandidature.ACCEPTEE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de modifier une candidature déjà acceptée.");
        }
        if (current == StatutCandidature.REFUSEE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de modifier une candidature déjà refusée.");
        }
        if (current == StatutCandidature.RETIREE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de modifier une candidature retirée par le candidat.");
        }

        if (actorRole == RoleUtilisateur.CANDIDAT) {
            if (target != StatutCandidature.RETIREE) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Un candidat peut uniquement retirer sa candidature.");
            }
            return;
        }

        // Recruiter / Admin cannot withdraw on behalf of candidate
        if (target == StatutCandidature.RETIREE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Seul le candidat peut retirer sa candidature.");
        }

        // Prevent backward regression from ENTRETIEN to EN_ATTENTE or EN_COURS_EXAMEN
        if (current == StatutCandidature.ENTRETIEN &&
            (target == StatutCandidature.EN_ATTENTE || target == StatutCandidature.EN_COURS_EXAMEN)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Une candidature en phase d'entretien ne peut pas revenir en attente ou en examen.");
        }
        if (current == StatutCandidature.EN_COURS_EXAMEN && target == StatutCandidature.EN_ATTENTE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Une candidature en cours d'examen ne peut pas revenir en attente.");
        }
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public CandidatureDTO postuler(@Valid @RequestBody CandidatureDTO.CreateRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.CANDIDAT) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seul un candidat peut postuler à une offre.");
        }
        Candidat candidat = candidatRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Veuillez compléter votre profil candidat avant de postuler."));

        Offre offre = offreRepository.findById(req.offreId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));

        if (offre.getStatut() != StatutOffre.ACTIVE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cette offre n'est plus ouverte aux candidatures.");
        }

        if (offre.getEntreprise() != null && offre.getEntreprise().getUtilisateur() != null && !offre.getEntreprise().getUtilisateur().isActif()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cette offre n'est plus disponible car le compte entreprise est désactivé.");
        }

        if (offre.getDateExpiration() != null && offre.getDateExpiration().isBefore(LocalDate.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Cette offre d'emploi a expiré et n'accepte plus de candidatures.");
        }

        if (candidatureRepository.existsByCandidatIdAndOffreId(candidat.getId(), offre.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, "Vous avez déjà postulé à cette offre d'emploi.");
        }

        String effectiveCv = (req.cvUrlSpecifique() != null && !req.cvUrlSpecifique().isBlank())
            ? req.cvUrlSpecifique().trim()
            : candidat.getCvUrl();
        if (effectiveCv == null || effectiveCv.isBlank()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Un CV est obligatoire pour postuler. Veuillez joindre un CV PDF ou le renseigner dans votre profil."
            );
        }

        if (req.lettreMotivation() != null && req.lettreMotivation().trim().length() > 4000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La lettre de motivation ne peut pas dépasser 4000 caractères.");
        }

        Candidature c = new Candidature();
        c.setCandidat(candidat);
        c.setOffre(offre);
        c.setDateCandidature(LocalDateTime.now());
        c.setStatut(StatutCandidature.EN_ATTENTE);
        c.setLettreMotivation(req.lettreMotivation() != null ? req.lettreMotivation().trim() : null);
        c.setCvUrlSpecifique(effectiveCv);
        c.setScoreMatching(computeMatchingScore(candidat.getCompetences(), offre.getCompetencesRequises()));

        c = candidatureRepository.save(c);
        return mapper.toCandidatureDTO(c);
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public List<CandidatureDTO> getMyCandidatures() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidat candidat = candidatRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès réservé aux candidats."));
        return candidatureRepository.findByCandidatIdOrderByDateCandidatureDesc(candidat.getId()).stream()
            .map(mapper::toCandidatureDTO)
            .toList();
    }

    @GetMapping("/entreprise")
    @Transactional(readOnly = true)
    public List<CandidatureDTO> getEntrepriseCandidatures(@RequestParam(required = false) Long offreId) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.ADMIN) {
            List<Candidature> all = (offreId != null)
                ? candidatureRepository.findByOffreIdOrderByDateCandidatureDesc(offreId)
                : candidatureRepository.findAll();
            return all.stream().map(mapper::toCandidatureDTO).toList();
        }

        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès réservé aux entreprises."));

        List<Candidature> list;
        if (offreId != null) {
            Offre o = offreRepository.findById(offreId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
            if (!o.getEntreprise().getId().equals(e.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Cette offre n'appartient pas à votre entreprise.");
            }
            list = candidatureRepository.findByOffreIdOrderByDateCandidatureDesc(offreId);
        } else {
            list = candidatureRepository.findByOffreEntrepriseIdOrderByDateCandidatureDesc(e.getId());
        }
        return list.stream().map(mapper::toCandidatureDTO).toList();
    }

    @PatchMapping("/{id}/statut")
    @Transactional
    public CandidatureDTO updateStatut(
        @PathVariable Long id,
        @Valid @RequestBody CandidatureDTO.UpdateStatutRequest req
    ) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidature c = candidatureRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            if (!c.getCandidat().getUtilisateur().getId().equals(u.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Accès refusé.");
            }
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Entreprise introuvable."));
            if (!c.getOffre().getEntreprise().getId().equals(e.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Vous ne pouvez gérer que les candidatures liées à vos offres.");
            }
        }

        validateStatusTransition(c.getStatut(), req.statut(), u.getRole());

        // Strict pipeline: cannot advance to ENTRETIEN or ACCEPTEE if offer is not active, candidate is deactivated, or QCM is untaken
        if (req.statut() == StatutCandidature.ENTRETIEN || req.statut() == StatutCandidature.ACCEPTEE) {
            if (c.getCandidat() != null && c.getCandidat().getUtilisateur() != null && !c.getCandidat().getUtilisateur().isActif()) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Action impossible : le compte de ce candidat a été désactivé par un administrateur."
                );
            }
            Offre offre = c.getOffre();
            if (offre.getStatut() != StatutOffre.ACTIVE) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Action impossible : l'offre d'emploi associée n'est plus active (statut : " + offre.getStatut().name() + ")."
                );
            }
            boolean hasRequiredTest = (offre.getTestTechnique() != null && offre.getTestTechnique().isPublie())
                || !testTechniqueRepository.findByOffreIdAndPublieTrueOrderByDateCreationDesc(offre.getId()).isEmpty();
            if (hasRequiredTest && passageTestRepository.findByCandidatureIdOrderByDatePassageDesc(c.getId()).isEmpty()) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Action impossible : le candidat doit d'abord passer le test technique QCM requis pour cette offre avant de passer en entretien ou d'être accepté."
                );
            }
        }

        c.setStatut(req.statut());
        if (req.noteRecruteur() != null && u.getRole() != RoleUtilisateur.CANDIDAT) {
            c.setNoteRecruteur(req.noteRecruteur().trim());
        }
        c = candidatureRepository.save(c);

        // Sync pending scheduled interviews with final decision
        if (req.statut() == StatutCandidature.RETIREE || req.statut() == StatutCandidature.REFUSEE) {
            List<Entretien> planned = entretienRepository.findByCandidatureIdOrderByDateEntretienAsc(c.getId());
            for (Entretien ent : planned) {
                if (ent.getStatut() == StatutEntretien.PLANIFIE) {
                    ent.setStatut(StatutEntretien.ANNULE);
                    entretienRepository.save(ent);
                }
            }
        } else if (req.statut() == StatutCandidature.ACCEPTEE) {
            List<Entretien> planned = entretienRepository.findByCandidatureIdOrderByDateEntretienAsc(c.getId());
            for (Entretien ent : planned) {
                if (ent.getStatut() == StatutEntretien.PLANIFIE) {
                    ent.setStatut(StatutEntretien.TERMINE);
                    entretienRepository.save(ent);
                }
            }
        }

        // Send real decision email to candidate on ACCEPTEE or REFUSEE, or notify recruiter on RETIREE
        if (req.statut() == StatutCandidature.ACCEPTEE || req.statut() == StatutCandidature.REFUSEE) {
            notifyCandidateDecisionEmail(c, req.statut() == StatutCandidature.ACCEPTEE);
        } else if (req.statut() == StatutCandidature.RETIREE) {
            notifyRecruiterWithdrawalEmail(c);
        }

        return mapper.toCandidatureDTO(c);
    }

    private void notifyRecruiterWithdrawalEmail(Candidature c) {
        try {
            if (c.getOffre() == null || c.getOffre().getEntreprise() == null || c.getOffre().getEntreprise().getUtilisateur() == null) return;
            String toEmail = c.getOffre().getEntreprise().getUtilisateur().getEmail();
            String candName = HtmlUtils.htmlEscape((c.getCandidat() != null && c.getCandidat().getUtilisateur() != null)
                ? c.getCandidat().getUtilisateur().getNom()
                : "Un candidat");
            String rawJobTitle = c.getOffre().getTitre();
            String jobTitle = HtmlUtils.htmlEscape(rawJobTitle);
            String subject = "TalentFlow — Candidature retirée (" + rawJobTitle + ")";
            String html = "<div style=\"font-family:Arial,sans-serif;max-width:540px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
                + "<h2 style=\"color:#475569;margin-top:0;\">Candidature retirée par le candidat</h2>"
                + "<p>Le candidat <strong>" + candName + "</strong> a retiré sa candidature pour le poste <strong>" + jobTitle + "</strong>.</p>"
                + "<p style=\"color:#64748b;font-size:13px;\">Tout entretien éventuellement planifié pour cette candidature a été automatiquement annulé.</p>"
                + "</div>";
            String plain = candName + " a retiré sa candidature pour le poste " + jobTitle + ".";
            emailService.sendNotificationEmailBestEffort(toEmail, subject, html, plain);
        } catch (Exception ignored) {}
    }

    private void notifyCandidateDecisionEmail(Candidature c, boolean accepted) {
        try {
            if (c.getCandidat() == null || c.getCandidat().getUtilisateur() == null) return;
            String toEmail = c.getCandidat().getUtilisateur().getEmail();
            String candName = HtmlUtils.htmlEscape(c.getCandidat().getUtilisateur().getNom());
            String rawJobTitle = c.getOffre() != null ? c.getOffre().getTitre() : "Poste";
            String jobTitle = HtmlUtils.htmlEscape(rawJobTitle);
            String companyName = HtmlUtils.htmlEscape((c.getOffre() != null && c.getOffre().getEntreprise() != null)
                ? c.getOffre().getEntreprise().getNomEntreprise()
                : "Entreprise");

            String subject = accepted
                ? "TalentFlow — Félicitations ! Votre candidature a été acceptée (" + rawJobTitle + ")"
                : "TalentFlow — Réponse à votre candidature (" + rawJobTitle + ")";

            String noteBlock = (c.getNoteRecruteur() != null && !c.getNoteRecruteur().isBlank())
                ? "<p style=\"background:#f8fafc;padding:12px;border-radius:8px;border:1px solid #e2e8f0;font-size:13px;\"><strong>Message du recruteur :</strong> " + HtmlUtils.htmlEscape(c.getNoteRecruteur()) + "</p>"
                : "";

            String html = "<div style=\"font-family:Arial,sans-serif;max-width:540px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
                + "<h2 style=\"color:" + (accepted ? "#059669" : "#334155") + ";margin-top:0;\">"
                + (accepted ? "Félicitations ! Candidature acceptée" : "Mise à jour de votre candidature")
                + "</h2>"
                + "<p>Bonjour <strong>" + candName + "</strong>,</p>"
                + "<p>" + (accepted
                    ? "Nous avons le plaisir de vous informer que l'entreprise <strong>" + companyName + "</strong> a <strong>accepté</strong> votre candidature pour le poste <strong>" + jobTitle + "</strong>."
                    : "L'entreprise <strong>" + companyName + "</strong> a examiné votre candidature pour le poste <strong>" + jobTitle + "</strong> et a décidé de ne pas donner suite pour le moment.")
                + "</p>"
                + noteBlock
                + "<p style=\"color:#64748b;font-size:12px;margin-top:18px;\">Connectez-vous à votre espace candidat TalentFlow pour suivre l'ensemble de vos candidatures.</p>"
                + "</div>";

            String plain = accepted
                ? "Bonjour " + candName + ", félicitations ! " + companyName + " a accepté votre candidature pour le poste " + jobTitle + "."
                : "Bonjour " + candName + ", " + companyName + " n'a pas retenu votre candidature pour le poste " + jobTitle + ".";

            emailService.sendNotificationEmailBestEffort(toEmail, subject, html, plain);
        } catch (Exception ignored) {}
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdrawOrDeleteCandidature(@PathVariable Long id) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidature c = candidatureRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        // Only ADMIN can hard-delete applications; candidates must withdraw (RETIREE) to preserve history and prevent re-applying after refusal
        if (u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(
                HttpStatus.FORBIDDEN,
                "La suppression définitive est réservée à l'administrateur. Utilisez l'action « Retirer » pour annuler une candidature en cours."
            );
        }
        candidatureRepository.delete(c);
    }

    private int computeMatchingScore(String candSkills, String offerSkills) {
        if (offerSkills == null || offerSkills.isBlank()) return 0;
        if (candSkills == null || candSkills.isBlank()) return 0;

        Set<String> cSet = Arrays.stream(candSkills.toLowerCase().split("[,;]"))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toSet());
        if (cSet.isEmpty()) return 0;

        String[] reqArr = offerSkills.toLowerCase().split("[,;]");
        int matched = 0;
        int total = 0;
        for (String r : reqArr) {
            String trimmed = r.trim();
            if (trimmed.isEmpty()) continue;
            total++;
            if (cSet.stream().anyMatch(cs -> cs.contains(trimmed) || trimmed.contains(cs))) {
                matched++;
            }
        }
        if (total == 0) return 0;
        return Math.max(0, Math.min(100, Math.round((matched * 100f) / total)));
    }
}
