package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ph.trackph.milestone.model.ProofVote;
import java.util.List;
import java.util.Optional;

public interface ProofVoteRepository extends JpaRepository<ProofVote, Long> {
    List<ProofVote> findByAttachmentIdOrderByUpdatedAtAsc(Long attachmentId);

    Optional<ProofVote> findByAttachmentIdAndVoterId(Long attachmentId, Long voterId);

    long countByAttachmentIdAndUpvote(Long attachmentId, boolean upvote);

    boolean existsByAttachmentIdAndVoterId(Long attachmentId, Long voterId);
}
