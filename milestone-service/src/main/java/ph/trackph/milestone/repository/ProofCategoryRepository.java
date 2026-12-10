package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ph.trackph.milestone.model.ProofCategory;
import java.util.List;

public interface ProofCategoryRepository extends JpaRepository<ProofCategory, Long> {
    List<ProofCategory> findAllByOrderBySortOrderAscIdAsc();

    List<ProofCategory> findByHiddenFalseOrderBySortOrderAscIdAsc();

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

    boolean existsByNameIgnoreCase(String name);
}
