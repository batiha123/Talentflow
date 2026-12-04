package com.team.backend.repository;

import com.team.backend.entity.TestTechnique;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TestTechniqueRepository extends JpaRepository<TestTechnique, Long> {
    List<TestTechnique> findByOffreIdOrderByDateCreationDesc(Long offreId);
    List<TestTechnique> findByOffreIdAndPublieTrueOrderByDateCreationDesc(Long offreId);
    List<TestTechnique> findByOffreEntrepriseIdOrderByDateCreationDesc(Long entrepriseId);

    @Query("""
        SELECT DISTINCT t FROM TestTechnique t
        LEFT JOIN t.offre o
        WHERE (t.entreprise IS NOT NULL AND t.entreprise.id = :entrepriseId)
           OR (o IS NOT NULL AND o.entreprise.id = :entrepriseId)
        ORDER BY t.dateCreation DESC
    """)
    List<TestTechnique> findAllByEntrepriseId(@Param("entrepriseId") Long entrepriseId);
}
