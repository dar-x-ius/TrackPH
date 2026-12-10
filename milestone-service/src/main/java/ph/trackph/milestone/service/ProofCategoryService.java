package ph.trackph.milestone.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.trackph.milestone.exception.ResourceNotFoundException;
import ph.trackph.milestone.model.ProofCategory;
import ph.trackph.milestone.repository.ProofCategoryRepository;
import ph.trackph.milestone.util.AuditContext;
import java.util.List;

/**
 * Admin-managed proof labels. There's no delete on purpose: hiding retires a category from the upload form while
 * every proof that already carries it keeps the label. A rename does relabel old proofs, so every change goes to the
 * public audit log with the before and after.
 */
@Service
public class ProofCategoryService {
    private final ProofCategoryRepository repository;
    private final AuditContext auditContext;

    public record CategoryView(Long id, String name, String expectedKind, boolean hidden, int sortOrder) {
        static CategoryView from(ProofCategory c) {
            return new CategoryView(c.getId(), c.getName(), c.getExpectedKind().name(), c.isHidden(), c.getSortOrder());
        }
    }

    public List<CategoryView> findVisible() {
        return repository.findByHiddenFalseOrderBySortOrderAscIdAsc().stream().map(CategoryView::from).toList();
    }

    public List<CategoryView> findAll() {
        return repository.findAllByOrderBySortOrderAscIdAsc().stream().map(CategoryView::from).toList();
    }

    @Transactional
    public CategoryView create(String name, ProofCategory.Kind kind) {
        String clean = cleanName(name);
        if (repository.existsByNameIgnoreCase(clean)) throw new IllegalArgumentException("A category with that name already exists");
        ProofCategory c = new ProofCategory();
        c.setName(clean);
        c.setExpectedKind(kind == null ? ProofCategory.Kind.ANY : kind);
        c.setSortOrder(repository.findAllByOrderBySortOrderAscIdAsc().stream().mapToInt(ProofCategory::getSortOrder).max().orElse(0) + 10);
        CategoryView created = CategoryView.from(repository.save(c));
        auditContext.recordChange("ProofCategory", created.id(), null, created);
        return created;
    }

    /** Null fields are left as they are, so the page can rename, change the kind or hide/unhide in separate calls. */
    @Transactional
    public CategoryView update(Long id, String name, ProofCategory.Kind kind, Boolean hidden) {
        ProofCategory c = repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Proof category", id));
        CategoryView before = CategoryView.from(c);
        if (name != null) {
            String clean = cleanName(name);
            if (repository.existsByNameIgnoreCaseAndIdNot(clean, id)) throw new IllegalArgumentException("A category with that name already exists");
            c.setName(clean);
        }
        if (kind != null) c.setExpectedKind(kind);
        if (hidden != null) c.setHidden(hidden);
        CategoryView after = CategoryView.from(repository.save(c));
        auditContext.recordChange("ProofCategory", id, before, after);
        return after;
    }

    private static String cleanName(String name) {
        String clean = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (clean.isEmpty() || clean.length() > 60) throw new IllegalArgumentException("Give the category a name of 1 to 60 characters");
        // Shown on proofs that predate categories; a real category with this name would be indistinguishable from them.
        if (clean.equalsIgnoreCase("Uncategorized")) throw new IllegalArgumentException("\"Uncategorized\" is reserved for proofs from before categories existed");
        return clean;
    }

    public ProofCategoryService(final ProofCategoryRepository repository, final AuditContext auditContext) {
        this.repository = repository;
        this.auditContext = auditContext;
    }
}
