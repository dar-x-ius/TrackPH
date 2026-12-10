package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ph.trackph.milestone.model.ProofVoteEvent;
import java.util.List;

public interface ProofVoteEventRepository extends JpaRepository<ProofVoteEvent, Long> {
    List<ProofVoteEvent> findByAttachmentIdOrderByCreatedAtAscIdAsc(Long attachmentId);
}
