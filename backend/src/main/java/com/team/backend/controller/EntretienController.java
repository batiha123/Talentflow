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
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/entretiens")
public class EntretienController {

    private final EntretienRepository entretienRepository;
    private final CandidatureRepository candidatureRepository;
    private final CandidatRepository candidatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final PassageTestRepository passageTestRepository;
    private final TestTechniqueRepository testTechniqueRepository;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public EntretienController(
        EntretienRepository entretienRepository,
        CandidatureRepository candidatureRepository,
        CandidatRepository candidatRepository,
        EntrepriseRepository entrepriseRepository,
        PassageTestRepository passageTestRepository,
        TestTechniqueRepository testTechniqueRepository,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.entretienRepository = entretienRepository;
        this.candidatureRepository = candidatureRepository;
        this.candidatRepository = candidatRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.passageTestRepository = passageTestRepository;
        this.testTechniqueRepository = testTechniqueRepository;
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

        // Reject past dates
        if (req.dateEntretien() == null || !req.dateEntretien().isAfter(LocalDateTime.now())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "La date et l'heure de l'entretien doivent être dans le futur."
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

        // Prevent duplicate active (PLANIFIE) interview for the same candidature
        boolean alreadyPlanned = entretienRepository.findByCandidatureIdOrderByDateEntretienAsc(candApp.getId())
            .stream()
            .anyMatch(existing -> existing.getStatut() == StatutEntretien.PLANIFIE);
        if (alreadyPlanned) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Un entretien est déjà planifié pour cette candidature. Modifiez ou annulez l'entretien existant avant d'en créer un autre."
            );
        }

        // Automatically move application status to ENTRETIEN if currently waiting/reviewing
        if (candApp.getStatut() == StatutCandidature.EN_ATTENTE || candApp.getStatut() == StatutCandidature.EN_COURS_EXAMEN) {
            candApp.setStatut(StatutCandidature.ENTRETIEN);
            candidatureRepository.save(candApp);
        }

        Entretien entretien = new Entretien();
        entretien.setCandidature(candApp);
        entretien.setDateEntretien(req.dateEntretien());
        entretien.setTypeEntretien(req.typeEntretien() != null && !req.typeEntretien().isBlank() ? req.typeEntretien().trim() : "Visioconférence");
        entretien.setLienOuLieu(req.lienOuLieu() != null && !req.lienOuLieu().isBlank() ? req.lienOuLieu().trim() : null);
        entretien.setStatut(StatutEntretien.PLANIFIE);
        entretien.setCommentaire(req.commentaire() != null ? req.commentaire().trim() : null);

        entretien = entretienRepository.save(entretien);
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
            entretien.setDateEntretien(req.dateEntretien());
        }
        if (req.typeEntretien() != null && !req.typeEntretien().isBlank()) {
            entretien.setTypeEntretien(req.typeEntretien().trim());
        }
        if (req.lienOuLieu() != null) {
            entretien.setLienOuLieu(req.lienOuLieu().trim());
        }
        if (req.statut() != null) {
            entretien.setStatut(req.statut());
        }
        if (req.commentaire() != null) {
            entretien.setCommentaire(req.commentaire().trim());
        }

        entretien = entretienRepository.save(entretien);
        return mapper.toEntretienDTO(entretien);
    }
}
