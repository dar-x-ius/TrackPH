package ph.trackph.milestone.scheduler;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;
import ph.trackph.milestone.service.GeocodingService;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Not @Transactional: the scheduler runs its own short writes, and the race only shows up across real transactions. */
@SpringBootTest(properties = "spring.profiles.active=dev")
class GeocodingSchedulerTest {
    @Autowired ProjectRepository projectRepository;
    @Autowired UserRepository userRepository;

    /** A subclass, not a Mockito mock: Mockito's class mocking doesn't run on the Java 25 this project builds with. */
    private GeocodingScheduler schedulerWhoseLookup(Supplier<Optional<GeocodingService.Coordinates>> lookup) {
        return new GeocodingScheduler(projectRepository, new GeocodingService() {
            @Override
            public Optional<Coordinates> geocode(String location) {
                return lookup.get();
            }
        });
    }

    private Project pendingProject(String location) {
        User u = new User();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        u.setUsername("geo-" + unique);
        u.setEmail(unique + "@example.test");
        u.setPasswordHash("not-a-real-hash");
        u.setRole(User.Role.AGENCY);
        userRepository.save(u);
        Project p = new Project();
        p.setName("Geocode test " + unique);
        p.setAgency(u);
        p.setLocation(location);
        p.setStartDate(LocalDate.now());
        p.setStatus(Project.Status.PLANNED);
        return projectRepository.save(p);
    }

    @Test
    void aStatusWrittenDuringTheLookupSurvives() {
        Project p = pendingProject("Quezon City " + UUID.randomUUID());
        GeocodingScheduler scheduler = schedulerWhoseLookup(() -> {
            // StatusService writes while the scheduler is still holding the copy it loaded before the lookup.
            Project fresh = projectRepository.findById(p.getId()).orElseThrow();
            fresh.setStatus(Project.Status.DELAYED);
            projectRepository.save(fresh);
            return Optional.of(new GeocodingService.Coordinates(14.6, 121.0));
        });

        scheduler.geocodePendingProjects();

        Project after = projectRepository.findById(p.getId()).orElseThrow();
        assertEquals(Project.Status.DELAYED, after.getStatus());
        assertEquals(Project.GeocodeStatus.DONE, after.getGeocodeStatus());
        assertEquals(14.6, after.getLatitude());
    }

    @Test
    void aManualPinDroppedDuringTheLookupWins() {
        Project p = pendingProject("Davao City " + UUID.randomUUID());
        GeocodingScheduler scheduler = schedulerWhoseLookup(() -> {
            Project fresh = projectRepository.findById(p.getId()).orElseThrow();
            fresh.setLatitude(7.07);
            fresh.setLongitude(125.6);
            fresh.setGeocodeStatus(Project.GeocodeStatus.DONE);
            projectRepository.save(fresh);
            return Optional.of(new GeocodingService.Coordinates(1.0, 1.0));
        });

        scheduler.geocodePendingProjects();

        assertEquals(7.07, projectRepository.findById(p.getId()).orElseThrow().getLatitude());
    }
}
