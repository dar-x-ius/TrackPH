package ph.trackph.milestone.model;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;

/** A label an agency puts on a proof. Hidden, never deleted, so every proof keeps its label. See V19. */
@Entity
@Table(name = "proof_categories")
public class ProofCategory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 60)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(name = "expected_kind", nullable = false)
    private Kind expectedKind = Kind.ANY;
    @Column(nullable = false)
    private boolean hidden;
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    /** What a matching file looks like. The review queue flags a proof whose file is the other kind. */
    public enum Kind {
        IMAGE, DOCUMENT, ANY;

        public boolean mismatches(String contentType) {
            boolean image = contentType != null && contentType.startsWith("image/");
            return (this == IMAGE && !image) || (this == DOCUMENT && image);
        }
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Kind getExpectedKind() { return expectedKind; }
    public void setExpectedKind(Kind expectedKind) { this.expectedKind = expectedKind; }
    public boolean isHidden() { return hidden; }
    public void setHidden(boolean hidden) { this.hidden = hidden; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
}
