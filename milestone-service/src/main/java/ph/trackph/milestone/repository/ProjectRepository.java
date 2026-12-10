package ph.trackph.milestone.repository;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.trackph.milestone.model.Project;
import java.util.List;

public interface ProjectRepository extends JpaRepository<Project, Long> {
    Page<Project> findByAgencyId(Long agencyId, Pageable pageable);
    long countByStatus(Project.Status status);
    List<Project> findByEndDateBeforeAndStatusNot(java.time.LocalDate date, Project.Status status);
    Page<Project> findByStatus(Project.Status status, Pageable pageable);
    List<Project> findByGeocodeStatus(Project.GeocodeStatus geocodeStatus, Pageable pageable);
    List<Project> findByGeocodeStatusAndLatitudeIsNotNullAndLongitudeIsNotNull(Project.GeocodeStatus geocodeStatus);

    /**
     * Writes only the geocode columns. The geocoder used to save whole rows it loaded a minute earlier, which put back
     * any status StatusService had written in between. The WHERE clause drops a stale result: if the address was edited
     * while the lookup ran, the next pass geocodes the new one, and if someone dropped a manual pin (status DONE), the pin
     * wins. A failed lookup passes null coordinates and keeps whatever was there, as the old full-row save did.
     */
    @Transactional
    @Modifying
    @Query("UPDATE Project p SET p.latitude = COALESCE(:latitude, p.latitude), p.longitude = COALESCE(:longitude, p.longitude), " +
            "p.geocodeStatus = :geocodeStatus WHERE p.id = :id AND p.geocodeStatus = ph.trackph.milestone.model.Project.GeocodeStatus.PENDING " +
            "AND (p.location = :location OR (p.location IS NULL AND :location IS NULL))")
    int saveGeocode(@Param("id") Long id, @Param("location") String location, @Param("latitude") Double latitude,
                    @Param("longitude") Double longitude, @Param("geocodeStatus") Project.GeocodeStatus geocodeStatus);

    @Modifying
    @Query(value = "UPDATE projects SET deleted_at = NULL WHERE id = :id AND deleted_at IS NOT NULL", nativeQuery = true)
    int restoreById(@Param("id") Long id);
}
