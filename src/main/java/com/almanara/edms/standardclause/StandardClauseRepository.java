package com.almanara.edms.standardclause;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.standardclause.entity.StandardClause;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StandardClauseRepository extends BaseRepository<StandardClause, UUID> {

    Optional<StandardClause> findByTitle(String title);

    boolean existsByTitle(String title);

    List<StandardClause> findByCategory(String category);

    List<StandardClause> findByCategoryContaining(String category);

    /**
     * Placeholder for delete validation – check if this clause is used in any active document/template.
     * Currently no direct references, but we'll add the method for future expansion.
     */
    @Query("SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END " +
           "FROM DocumentTemplate d WHERE d.content LIKE CONCAT('%', :clauseTitle, '%') AND d.active = true")
    boolean hasActiveReferences(@Param("clauseTitle") String clauseTitle);
}