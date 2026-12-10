package ph.trackph.milestone.model;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.UpdateTimestamp;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "projects")
@SQLRestriction("deleted_at IS NULL")
public class Project {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private String name;
    @Column(columnDefinition = "TEXT")
    private String description;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agency_id", nullable = false)
    private User agency;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PLANNED;
    @Column(name = "start_date")
    private LocalDate startDate;
    @Column(name = "end_date")
    private LocalDate endDate;
    @Column(name = "original_end_date")
    private LocalDate originalEndDate;
    private String location;
    private Double latitude;
    private Double longitude;
    @Enumerated(EnumType.STRING)
    @Column(name = "geocode_status", nullable = false)
    private GeocodeStatus geocodeStatus = GeocodeStatus.PENDING;
    private BigDecimal budget;
    /** Set when an early finish is approved: what the project actually cost, shown beside the budget. */
    @Column(name = "amount_spent")
    private BigDecimal amountSpent;
    @Column(name = "cancel_reason", columnDefinition = "TEXT")
    private String cancelReason;
    @OneToMany(mappedBy = "project", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sequenceOrder ASC")
    private List<Milestone> milestones = new ArrayList<>();
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;


    public enum Status {
        PLANNED, IN_PROGRESS, DELAYED, COMPLETED, COMPLETED_EARLY, COMPLETED_LATE, CANCELLED
    }

    /** Tracks whether {@link #location} has been turned into map coordinates yet. */
    public enum GeocodeStatus {
        PENDING, DONE, FAILED
    }

    public Long getId() {
        return this.id;
    }

    public String getName() {
        return this.name;
    }

    public String getDescription() {
        return this.description;
    }

    public User getAgency() {
        return this.agency;
    }

    public Status getStatus() {
        return this.status;
    }

    public LocalDate getStartDate() {
        return this.startDate;
    }

    public LocalDate getEndDate() {
        return this.endDate;
    }

    public LocalDate getOriginalEndDate() {
        return this.originalEndDate;
    }

    public void setOriginalEndDate(final LocalDate originalEndDate) {
        this.originalEndDate = originalEndDate;
    }

    public String getLocation() {
        return this.location;
    }

    public Double getLatitude() {
        return this.latitude;
    }

    public Double getLongitude() {
        return this.longitude;
    }

    public GeocodeStatus getGeocodeStatus() {
        return this.geocodeStatus;
    }

    public BigDecimal getAmountSpent() {
        return this.amountSpent;
    }

    public void setAmountSpent(final BigDecimal amountSpent) {
        this.amountSpent = amountSpent;
    }

    public BigDecimal getBudget() {
        return this.budget;
    }

    public List<Milestone> getMilestones() {
        return this.milestones;
    }

    public LocalDateTime getCreatedAt() {
        return this.createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return this.updatedAt;
    }

    public LocalDateTime getDeletedAt() {
        return this.deletedAt;
    }

    public void setDeletedAt(final LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public void setId(final Long id) {
        this.id = id;
    }

    public void setName(final String name) {
        this.name = name;
    }

    public void setDescription(final String description) {
        this.description = description;
    }

    public void setAgency(final User agency) {
        this.agency = agency;
    }

    public void setStatus(final Status status) {
        this.status = status;
    }

    public void setStartDate(final LocalDate startDate) {
        this.startDate = startDate;
    }

    public void setEndDate(final LocalDate endDate) {
        this.endDate = endDate;
    }

    public void setLocation(final String location) {
        this.location = location;
    }

    public void setLatitude(final Double latitude) {
        this.latitude = latitude;
    }

    public void setLongitude(final Double longitude) {
        this.longitude = longitude;
    }

    public void setGeocodeStatus(final GeocodeStatus geocodeStatus) {
        this.geocodeStatus = geocodeStatus;
    }

    public void setBudget(final BigDecimal budget) {
        this.budget = budget;
    }

    public String getCancelReason() {
        return this.cancelReason;
    }

    public void setCancelReason(final String cancelReason) {
        this.cancelReason = cancelReason;
    }

    public void setCreatedAt(final LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public void setUpdatedAt(final LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
