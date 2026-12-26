package com.krikbuzz.backend.deploy;

import com.krikbuzz.backend.BackendApplication;
import com.krikbuzz.backend.ball.BallService;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.service.MatchService;
import com.krikbuzz.backend.simulator.BallGenerator;
import com.krikbuzz.backend.simulator.BallSimulator;
import com.krikbuzz.backend.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.io.InputStream;
import java.net.ConnectException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class StartupAndConfigTest {

    private Properties mainProperties() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            assertThat(in).as("src/main/resources/application.properties must exist").isNotNull();
            Properties properties = new Properties();
            properties.load(in);
            return properties;
        }
    }

    private BallSimulator simulator(String format, String speed) {
        return new BallSimulator(mock(BallService.class), mock(BallGenerator.class), mock(MatchService.class),
                mock(MatchLifecycleService.class), true, "demo", format, speed, 1500, 2500, 2, 2000, 5000, 8000);
    }

    @Test
    void startupFailsFastWhenTheDatabaseIsUnreachable() {
        long start = System.nanoTime();
        SpringApplication application = new SpringApplication(BackendApplication.class);

        Throwable thrown = null;
        try {
            application.run("--spring.profiles.active=test", "--server.port=0", "--simulator.enabled=false",
                    "--spring.datasource.url=jdbc:postgresql://127.0.0.1:1/krikbuzz_test",
                    "--spring.datasource.hikari.connection-timeout=3000");
        } catch (Throwable ex) {
            thrown = ex;


        }

        assertThat(thrown).as("the application must not start without a database").isNotNull();
        boolean databaseCause = false;
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            databaseCause |= t instanceof SQLException
                    || t instanceof ConnectException
                    || t.getClass().getName().contains("PoolInitializationException")
                    || t.getClass().getName().contains("JDBCConnectionException")
                    || t.getClass().getName().contains("UnableToConnectException");
        }
        assertThat(databaseCause).as("root cause must be the database connection").isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(90));
    }

    @Test
    void anInvalidSimulatorFormatOrSpeedStopsStartupInsteadOfBeingIgnored() {
        assertThatThrownBy(() -> simulator("CHESS", "NORMAL")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulator("T20", "WARP")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void integrationTestsRefuseToRunAgainstAnythingButATestDatabase() {
        GenericApplicationContext production = new GenericApplicationContext();
        production.getEnvironment().getPropertySources().addFirst(new MapPropertySource("t",
                Map.of("spring.datasource.url", "jdbc:postgresql://localhost:5432/krikbuzz_db")));
        assertThatThrownBy(() -> new IntegrationTestBase.SafetyInitializer().initialize(production))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Refusing");

        GenericApplicationContext test = new GenericApplicationContext();
        test.getEnvironment().getPropertySources().addFirst(new MapPropertySource("t",
                Map.of("spring.datasource.url", "jdbc:postgresql://localhost:5432/krikbuzz_test")));
        new IntegrationTestBase.SafetyInitializer().initialize(test);          // no exception
    }

    @Test
    void theCommittedConfigurationIsSafeForProduction() throws Exception {
        Properties p = mainProperties();

        assertThat(p.getProperty("spring.jpa.hibernate.ddl-auto", "")).doesNotStartWith("create");
        assertThat(p.getProperty("spring.datasource.url", "")).doesNotContain("krikbuzz_test");
        assertThat(p.getProperty("spring.datasource.password", "")).as("DB password from env").startsWith("${");
        assertThat(p.getProperty("jwt.secret", "")).as("JWT secret from env").startsWith("${");
        assertThat(p.getProperty("gemini.api-key", "")).as("Gemini key from env, never literal").startsWith("${");
        assertThat(p.getProperty("spring.jpa.show-sql", "false")).isEqualTo("false");
        assertThat(p.getProperty("spring.jpa.open-in-view", "true")).isEqualTo("false");
    }

    @Test
    void theApplicationShutsDownGracefully() throws Exception {
        Properties p = mainProperties();
        assertThat(p.getProperty("server.shutdown")).as("add server.shutdown=graceful").isEqualTo("graceful");
        assertThat(p.getProperty("spring.lifecycle.timeout-per-shutdown-phase"))
                .as("add spring.lifecycle.timeout-per-shutdown-phase=20s").isNotBlank();
    }
}