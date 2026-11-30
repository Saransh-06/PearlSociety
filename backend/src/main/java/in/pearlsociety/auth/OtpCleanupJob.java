package in.pearlsociety.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OtpCleanupJob {
    private final JdbcTemplate jdbc;
    public OtpCleanupJob(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Scheduled(cron = "0 20 3 * * *", zone = "UTC")
    public void removeExpiredAuthArtifacts() {
        jdbc.update("DELETE FROM email_otps WHERE expires_at < UTC_TIMESTAMP(6) - INTERVAL 30 DAY");
        jdbc.update("DELETE FROM email_otp_limits WHERE last_requested_at IS NULL OR last_requested_at < UTC_TIMESTAMP(6) - INTERVAL 1 DAY");
        jdbc.update("DELETE FROM pending_resident_signups WHERE expires_at < UTC_TIMESTAMP(6) - INTERVAL 1 DAY");
        jdbc.update("DELETE FROM auth_sessions WHERE expires_at < UTC_TIMESTAMP(6) - INTERVAL 30 DAY OR revoked_at < UTC_TIMESTAMP(6) - INTERVAL 30 DAY");
    }
}
