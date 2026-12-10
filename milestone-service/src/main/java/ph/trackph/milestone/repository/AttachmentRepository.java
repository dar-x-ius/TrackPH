package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.trackph.milestone.model.Attachment;
import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    List<Attachment> findByMilestoneIdOrderByCreatedAtDesc(Long milestoneId);

    /** A query, so it flushes pending writes first and honours @SQLRestriction (soft-deleted proofs don't count). */
    long countByMilestoneId(Long milestoneId);

    /** Newest first, with the id breaking ties: MySQL keeps whole seconds, so two quick uploads can share a timestamp. */
    List<Attachment> findByMilestoneIdOrderByCreatedAtDescIdDesc(Long milestoneId);

    /** Native so archived milestones and projects drop out too; their proofs aren't on any page to review. */
    @Query(value = "SELECT a.* FROM milestone_attachments a JOIN milestones m ON m.id = a.milestone_id JOIN projects p ON p.id = m.project_id " +
            "WHERE a.deleted_at IS NULL AND m.deleted_at IS NULL AND p.deleted_at IS NULL AND a.review_state = 'UNREVIEWED' " +
            "ORDER BY a.created_at, a.id", nativeQuery = true)
    List<Attachment> findReviewable();

    /** Proofs whose file is also attached to a different milestone, deleted copies included, since reusing one is the point. */
    @Query(value = "SELECT a.id FROM milestone_attachments a WHERE a.sha256 IS NOT NULL AND EXISTS " +
            "(SELECT 1 FROM milestone_attachments b WHERE b.sha256 = a.sha256 AND b.milestone_id <> a.milestone_id)", nativeQuery = true)
    List<Long> findIdsWithDuplicateFile();

    /** Same timestamp match as MilestoneRepository.restoreArchivedByProjectId: proofs deleted on their own stay deleted. */
    @Modifying
    @Query(value = "UPDATE milestone_attachments SET deleted_at = NULL WHERE milestone_id IN (SELECT m.id FROM milestones m WHERE m.project_id = :projectId) " +
            "AND deleted_at = (SELECT p.deleted_at FROM projects p WHERE p.id = :projectId)", nativeQuery = true)
    void restoreArchivedByProjectId(@Param("projectId") Long projectId);

    /** The proofs archived together with the milestone. Run it before the milestone row is restored. */
    @Modifying
    @Query(value = "UPDATE milestone_attachments SET deleted_at = NULL WHERE milestone_id = :milestoneId " +
            "AND deleted_at = (SELECT m.deleted_at FROM milestones m WHERE m.id = :milestoneId)", nativeQuery = true)
    void restoreArchivedByMilestoneId(@Param("milestoneId") Long milestoneId);

    @Modifying
    @Query(value = "UPDATE milestone_attachments SET deleted_at = NULL WHERE id = :id AND milestone_id = :milestoneId AND deleted_at IS NOT NULL", nativeQuery = true)
    int restoreById(@Param("id") Long id, @Param("milestoneId") Long milestoneId);
}
