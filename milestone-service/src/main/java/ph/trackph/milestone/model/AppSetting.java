package ph.trackph.milestone.model;

import jakarta.persistence.*;

/** Site-wide settings an ADMIN can change at runtime. Today only {@code review.min_votes}. */
@Entity
@Table(name = "app_settings")
public class AppSetting {
    @Id
    @Column(name = "setting_key", length = 100)
    private String key;
    @Column(name = "setting_value", nullable = false)
    private String value;

    protected AppSetting() {
    }

    public AppSetting(String key, String value) {
        this.key = key;
        this.value = value;
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }
}
