package com.team.backend.controller;

import com.team.backend.dto.DtoMapper;
import com.team.backend.dto.FavoriDTO;
import com.team.backend.dto.RechercheDTO;
import com.team.backend.entity.*;
import com.team.backend.exception.ApiException;
import com.team.backend.repository.*;
import com.team.backend.security.SecurityUtils;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api")
public class FavoriEtRechercheController {

    private final FavoriRepository favoriRepository;
    private final RechercheRepository rechercheRepository;
    private final CandidatRepository candidatRepository;
    private final OffreRepository offreRepository;
    private final CandidatureRepository candidatureRepository;
    private final SecurityUtils securityUtils;
    private final DtoMapper mapper;

    public FavoriEtRechercheController(
        FavoriRepository favoriRepository,
        RechercheRepository rechercheRepository,
        CandidatRepository candidatRepository,
        OffreRepository offreRepository,
        CandidatureRepository candidatureRepository,
        SecurityUtils securityUtils,
        DtoMapper mapper
    ) {
        this.favoriRepository = favoriRepository;
        this.rechercheRepository = rechercheRepository;
        this.candidatRepository = candidatRepository;
        this.offreRepository = offreRepository;
        this.candidatureRepository = candidatureRepository;
        this.securityUtils = securityUtils;
        this.mapper = mapper;
    }

    @GetMapping("/favoris")
    @Transactional(readOnly = true)
    public List<FavoriDTO> getMyFavoris() {
        Candidat c = getCurrentCandidat();
        return favoriRepository.findByCandidatIdOrderByDateAjoutDesc(c.getId()).stream()
            .map(f -> new FavoriDTO(
                f.getId(),
                c.getId(),
                f.getDateAjout(),
                mapper.toOffreDTO(f.getOffre(), candidatureRepository.countByOffreIdAndStatutNot(f.getOffre().getId(), StatutCandidature.RETIREE))
            ))
            .toList();
    }

    @PostMapping("/favoris/{offreId}")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public FavoriDTO addFavori(@PathVariable Long offreId) {
        Candidat c = getCurrentCandidat();
        Offre o = offreRepository.findById(offreId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Offre introuvable."));

        if (o.getStatut() != StatutOffre.ACTIVE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impossible d'ajouter une offre non active aux favoris.");
        }

        Favori f = favoriRepository.findByCandidatIdAndOffreId(c.getId(), offreId)
            .orElseGet(() -> favoriRepository.save(new Favori(c, o)));

        return new FavoriDTO(
            f.getId(),
            c.getId(),
            f.getDateAjout(),
            mapper.toOffreDTO(o, candidatureRepository.countByOffreIdAndStatutNot(o.getId(), StatutCandidature.RETIREE))
        );
    }

    @DeleteMapping("/favoris/{offreId}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFavori(@PathVariable Long offreId) {
        Candidat c = getCurrentCandidat();
        favoriRepository.deleteByCandidatIdAndOffreId(c.getId(), offreId);
    }

    @GetMapping("/recherches")
    @Transactional(readOnly = true)
    public List<RechercheDTO> getMyRecherches() {
        Candidat c = getCurrentCandidat();
        return rechercheRepository.findByCandidatIdOrderByDateRechercheDesc(c.getId()).stream()
            .map(r -> new RechercheDTO(
                r.getId(),
                c.getId(),
                r.getMotCle(),
                r.getLocalisation(),
                r.getTypeContrat(),
                r.getCategorie(),
                r.getDateRecherche()
            ))
            .toList();
    }

    @PostMapping("/recherches")
    @Transactional
    @ResponseStatus(HttpStatus.CREATED)
    public RechercheDTO saveRecherche(@RequestBody RechercheDTO.CreateRequest req) {
        Candidat c = getCurrentCandidat();
        String motCle = req.motCle() != null ? req.motCle().trim() : "";
        String localisation = req.localisation() != null ? req.localisation().trim() : "";
        String typeContrat = req.typeContrat() != null ? req.typeContrat().trim() : "";
        String categorie = req.categorie() != null ? req.categorie().trim() : "";

        if (motCle.isEmpty() && localisation.isEmpty() && typeContrat.isEmpty() && categorie.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Veuillez renseigner au moins un critère de recherche avant de sauvegarder.");
        }

        List<Recherche> existingSearches = rechercheRepository.findByCandidatIdOrderByDateRechercheDesc(c.getId());
        if (existingSearches.size() >= 30) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Limite atteinte : vous pouvez enregistrer au maximum 30 recherches.");
        }
        boolean duplicate = existingSearches.stream()
            .anyMatch(existing ->
                norm(existing.getMotCle()).equalsIgnoreCase(motCle) &&
                norm(existing.getLocalisation()).equalsIgnoreCase(localisation) &&
                norm(existing.getTypeContrat()).equalsIgnoreCase(typeContrat) &&
                norm(existing.getCategorie()).equalsIgnoreCase(categorie)
            );
        if (duplicate) {
            throw new ApiException(HttpStatus.CONFLICT, "Cette recherche sauvegardée existe déjà dans votre liste.");
        }

        Recherche r = new Recherche();
        r.setCandidat(c);
        r.setMotCle(motCle.isEmpty() ? null : motCle);
        r.setLocalisation(localisation.isEmpty() ? null : localisation);
        r.setTypeContrat(typeContrat.isEmpty() ? null : typeContrat);
        r.setCategorie(categorie.isEmpty() ? null : categorie);
        r.setDateRecherche(LocalDateTime.now());
        r = rechercheRepository.save(r);

        return new RechercheDTO(
            r.getId(),
            c.getId(),
            r.getMotCle(),
            r.getLocalisation(),
            r.getTypeContrat(),
            r.getCategorie(),
            r.getDateRecherche()
        );
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim();
    }

    @DeleteMapping("/recherches/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecherche(@PathVariable Long id) {
        Candidat c = getCurrentCandidat();
        Recherche r = rechercheRepository.findById(id)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Recherche introuvable."));
        if (!r.getCandidat().getId().equals(c.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Accès refusé.");
        }
        rechercheRepository.delete(r);
    }

    private Candidat getCurrentCandidat() {
        Utilisateur u = securityUtils.getCurrentUtilisateur();
        return candidatRepository.findByUtilisateurId(u.getId())
            .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Accès réservé aux candidats."));
    }
}
