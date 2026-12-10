package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ph.trackph.milestone.model.EndDateRequest;
import java.util.List;

public interface EndDateRequestRepository extends JpaRepository<EndDateRequest, Long> {
    List<EndDateRequest> findByProjectIdOrderByCreatedAtDescIdDesc(Long projectId);

    boolean existsByProjectIdAndStatus(Long projectId, EndDateRequest.Status status);

    List<EndDateRequest> findByStatusOrderByCreatedAtAsc(EndDateRequest.Status status);
}
