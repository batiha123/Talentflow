package com.team.backend.controller;

import com.team.backend.dto.CandidatureDTO;
import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.OffreDTO;
import com.team.backend.dto.UtilisateurDTO;
import com.team.backend.entity.*;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.*;
import com.team.backend.security.SecurityUtils;
import com.team.backend.service.EmailVerificationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final UtilisateurRepository utilisateurRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final OffreRepository offreRepository;
    private final CandidatureRepository candidatureRepository;
    private final EntretienRepository entretienRepository;
    private final EmailVerificationService emailService;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;
    private final JdbcTemplate jdbcTemplate;

    public AdminController(
        UtilisateurRepository utilisateurRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        OffreRepository offreRepository,
        CandidatureRepository candidatureRepository,
        EntretienRepository entretienRepository,
        EmailVerificationService emailService,
        SecurityUtils securityUtils,
        DtoMapper mapper,
        JdbcTemplate jdbcTemplate
    ) {
        this.utilisateurRepository = utilisateurRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.offreRepository = offreRepository;
        this.candidatureRepository = candidatureRepository;
        this.entretienRepository = entretienRepository;
        this.emailService = emailService;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/users")
    @Transactional(readOnly = true)
    public Page<UtilisateurDTO> searchUsers(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) RoleUtilisateur role,
        @RequestParam(required = false) Boolean actif,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size)));
        return utilisateurRepository.searchUsers(search, role, actif, pageable)
            .map(u -> {
                Long cId = candidatRepository.findByUtilisateurId(u.getId()).map(Candidat::getId).orElse(null);
                Long eId = entrepriseRepository.findByUtilisateurId(u.getId()).map(Entreprise::getId).orElse(null);
                return mapper.toUtilisateurDTO(u, cId, eId);
            });
    }

    @PatchMapping("/users/{id}/status")
    @Transactional
    public UtilisateurDTO toggleUserActiveStatus(@PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        Utilisateur currentAdmin = securityUtils.getCurrentUtilisateur();
        Utilisateur u = utilisateurRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Utilisateur introuvable."));
        Boolean actif = body.get("actif");
        if (actif == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le champ 'actif' est obligatoire.");
        }
        if (currentAdmin.getId().equals(u.getId()) && !actif) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Vous ne pouvez pas désactiver votre propre compte administrateur.");
        }
        u.setActif(actif);
        u = utilisateurRepository.save(u);
        if (!actif) {
            cancelPendingInterviewsForDeactivatedUser(u);
        }
        if (u.getRole() == RoleUtilisateur.CANDIDAT && candidatRepository.findByUtilisateurId(u.getId()).isEmpty()) {
            candidatRepository.save(new Candidat(u, "", "", ""));
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE && entrepriseRepository.findByUtilisateurId(u.getId()).isEmpty()) {
            entrepriseRepository.save(new Entreprise(u, u.getNom(), "", "", ""));
        }
        Long cId = candidatRepository.findByUtilisateurId(u.getId()).map(Candidat::getId).orElse(null);
        Long eId = entrepriseRepository.findByUtilisateurId(u.getId()).map(Entreprise::getId).orElse(null);
        return mapper.toUtilisateurDTO(u, cId, eId);
    }

    @PutMapping("/users/{id}")
    @Transactional
    public UtilisateurDTO updateAnyUserProfile(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Utilisateur currentAdmin = securityUtils.getCurrentUtilisateur();
        Utilisateur u = utilisateurRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Utilisateur introuvable."));

        if (body.get("nom") != null && !String.valueOf(body.get("nom")).isBlank()) {
            u.setNom(String.valueOf(body.get("nom")).trim());
        }
        if (body.get("email") != null && !String.valueOf(body.get("email")).isBlank()) {
            String newEmail = String.valueOf(body.get("email")).trim().toLowerCase();
            if (!EMAIL_PATTERN.matcher(newEmail).matches()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Format d'adresse e-mail invalide.");
            }
            Optional<Utilisateur> existing = utilisateurRepository.findByEmail(newEmail);
            if (existing.isPresent() && !existing.get().getId().equals(u.getId())) {
                throw new ApiException(HttpStatus.CONFLICT, "Cette adresse e-mail est déjà utilisée par un autre compte.");
            }
            u.setEmail(newEmail);
        }
        if (body.get("telephone") != null) {
            u.setTelephone(String.valueOf(body.get("telephone")).trim());
        }
        if (body.get("role") != null) {
            RoleUtilisateur newRole;
            try {
                newRole = RoleUtilisateur.valueOf(String.valueOf(body.get("role")).trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Rôle utilisateur invalide.");
            }
            if (currentAdmin.getId().equals(u.getId()) && newRole != RoleUtilisateur.ADMIN) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Vous ne pouvez pas retirer vos propres droits administrateur.");
            }
            u.setRole(newRole);
        }
        if (body.get("actif") != null) {
            boolean newActif = Boolean.parseBoolean(String.valueOf(body.get("actif")));
            if (currentAdmin.getId().equals(u.getId()) && !newActif) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Vous ne pouvez pas désactiver votre propre compte administrateur.");
            }
            u.setActif(newActif);
        }

        u = utilisateurRepository.save(u);
        if (!u.isActif()) {
            cancelPendingInterviewsForDeactivatedUser(u);
        }
        if (u.getRole() == RoleUtilisateur.CANDIDAT && candidatRepository.findByUtilisateurId(u.getId()).isEmpty()) {
            candidatRepository.save(new Candidat(u, "", "", ""));
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE && entrepriseRepository.findByUtilisateurId(u.getId()).isEmpty()) {
            entrepriseRepository.save(new Entreprise(u, u.getNom(), "", "", ""));
        }
        Long cId = candidatRepository.findByUtilisateurId(u.getId()).map(Candidat::getId).orElse(null);
        Long eId = entrepriseRepository.findByUtilisateurId(u.getId()).map(Entreprise::getId).orElse(null);
        return mapper.toUtilisateurDTO(u, cId, eId);
    }

    @GetMapping("/offres")
    @Transactional(readOnly = true)
    public List<OffreDTO> getAllOffresForModeration() {
        return offreRepository.findAll().stream()
            .map(o -> mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE)))
            .toList();
    }

    @GetMapping("/offres/{id}/candidatures")
    @Transactional(readOnly = true)
    public List<CandidatureDTO> getCandidaturesForOffre(@PathVariable Long id) {
        return candidatureRepository.findByOffreIdOrderByDateCandidatureDesc(id).stream()
            .map(mapper::toCandidatureDTO)
            .toList();
    }

    @PatchMapping("/offres/{id}/statut")
    @Transactional
    public OffreDTO moderateOffreStatut(@PathVariable Long id, @RequestBody Map<String, String> body) {
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
        String statutStr = body.get("statut");
        if (statutStr == null || statutStr.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le champ 'statut' est obligatoire.");
        }
        try {
            o.setStatut(StatutOffre.valueOf(statutStr.trim().toUpperCase()));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Statut d'offre invalide.");
        }
        o = offreRepository.save(o);
        if (o.getStatut() == StatutOffre.SUSPENDUE || o.getStatut() == StatutOffre.FERMEE) {
            cancelPendingInterviewsForOffer(o);
        }
        return mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE));
    }

    private void cancelPendingInterviewsForDeactivatedUser(Utilisateur u) {
        if (u.getRole() == RoleUtilisateur.CANDIDAT) {
            candidatRepository.findByUtilisateurId(u.getId()).ifPresent(c -> {
                List<Entretien> list = entretienRepository.findByCandidatureCandidatIdOrderByDateEntretienAsc(c.getId());
                for (Entretien ent : list) {
                    if (ent.getStatut() == StatutEntretien.PLANIFIE) {
                        ent.setStatut(StatutEntretien.ANNULE);
                        entretienRepository.save(ent);
                        sendModerationCancelEmailToRecruiter(ent);
                    }
                }
            });
        } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
            entrepriseRepository.findByUtilisateurId(u.getId()).ifPresent(e -> {
                List<Entretien> list = entretienRepository.findByCandidatureOffreEntrepriseIdOrderByDateEntretienAsc(e.getId());
                for (Entretien ent : list) {
                    if (ent.getStatut() == StatutEntretien.PLANIFIE) {
                        ent.setStatut(StatutEntretien.ANNULE);
                        entretienRepository.save(ent);
                        sendModerationCancelEmailToCandidate(ent, "le compte de l'entreprise a été suspendu par la modération");
                    }
                }
            });
        }
    }

    private void cancelPendingInterviewsForOffer(Offre o) {
        List<Candidature> apps = candidatureRepository.findByOffreIdOrderByDateCandidatureDesc(o.getId());
        for (Candidature app : apps) {
            List<Entretien> list = entretienRepository.findByCandidatureIdOrderByDateEntretienAsc(app.getId());
            for (Entretien ent : list) {
                if (ent.getStatut() == StatutEntretien.PLANIFIE) {
                    ent.setStatut(StatutEntretien.ANNULE);
                    entretienRepository.save(ent);
                    sendModerationCancelEmailToCandidate(
                        ent,
                        o.getStatut() == StatutOffre.SUSPENDUE
                            ? "l'offre d'emploi a été suspendue par la modération"
                            : "l'offre d'emploi a été clôturée"
                    );
                }
            }
        }
    }

    private void sendModerationCancelEmailToCandidate(Entretien ent, String reason) {
        try {
            Candidature app = ent.getCandidature();
            if (app == null || app.getCandidat() == null || app.getCandidat().getUtilisateur() == null) return;
            String toEmail = app.getCandidat().getUtilisateur().getEmail();
            String candName = HtmlUtils.htmlEscape(app.getCandidat().getUtilisateur().getNom());
            String rawJob = app.getOffre() != null ? app.getOffre().getTitre() : "Poste";
            String jobTitle = HtmlUtils.htmlEscape(rawJob);
            String subject = "TalentFlow — Entretien annulé (" + rawJob + ")";
            String html = "<div style=\"font-family:Arial,sans-serif;max-width:540px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
                + "<h2 style=\"color:#b91c1c;margin-top:0;\">Entretien annulé</h2>"
                + "<p>Bonjour <strong>" + candName + "</strong>,</p>"
                + "<p>Votre entretien prévu pour le poste <strong>" + jobTitle + "</strong> a été automatiquement annulé car " + HtmlUtils.htmlEscape(reason) + ".</p>"
                + "<p style=\"color:#64748b;font-size:12px;\">Votre historique de candidature reste conservé dans votre espace TalentFlow.</p>"
                + "</div>";
            emailService.sendNotificationEmailBestEffort(toEmail, subject, html, "Votre entretien pour " + rawJob + " a été annulé car " + reason + ".");
        } catch (Exception ignored) {}
    }

    private void sendModerationCancelEmailToRecruiter(Entretien ent) {
        try {
            Candidature app = ent.getCandidature();
            if (app == null || app.getOffre() == null || app.getOffre().getEntreprise() == null || app.getOffre().getEntreprise().getUtilisateur() == null) return;
            String toEmail = app.getOffre().getEntreprise().getUtilisateur().getEmail();
            String candName = HtmlUtils.htmlEscape(app.getCandidat() != null && app.getCandidat().getUtilisateur() != null ? app.getCandidat().getUtilisateur().getNom() : "Un candidat");
            String rawJob = app.getOffre().getTitre();
            String jobTitle = HtmlUtils.htmlEscape(rawJob);
            String subject = "TalentFlow — Entretien annulé (" + rawJob + ")";
            String html = "<div style=\"font-family:Arial,sans-serif;max-width:540px;margin:0 auto;padding:24px;border:1px solid #e2e8f0;border-radius:12px;\">"
                + "<h2 style=\"color:#b91c1c;margin-top:0;\">Entretien annulé par la modération</h2>"
                + "<p>L'entretien prévu avec <strong>" + candName + "</strong> pour le poste <strong>" + jobTitle + "</strong> a été automatiquement annulé car le compte du candidat a été désactivé par un administrateur.</p>"
                + "</div>";
            emailService.sendNotificationEmailBestEffort(toEmail, subject, html, "L'entretien pour " + rawJob + " a été annulé suite à la désactivation du compte candidat.");
        } catch (Exception ignored) {}
    }

    @DeleteMapping("/offres/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteInappropriateOffre(@PathVariable Long id) {
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
        if (candidatureRepository.countByOffreId(o.getId()) > 0) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Impossible de supprimer cette offre car elle possède des candidatures. Suspendez ou clôturez l'offre à la place."
            );
        }
        jdbcTemplate.update("DELETE FROM favoris WHERE offre_id = ?", o.getId());
        jdbcTemplate.update("UPDATE tests_techniques SET offre_id = NULL WHERE offre_id = ?", o.getId());
        offreRepository.delete(o);
    }

    @PatchMapping("/reports/{id}/status")
    @Transactional
    public Map<String, Object> updateReportStatus(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String status = body.getOrDefault("status", "REVIEWED");
        jdbcTemplate.update("UPDATE job_offer_reports SET status = ? WHERE id = ?", status, id);
        return Map.of("id", id, "status", status);
    }

    @PatchMapping("/notifications/{id}/read")
    @Transactional
    public Map<String, Object> markNotificationRead(@PathVariable Long id) {
        jdbcTemplate.update("UPDATE notifications SET is_read = TRUE WHERE id = ?", id);
        return Map.of("id", id, "is_read", true);
    }
}
