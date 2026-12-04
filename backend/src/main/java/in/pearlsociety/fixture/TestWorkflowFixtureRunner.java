package in.pearlsociety.fixture;

import in.pearlsociety.fixture.TestWorkflowFixtureService.FixtureSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Explicit opt-in startup runner for synthetic test fixtures in {@code local}, {@code test},
 * or {@code staging} profiles only. Never runs in {@code cloud} or when {@code pearl.fixture.enabled=false}.
 */
@Component
@Profile({"local", "test", "staging"})
@ConditionalOnProperty(name = "pearl.fixture.enabled", havingValue = "true")
public class TestWorkflowFixtureRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(TestWorkflowFixtureRunner.class);

    private final TestWorkflowFixtureService fixtureService;
    private final String adminPassword;

    public TestWorkflowFixtureRunner(
            TestWorkflowFixtureService fixtureService,
            @Value("${pearl.fixture.admin-password:}") String adminPassword) {
        this.fixtureService = fixtureService;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(String... args) {
        FixtureSummary summary = fixtureService.seedFixture(adminPassword);
        log.info("Test workflow fixture ready societyId={} slug={} admin={} resident={} alreadySeeded={}",
                summary.societyId(),
                TestWorkflowFixtureService.FIXTURE_SOCIETY_SLUG,
                TestWorkflowFixtureService.FIXTURE_ADMIN_EMAIL,
                TestWorkflowFixtureService.FIXTURE_RESIDENT_EMAIL,
                summary.alreadySeeded());
    }
}
