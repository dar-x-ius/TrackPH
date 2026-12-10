package ph.trackph.milestone.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ph.trackph.milestone.model.AppSetting;

public interface AppSettingRepository extends JpaRepository<AppSetting, String> {
}
