package com.team.backend.controller;

import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.OffreDTO;
import com.team.backend.entity.Candidat;
import com.team.backend.entity.Entreprise;
import com.team.backend.entity.Offre;
import com.team.backend.entity.RoleUtilisateur;
import com.team.backend.entity.StatutCandidature;
import com.team.backend.entity.StatutOffre;
import com.team.backend.entity.TestTechnique;
import com.team.backend.entity.Utilisateur;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.CandidatRepository;
import com.team.backend.repository.CandidatureRepository;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.FavoriRepository;
import com.team.backend.repository.OffreRepository;
import com.team.backend.repository.PassageTestRepository;
import com.team.backend.repository.TestTechniqueRepository;
import com.team.backend.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/offres")
public class OffreController {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
        "datePublication", "salaire", "salaireMax", "titre", "localisation", "id"
    );

    private final OffreRepository offreRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final CandidatRepository candidatRepository;
    private final CandidatureRepository candidatureRepository;
    private final FavoriRepository favoriRepository;
    private final PassageTestRepository passageTestRepository;
    private final TestTechniqueRepository testTechniqueRepository;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public OffreController(
        OffreRepository offreRepository,
        EntrepriseRepository entrepriseRepository,
        CandidatRepository candidatRepository,
        CandidatureRepository candidatureRepository,
        FavoriRepository favoriRepository,
        PassageTestRepository passageTestRepository,
        TestTechniqueRepository testTechniqueRepository,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.offreRepository = offreRepository;
        this.entrepriseRepository = entrepriseRepository;
        this.candidatRepository = candidatRepository;
        this.candidatureRepository = candidatureRepository;
        this.favoriRepository = favoriRepository;
        this.passageTestRepository = passageTestRepository;
        this.testTechniqueRepository = testTechniqueRepository;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Page<OffreDTO> searchOffres(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String localisation,
        @RequestParam(required = false) String typeContrat,
        @RequestParam(required = false) String categorie,
        @RequestParam(required = false) BigDecimal salaireMin,
        @RequestParam(required = false, defaultValue = "ACTIVE") StatutOffre statut,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size,
        @RequestParam(defaultValue = "datePublication") String sortBy,
        @RequestParam(defaultValue = "desc") String sortDir
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        String safeSortBy = ALLOWED_SORT_FIELDS.contains(sortBy) ? sortBy : "datePublication";
        Sort sort = sortDir.equalsIgnoreCase("asc")
            ? Sort.by(safeSortBy).ascending()
            : Sort.by(safeSortBy).descending();
        Pageable pageable = PageRequest.of(safePage, safeSize, sort);

        return offreRepository.searchOffres(statut, keyword, localisation, typeContrat, categorie, salaireMin, pageable)
            .map(o -> mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE)));
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public OffreDTO getOffreById(@PathVariable Long id) {
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre d'emploi introuvable."));

        if (o.getStatut() != StatutOffre.ACTIVE) {
            boolean allowed = false;
            try {
                Utilisateur u = securityUtils.getCurrentUtilisateur();
                if (u.getRole() == RoleUtilisateur.ADMIN) {
                    allowed = true;
                } else if (u.getRole() == RoleUtilisateur.ENTREPRISE) {
                    Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId()).orElse(null);
                    if (e != null && o.getEntreprise() != null && o.getEntreprise().getId().equals(e.getId())) {
                        allowed = true;
                    }
                } else if (u.getRole() == RoleUtilisateur.CANDIDAT) {
                    Candidat c = candidatRepository.findByUtilisateurId(u.getId()).orElse(null);
                    if (c != null && candidatureRepository.existsByCandidatIdAndOffreId(c.getId(), o.getId())) {
                        allowed = true;
                    }
                }
            } catch (Exception ignored) {
                // Unauthenticated user cannot view non-ACTIVE offers
            }
            if (!allowed) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Offre d'emploi introuvable ou non disponible.");
            }
        }
        return mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE));
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public List<OffreDTO> getMyCompanyOffres() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès réservé aux entreprises."));
        return offreRepository.findByEntrepriseIdOrderByDatePublicationDesc(e.getId()).stream()
            .map(o -> mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE)))
            .toList();
    }

    @PostMapping
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public OffreDTO createOffre(@Valid @RequestBody OffreDTO.SaveRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.ENTREPRISE && u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seule une entreprise peut publier une offre.");
        }
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Veuillez d'abord configurer votre profil entreprise."));

        validateOfferBusinessRules(req, e, null);

        Offre o = new Offre();
        o.setEntreprise(e);
        applyRequestToEntity(req, o, e);
        o.setDatePublication(LocalDate.now());
        if (o.getStatut() == null) {
            o.setStatut(StatutOffre.ACTIVE);
        }

        o = offreRepository.save(o);
        return mapper.toOffreDTO(o, 0);
    }

    @PutMapping("/{id}")
    @Transactional
    public OffreDTO updateOffre(@PathVariable Long id, @Valid @RequestBody OffreDTO.SaveRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));

        verifyOfferOwnershipOrAdmin(u, o);
        validateOfferBusinessRules(req, o.getEntreprise(), o.getId());

        applyRequestToEntity(req, o, o.getEntreprise());
        o = offreRepository.save(o);
        return mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE));
    }

    @PatchMapping("/{id}/statut")
    @Transactional
    public OffreDTO updateOffreStatut(@PathVariable Long id, @RequestBody Map<String, String> body) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));

        verifyOfferOwnershipOrAdmin(u, o);
        String statutStr = body.get("statut");
        if (statutStr == null || statutStr.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le statut est requis.");
        }
        StatutOffre newStatut;
        try {
            newStatut = StatutOffre.valueOf(statutStr.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Statut d'offre invalide.");
        }

        if (newStatut == StatutOffre.BROUILLON && candidatureRepository.countByOffreId(o.getId()) > 0) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de repasser en brouillon une offre qui possède déjà des candidatures. Clôturez-la (statut Clôturée) à la place."
            );
        }

        if (newStatut == StatutOffre.ACTIVE && o.getDateExpiration() != null && o.getDateExpiration().isBefore(LocalDate.now())) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible d'activer une offre dont la date d'expiration est dépassée. Modifiez d'abord sa date d'expiration."
            );
        }

        // Prevent reactivating a duplicate title if another active/draft offer with the same title exists
        if (newStatut == StatutOffre.ACTIVE || newStatut == StatutOffre.BROUILLON) {
            checkDuplicateTitle(o.getTitre(), o.getEntreprise(), o.getId());
        }

        o.setStatut(newStatut);
        o = offreRepository.save(o);
        return mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE));
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOffre(@PathVariable Long id) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Offre o = offreRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));
        verifyOfferOwnershipOrAdmin(u, o);
        if (candidatureRepository.countByOffreId(o.getId()) > 0) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Impossible de supprimer cette offre car elle contient déjà des candidatures. Clôturez-la (statut Clôturée) à la place."
            );
        }
        favoriRepository.deleteByOffreId(o.getId());
        List<TestTechnique> legacyTests = testTechniqueRepository.findByOffreIdOrderByDateCreationDesc(o.getId());
        for (TestTechnique lt : legacyTests) {
            lt.setOffre(null);
            testTechniqueRepository.save(lt);
        }
        offreRepository.delete(o);
    }

    private void validateOfferBusinessRules(OffreDTO.SaveRequest req, Entreprise entreprise, Long excludeOfferId) {
        if (req.titre() == null || req.titre().trim().length() < 3 || req.titre().trim().length() > 150) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le titre du poste doit contenir entre 3 et 150 caractères.");
        }
        if (req.description() == null || req.description().trim().length() < 10 || req.description().trim().length() > 5000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La description du poste doit contenir entre 10 et 5000 caractères.");
        }
        if (req.localisation() == null || req.localisation().trim().isEmpty() || req.localisation().trim().length() > 120) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La localisation est obligatoire (max 120 caractères).");
        }
        if (req.competencesRequises() != null && req.competencesRequises().trim().length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La liste des compétences ne peut pas dépasser 500 caractères.");
        }
        if (excludeOfferId == null && entreprise != null && offreRepository.countByEntrepriseIdAndStatut(entreprise.getId(), StatutOffre.ACTIVE) >= 50) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Limite atteinte : vous ne pouvez pas avoir plus de 50 offres actives simultanément.");
        }
        if (req.typeContrat() == null || req.typeContrat().trim().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le type de contrat est obligatoire.");
        }

        // Salary checks
        if (req.salaire() != null && req.salaire().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le salaire minimum doit être strictement supérieur à 0.");
        }
        if (req.salaireMax() != null && req.salaireMax().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le salaire maximum doit être strictement supérieur à 0.");
        }
        if (req.salaire() != null && req.salaireMax() != null && req.salaireMax().compareTo(req.salaire()) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le salaire maximum doit être supérieur ou égal au salaire minimum.");
        }

        // Prevent switching an offer with existing candidatures back to BROUILLON
        if (excludeOfferId != null && req.statut() == StatutOffre.BROUILLON && candidatureRepository.countByOffreId(excludeOfferId) > 0) {
            throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "Impossible de repasser en brouillon une offre qui possède déjà des candidatures. Clôturez-la à la place."
            );
        }

        // Expiration date cannot be in the past or more than 2 years in the future
        if (req.dateExpiration() != null && req.dateExpiration().isBefore(LocalDate.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La date d'expiration de l'offre ne peut pas être dans le passé.");
        }
        if (req.dateExpiration() != null && req.dateExpiration().isAfter(LocalDate.now().plusYears(2))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "La date d'expiration ne peut pas dépasser 2 ans.");
        }

        // Prevent duplicate job titles for the same company (on both create & edit)
        StatutOffre targetStatut = req.statut() != null ? req.statut() : StatutOffre.ACTIVE;
        if (targetStatut == StatutOffre.ACTIVE || targetStatut == StatutOffre.BROUILLON) {
            checkDuplicateTitle(req.titre(), entreprise, excludeOfferId);
        }
    }

    private void checkDuplicateTitle(String rawTitle, Entreprise entreprise, Long excludeOfferId) {
        if (rawTitle == null || entreprise == null) return;
        String titreNormalise = rawTitle.trim().replaceAll("\\s+", " ");
        boolean exists = offreRepository.findByEntrepriseIdOrderByDatePublicationDesc(entreprise.getId()).stream()
            .filter(existing -> excludeOfferId == null || !existing.getId().equals(excludeOfferId))
            .anyMatch(existing -> existing.getTitre() != null &&
                existing.getTitre().trim().replaceAll("\\s+", " ").equalsIgnoreCase(titreNormalise) &&
                (existing.getStatut() == StatutOffre.ACTIVE || existing.getStatut() == StatutOffre.BROUILLON));
        if (exists) {
            throw new ApiException(
                HttpStatus.CONFLICT,
                "Une offre active ou en brouillon avec le titre « " + titreNormalise + " » existe déjà pour votre entreprise."
            );
        }
    }

    private void verifyOfferOwnershipOrAdmin(Utilisateur u, Offre o) {
        if (u.getRole() == RoleUtilisateur.ADMIN) return;
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès refusé."));
        if (!o.getEntreprise().getId().equals(e.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Vous ne pouvez modifier que les offres appartenant à votre entreprise.");
        }
    }

    private void applyRequestToEntity(OffreDTO.SaveRequest req, Offre o, Entreprise entreprise) {
        o.setTitre(req.titre().trim());
        o.setDescription(req.description().trim());
        o.setMissions(req.missions() != null ? req.missions().trim() : null);
        o.setProfilRecherche(req.profilRecherche() != null ? req.profilRecherche().trim() : null);
        o.setLocalisation(req.localisation().trim());
        o.setModeTravail(req.modeTravail() != null && !req.modeTravail().isBlank() ? req.modeTravail().trim() : "Hybride");
        o.setCategorie(req.categorie() != null && !req.categorie().isBlank() ? req.categorie().trim() : "Ingénierie & Tech");
        o.setTypeContrat(req.typeContrat().trim());
        o.setNiveauExperience(req.niveauExperience() != null && !req.niveauExperience().isBlank() ? req.niveauExperience().trim() : "Confirmé");
        o.setCompetencesRequises(com.team.backend.security.InputValidationUtils.deduplicateCsvSkills(req.competencesRequises()));
        o.setSalaire(req.salaire());
        o.setSalaireMax(req.salaireMax());
        o.setDateExpiration(req.dateExpiration());
        if (req.statut() != null) {
            o.setStatut(req.statut());
        }

        Long currentTestId = o.getTestTechnique() != null ? o.getTestTechnique().getId() : null;
        Long requestedTestId = req.testTechniqueId();
        boolean testChanged = !java.util.Objects.equals(currentTestId, requestedTestId);
        if (testChanged && o.getId() != null && currentTestId != null) {
            boolean anyPassedForThisOffer = candidatureRepository.findByOffreIdOrderByDateCandidatureDesc(o.getId()).stream()
                .anyMatch(app -> passageTestRepository.existsByTestIdAndCandidatureId(currentTestId, app.getId()));
            if (anyPassedForThisOffer) {
                throw new ApiException(
                    HttpStatus.CONFLICT,
                    "Impossible de modifier ou retirer le test technique de cette offre car des candidats l'ont déjà passé."
                );
            }
        }

        if (req.testTechniqueId() != null) {
            TestTechnique test = testTechniqueRepository.findById(req.testTechniqueId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Le test technique sélectionné est introuvable."));
            Entreprise testOwner = test.getEntreprise() != null
                ? test.getEntreprise()
                : (test.getOffre() != null ? test.getOffre().getEntreprise() : null);
            if (entreprise != null && testOwner != null && !testOwner.getId().equals(entreprise.getId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Vous ne pouvez associer que vos propres tests techniques.");
            }
            if (!test.isPublie()) {
                throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Ce test technique est encore en brouillon. Publiez-le d'abord avant de l'associer à une offre."
                );
            }
            o.setTestTechnique(test);
        } else {
            o.setTestTechnique(null);
        }
    }
}
