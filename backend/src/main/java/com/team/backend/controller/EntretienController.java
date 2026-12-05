package com.team.backend.controller;

import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.EntretienDTO;
import com.team.backend.entity.*;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.CandidatureRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.EntretienRepository;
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
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/entretiens")
public class EntretienController {

    private final EntretienRepository entretienRepository;
    private final CandidatureRepository candidatureRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final PassageTestRepository passageTestRepository;
    private final TestTechniqueRepository testTechniqueRepository;
    private final EmailVerificationService emailService;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public EntretienController(
        EntretienRepository entretienRepository,
        CandidatureRepository candidatureRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        PassageTestRepository passageTestRepository,
        TestTechniqueRepository testTechniqueRepository,
        EmailVerificationService emailService,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.entretienRepository = entretienRepository;
        this.candidatureRepository = candidatureRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.passageTestRepository = passageTestRepository;
        this.testTechniqueRepository = testTechniqueRepository;
        this.emailService = emailService;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public List<EntretienDTO> getMyEntretiens() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            Candidat c = candidatRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Profil candidat introuvable."));
            return entretienRepository.findByCandidatureCandidatIdOrderByDateEntretienAsc(c.getId()).stream()
                .map(mapper::toEntretienDTO)
                .toList();
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Profil entreprise introuvable."));
            return entretienRepository.findByCandidatureOffreEntrepriseIdOrderByDateEntretienAsc(e.getId()).stream()
                .map(mapper::toEntretienDTO)
                .toList();
        } else {
            return entretienRepository.findAll().stream()
                .map(mapper::toEntretienDTO)
                .toList();
        }
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public EntretienDTO scheduleEntretien(@Valid @RequestBody EntretienDTO.CreateRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Candidature candApp = candidatureRepository.findById(req.candidatureId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Candidature introuvable."));

        if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil entreprise introuvable."));
            if (!candApp.getOffre().getEntreprise().getId().equals(e.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Vous ne pouvez planifier un entretien que pour vos propres offres.");
            }
        } else if (u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seule une entreprise peut planifier un entretien.");
        }

        // Reject past dates or dates more than 1 year in the future
        if (req.dateEntretien() == null || !req.dateEntretien().isAfter(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "La date et l'heure de l'entretien doivent être dans le futur."
            );
        }
        if (req.dateEntretien().isAfter(LocalDateTime.now().plusYears(1))) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "La date de l'entretien ne peut pas dépasser 1 an."
            );
        }
        if (req.commentaire() != null && req.commentaire().trim().length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le commentaire ne peut pas dépasser 1000 caractères.");
        }
        if (candApp.getCandidat() != null && candApp.getCandidat().getUtilisateur() != null && !candApp.getCandidat().getUtilisateur().isActif()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de planifier un entretien : le compte de ce candidat a été désactivé."
            );
        }

        // Cannot schedule interview for finalized or withdrawn applications
        StatutCandidature candStatut = candApp.getStatut();
        if (candStatut == StatutCandidature.REFUSEE ||
            candStatut == StatutCandidature.ACCEPTEE ||
            candStatut == StatutCandidature.RETIREE) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de planifier un entretien pour une candidature déjà " + candStatut.name().toLowerCase() + "."
            );
        }

        // Offer must still be active and not expired
        Offre offre = candApp.getOffre();
        if (offre.getStatut() != StatutOffre.ACTIVE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de planifier un entretien pour une offre clôturée ou suspendue.");
        }
        if (offre.getDateExpiration() != null && offre.getDateExpiration().isBefore(LocalDate.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible de planifier un entretien pour une offre expirée.");
        }

        // Strict pipeline: if the offer requires a published technical test, candidate must take it first
        boolean hasRequiredTest = (offre.getTestTechnique() != null && offre.getTestTechnique().isPublie())
            || !testTechniqueRepository.findByOffreIdAndPublieTrueOrderByDateCreationDesc(offre.getId()).isEmpty();
        if (hasRequiredTest && passageTestRepository.findByCandidatureIdOrderByDatePassageDesc(candApp.getId()).isEmpty()) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de planifier un entretien : le candidat n'a pas encore passé le test technique QCM requis pour cette offre."
            );
        }

        // Strictly 1 active or completed interview allowed per candidature (cancelled interviews may be rescheduled)
        boolean alreadyHasInterview = entretienRepository.findByCandidatureIdOrderByDateEntretienAsc(candApp.getId())
            .stream()
            .anyMatch(e -> e.getStatut() != StatutEntretien.ANNULE);
        if (alreadyHasInterview) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Un entretien a déjà été créé pour cette candidature (1 seul entretien autorisé par candidature)."
            );
        }

        String resolvedType = req.typeEntretien() != null && !req.typeEntretien().isBlank() ? req.typeEntretien().trim() : "Visioconférence";
        validateInterviewLinkForType(resolvedType, req.lienOuLieu());
        checkInterviewTimeOverlap(
            candApp.getOffre().getEntreprise().getId(),
            candApp.getCandidat().getId(),
            req.dateEntretien(),
            null
        );

        // Automatically move application status to ENTRETIEN if currently waiting/reviewing
        if (candApp.getStatut() == StatutCandidature.EN_ATTENTE || candApp.getStatut() == StatutCandidature.EN_COURS_EXAMEN) {
            candApp.setStatut(StatutCandidature.ENTRETIEN);
            candidatureRepository.save(candApp);
        }

        Entretien entretien = new Entretien();
        entretien.setCandidature(candApp);
        entretien.setDateEntretien(req.dateEntretien());
        entretien.setTypeEntretien(resolvedType);
        entretien.setLienOuLieu(req.lienOuLieu().trim());
        entretien.setStatut(StatutEntretien.PLANIFIE);
        entretien.setCommentaire(req.commentaire() != null ? req.commentaire().trim() : null);

        entretien = entretienRepository.save(entretien);
        notifyCandidateInterviewEmail(entretien, false);
        return mapper.toEntretienDTO(entretien);
    }

    @PatchMapping("/{id}")
    @Transactional
    public EntretienDTO updateEntretien(@PathVariable Long id, @RequestBody EntretienDTO.UpdateRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Entretien entretien = entretienRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Entretien introuvable."));

        if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Profil entreprise introuvable."));
            if (!entretien.getCandidature().getOffre().getEntreprise().getId().equals(e.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Accès refusé.");
            }
        } else if (u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seule l'entreprise peut modifier l'entretien.");
        }

        // Lock finalized or cancelled interviews
        if (entretien.getStatut() == StatutEntretien.TERMINE || entretien.getStatut() == StatutEntretien.ANNULE) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de modifier un entretien déjà " + (entretien.getStatut() == StatutEntretien.TERMINE ? "terminé" : "annulé") + "."
            );
        }

        if (req.dateEntretien() != null) {
            if (!req.dateEntretien().isAfter(LocalDateTime.now())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La nouvelle date de l'entretien doit être dans le futur.");
            }
            if (req.dateEntretien().isAfter(LocalDateTime.now().plusYears(1))) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "La nouvelle date de l'entretien ne peut pas dépasser 1 an.");
            }
            checkInterviewTimeOverlap(
                entretien.getCandidature().getOffre().getEntreprise().getId(),
                entretien.getCandidature().getCandidat().getId(),
                req.dateEntretien(),
                entretien.getId()
            );
            entretien.setDateEntretien(req.dateEntretien());
        }
        String effectiveType = (req.typeEntretien() != null && !req.typeEntretien().isBlank())
            ? req.typeEntretien().trim()
            : entretien.getTypeEntretien();
        if (req.typeEntretien() != null && !req.typeEntretien().isBlank()) {
            entretien.setTypeEntretien(effectiveType);
        }
        if (req.lienOuLieu() != null) {
            validateInterviewLinkForType(effectiveType, req.lienOuLieu());
            entretien.setLienOuLieu(req.lienOuLieu().trim());
        }
        if (req.statut() != null) {
            entretien.setStatut(req.statut());
        }
        if (req.commentaire() != null) {
            entretien.setCommentaire(req.commentaire().trim());
        }

        entretien = entretienRepository.save(entretien);
        if (req.statut() == StatutEntretien.ANNULE) {
            notifyCandidateInterviewEmail(entretien, true);
        } else if (req.dateEntretien() != null || req.lienOuLieu() != null) {
            notifyCandidateInterviewEmail(entretien, false);
        }
        return mapper.toEntretienDTO(entretien);
    }

    private static void validateInterviewLinkForType(String typeEntretien, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le lien de visioconférence, l'adresse ou le numéro de téléphone est obligatoire.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le lien ou lieu de l'entretien ne peut pas dépasser 500 caractères.");
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Lien de réunion non autorisé (protocole dangereux).");
        }
        String typeLower = typeEntretien != null ? typeEntretien.toLowerCase(Locale.ROOT) : "";
        boolean isVideo = typeLower.contains("visio") || typeLower.contains("vidéo") || typeLower.contains("video");
        if (isVideo && !(lower.startsWith("http://") || lower.startsWith("https://"))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Un entretien en visioconférence nécessite un lien valide commençant par https:// ou http://.");
        }
    }

    private void checkInterviewTimeOverlap(Long entrepriseId, Long candidatId, LocalDateTime targetTime, Long excludeInterviewId) {
        LocalDateTime windowStart = targetTime.minusMinutes(29);
        LocalDateTime windowEnd = targetTime.plusMinutes(29);

        boolean companyConflict = entretienRepository.findByCandidatureOffreEntrepriseIdOrderByDateEntretienAsc(entrepriseId).stream()
            .filter(e -> e.getStatut() == StatutEntretien.PLANIFIE)
            .filter(e -> excludeInterviewId == null || !e.getId().equals(excludeInterviewId))
            .anyMatch(e -> !e.getDateEntretien().isBefore(windowStart) && !e.getDateEntretien().isAfter(windowEnd));
        if (companyConflict) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Créneau indisponible : votre entreprise a déjà un entretien planifié dans un intervalle de 30 minutes autour de cet horaire."
            );
        }

        boolean candidateConflict = entretienRepository.findByCandidatureCandidatIdOrderByDateEntretienAsc(candidatId).stream()
            .filter(e -> e.getStatut() == StatutEntretien.PLANIFIE)
            .filter(e -> excludeInterviewId == null || !e.getId().equals(excludeInterviewId))
            .anyMatch(e -> !e.getDateEntretien().isBefore(windowStart) && !e.getDateEntretien().isAfter(windowEnd));
        if (candidateConflict) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Créneau indisponible : ce candidat a déjà un autre entretien planifié dans un intervalle de 30 minutes autour de cet horaire."
            );
        }
    }

    private void notifyCandidateInterviewEmail(Entretien ent, boolean cancelled) {
        try {
            Candidature app = ent.getCandidature();
            if (app == null || app.getCandidat() == null || app.getCandidat().getUtilisateur() == null) return;
            String toEmail = app.getCandidat().getUtilisateur().getEmail();
            String candName = HtmlUtils.htmlEscape(app.getCandidat().getUtilisateur().getNom());
            String jobTitle = HtmlUtils.htmlEscape(app.getOffre() != null ? app.getOffre().getTitre() : "Poste");
            String companyName = HtmlUtils.htmlEscape((app.getOffre() != null && app.getOffre().getEntreprise() != null)
                ? app.getOffre().getEntreprise().getNomEntreprise()
                : "Entreprise");
            String dateStr = ent.getDateEntretien()
                .format(DateTimeFormatter.ofPattern("EEEE dd MMMM yyyy 'à' HH:mm", Locale.FRENCH));

            String subject = cancelled
                ? "TalentFlow — Entretien annulé (" + (app.getOffre() != null ? app.getOffre().getTitre() : "Poste") + ")"
                : "TalentFlow — Invitation à un entretien (" + (app.getOffre() != null ? app.getOffre().getTitre() : "Poste") + ")";

            String linkBlock = "";
            if (!cancelled && ent.getLienOuLieu() != null && !ent.getLienOuLieu().isBlank()) {
                String val = ent.getLienOuLieu().trim();
                String safeVal = HtmlUtils.htmlEscape(val);
                linkBlock = val.startsWith("http://") || val.startsWith("https://")
                    ? "<p style=\"margin:14px 0;\"><a href=\"" + safeVal + "\" style=\"background:#1967d2;color:#fff;padding:10px 18px;border-radius:8px;text-decoration:none;font-weight:700;display:inline-block;\">Rejoindre la visioconférence</a><br/><span style=\"font-size:12px;color:#64748b;\">" + safeVal + "</span></p>"
                    : "<p style=\"margin:10px 0;\"><strong>Lieu / Contact :</strong> " + safeVal + "</p>";
            }
            String noteBlock = (ent.getCommentaire() != null && !ent.getCommentaire().isBlank())
                ? "<p style=\"background:#f8fafc;padding:12px;border-radius:8px;border:1px solid #e2e8f0;font-size:13px;\"><strong>Instructions :</strong> " + HtmlUtils.htmlEscape(ent.getCommentaire()) + "</p>"
                : "";

            String html = "<div style=\"font-family:Arial,sans-serif;max-width:540px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
                + "<h2 style=\"color:" + (cancelled ? "#dc2626" : "#1967d2") + ";margin-top:0;\">"
                + (cancelled ? "Entretien annulé" : "Invitation à un entretien")
                + "</h2>"
                + "<p>Bonjour <strong>" + candName + "</strong>,</p>"
                + "<p>" + (cancelled
                    ? "L'entreprise <strong>" + companyName + "</strong> a annulé votre entretien pour le poste <strong>" + jobTitle + "</strong> prévu le <strong>" + dateStr + "</strong>."
                    : "L'entreprise <strong>" + companyName + "</strong> vous invite à un entretien pour le poste <strong>" + jobTitle + "</strong>.")
                + "</p>"
                + (!cancelled
                    ? "<p><strong>Date :</strong> " + dateStr + "<br/><strong>Modalité :</strong> " + (ent.getTypeEntretien() != null ? ent.getTypeEntretien() : "Visioconférence") + "</p>"
                    : "")
                + linkBlock
                + noteBlock
                + "<p style=\"color:#64748b;font-size:12px;margin-top:18px;\">Connectez-vous à votre espace candidat TalentFlow pour consulter tous les détails.</p>"
                + "</div>";

            String plain = cancelled
                ? "Bonjour " + candName + ", votre entretien avec " + companyName + " pour " + jobTitle + " prévu le " + dateStr + " a été annulé."
                : "Bonjour " + candName + ", " + companyName + " vous invite à un entretien pour " + jobTitle + " le " + dateStr + " (" + ent.getTypeEntretien() + "). " + (ent.getLienOuLieu() != null ? "Lien/Lieu : " + ent.getLienOuLieu() : "");

            emailService.sendNotificationEmailBestEffort(toEmail, subject, html, plain);
        } catch (Exception ignored) {}
    }
}
