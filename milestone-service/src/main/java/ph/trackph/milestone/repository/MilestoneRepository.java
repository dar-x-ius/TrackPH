package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.trackph.milestone.model.Milestone;

import java.time.LocalDate;
import java.util.List;

public interface MilestoneRepository extends JpaRepository<Milestone, Long> {
    List<Milestone> findByProjectIdOrderBySequenceOrderAsc(Long projectId);

    @Query("SELECT m FROM Milestone m WHERE m.dueDate < :today AND m.status NOT IN (ph.trackph.milestone.model.Milestone.Status.COMPLETED, ph.trackph.milestone.model.Milestone.Status.COMPLETED_LATE, ph.trackph.milestone.model.Milestone.Status.OVERDUE)")
    List<Milestone> findNewlyOverdue(LocalDate today);

    List<Milestone> findByProjectIdAndStatus(Long projectId, Milestone.Status status);

    /**
     * Only the milestones archived together with the project (same deleted_at, which ProjectService.delete stamps on
     * all of them). One archived on its own earlier stays archived. Run it before the project row is restored.
     */
    @Modifying
    @Query(value = "UPDATE milestones SET deleted_at = NULL WHERE project_id = :projectId " +
            "AND deleted_at = (SELECT p.deleted_at FROM projects p WHERE p.id = :projectId)", nativeQuery = true)
    void restoreArchivedByProjectId(@Param("projectId") Long projectId);

    /** Refuses (returns 0) while the project itself is archived: restore the project instead. */
    @Modifying
    @Query(value = "UPDATE milestones SET deleted_at = NULL WHERE id = :id AND deleted_at IS NOT NULL " +
            "AND project_id IN (SELECT p.id FROM projects p WHERE p.deleted_at IS NULL)", nativeQuery = true)
    int restoreById(@Param("id") Long id);
}
