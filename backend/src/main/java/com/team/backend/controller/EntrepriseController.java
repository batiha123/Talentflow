package com.team.backend.controller;

import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.EntrepriseDTO;
import com.team.backend.entity.Entreprise;
import com.team.backend.entity.RoleUtilisateur;
import com.team.backend.entity.StatutOffre;
import com.team.backend.entity.Utilisateur;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.EntrepriseRepository;
import com.team.backend.repository.OffreRepository;
import com.team.backend.repository.UtilisateurRepository;
import com.team.backend.security.InputValidationUtils;
import com.team.backend.security.SecurityUtils;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/entreprises")
public class EntrepriseController {

    private final EntrepriseRepository entrepriseRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final OffreRepository offreRepository;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public EntrepriseController(
        EntrepriseRepository entrepriseRepository,
        UtilisateurRepository utilisateurRepository,
        OffreRepository offreRepository,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.entrepriseRepository = entrepriseRepository;
        this.utilisateurRepository = utilisateurRepository;
        this.offreRepository = offreRepository;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<EntrepriseDTO> getAllEntreprises() {
        return entrepriseRepository.findAll().stream()
            .filter(e -> e.getUtilisateur() == null || e.getUtilisateur().isActif())
            .map(e -> mapper.toEntrepriseDTO(e, offreRepository.countActiveNonExpiredByEntrepriseId(e.getId())))
            .toList();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public EntrepriseDTO getEntrepriseById(@PathVariable Long id) {
        Entreprise e = entrepriseRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Entreprise introuvable."));
        long activeCount = offreRepository.countActiveNonExpiredByEntrepriseId(e.getId());
        return mapper.toEntrepriseDTO(e, activeCount);
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public EntrepriseDTO getMyEntreprise() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Profil entreprise introuvable."));
        long activeCount = offreRepository.countActiveNonExpiredByEntrepriseId(e.getId());
        return mapper.toEntrepriseDTO(e, activeCount);
    }

    @PutMapping("/me")
    @Transactional
    public EntrepriseDTO updateMyEntreprise(@Valid @RequestBody EntrepriseDTO.UpdateRequest req) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        if (u.getRole() != RoleUtilisateur.ENTREPRISE && u.getRole() != RoleUtilisateur.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Seul un compte entreprise peut modifier ce profil.");
        }

        if (req.nomContact() != null && !req.nomContact().isBlank()) {
            u.setNom(req.nomContact());
        }
        if (req.telephone() != null) {
            u.setTelephone(InputValidationUtils.normalizeAndValidatePhone(req.telephone()));
        }
        utilisateurRepository.save(u);

        String cleanCompanyName = InputValidationUtils.normalizeSpaces(req.nomEntreprise());
        if (cleanCompanyName == null || cleanCompanyName.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Le nom de l'entreprise doit contenir au moins 2 caractères.");
        }

        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseGet(() -> new Entreprise(u, cleanCompanyName, req.secteur(), req.description(), req.adresse()));

        final Long currentId = e.getId();
        boolean duplicate = entrepriseRepository.findAll().stream()
            .filter(other -> currentId == null || !other.getId().equals(currentId))
            .anyMatch(other -> other.getNomEntreprise() != null
                && InputValidationUtils.normalizeSpaces(other.getNomEntreprise()).equalsIgnoreCase(cleanCompanyName));
        if (duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "Une autre entreprise porte déjà le nom « " + cleanCompanyName + " ».");
        }

        e.setNomEntreprise(cleanCompanyName);
        e.setSecteur(req.secteur());
        e.setDescription(req.description());
        e.setAdresse(req.adresse());
        rejectUnsafeUrl(req.siteWeb(), "Site web");
        e.setSiteWeb(req.siteWeb());
        e.setTailleEntreprise(req.tailleEntreprise());
        if (req.logoUrl() != null && !req.logoUrl().isBlank()) {
            rejectUnsafeUrl(req.logoUrl(), "URL du logo");
            e.setLogoUrl(req.logoUrl());
        }

        e = entrepriseRepository.save(e);
        long activeCount = offreRepository.countByEntrepriseIdAndStatut(e.getId(), StatutOffre.ACTIVE);
        return mapper.toEntrepriseDTO(e, activeCount);
    }

    @PatchMapping("/me/logo")
    @Transactional
    public EntrepriseDTO updateLogo(@RequestBody Map<String, String> body) {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        Entreprise e = entrepriseRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Profil entreprise introuvable."));
        String logoUrl = body.get("logoUrl");
        if (logoUrl == null || logoUrl.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "L'URL du logo est obligatoire.");
        }
        rejectUnsafeUrl(logoUrl, "URL du logo");
        e.setLogoUrl(logoUrl);
        e = entrepriseRepository.save(e);
        long activeCount = offreRepository.countActiveNonExpiredByEntrepriseId(e.getId());
        return mapper.toEntrepriseDTO(e, activeCount);
    }

    private static void rejectUnsafeUrl(String url, String fieldName) {
        if (url == null || url.isBlank()) return;
        String lower = url.trim().toLowerCase();
        if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " invalide (protocole dangereux).");
        }
    }
}
