package com.vanmo.booking_app_be;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The one test that starts the whole application against a real MySQL - every other test is a plain unit test. It
 * is what catches a typo in application.yaml, a bean that cannot be wired, or an entity Hibernate cannot map, all of
 * which pass the unit tests and only show up as a pod in CrashLoopBackOff.
 *
 * <p>It also pins what the Kubernetes probes depend on. A probe path missing from {@code PUBLIC_ENDPOINT_GET} gets
 * 401 from the kubelet (which sends no token), so the pod never turns Ready - and nothing else in the suite would
 * notice.
 *
 * <p>Needs a database: {@code SPRING_DATASOURCE_URL/USERNAME/PASSWORD}. The GitLab CI job {@code context} starts a
 * MySQL service for it; locally it is excluded with {@code -Dtest=!BookingAppBeApplicationTests}.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            // A fixed throwaway key so the test runs without a .env. HS512 wants at least 64 bytes.
            "jwt.signer-key=test-only-signer-key-0123456789-0123456789-0123456789-0123456789-0123",
            // Nothing in a test run should reach Gmail, FCM or a model.
            "spring.mail.username=",
            "firebase.credentials-path=",
            "ai.gemini-api-key=",
            "ai.anthropic-api-key=",
            "ai.api-key="
        })
class BookingAppBeApplicationTests {

    @Autowired
    private TestRestTemplate http;

    @Test
    void contextLoads() {}

    @Test
    void livenessIsPublicAndUp() {
        ResponseEntity<String> response = http.getForEntity("/actuator/health/liveness", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void readinessIsPublicAndSeesTheDatabase() {
        // UP here means the db health indicator actually reached MySQL - readiness includes it.
        ResponseEntity<String> response = http.getForEntity("/actuator/health/readiness", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void healthShowsNoDetails() {
        // show-details: never - a probe answer must not list the database, disk or anything else.
        ResponseEntity<String> response = http.getForEntity("/actuator/health/readiness", String.class);

        assertThat(response.getBody()).doesNotContain("components").doesNotContain("details");
    }

    @Test
    void onlyHealthIsExposed() {
        // env and beans would hand out configuration and keys. Not exposed means 404 once authenticated,
        // and the security chain answers 401 before that; either way never 200.
        for (String path : new String[] {"/actuator/env", "/actuator/beans", "/actuator/configprops"}) {
            assertThat(http.getForEntity(path, String.class).getStatusCode())
                    .as(path)
                    .isNotEqualTo(HttpStatus.OK);
        }
    }

    @Test
    void aMissingUploadIsA404ForAnonymousCallers() {
        // /uploads/** bypasses the security chain, so this is the one unknown path an anonymous scanner reaches
        // the error handler through. It used to be a 500 with a stack trace in the log for every probe.
        ResponseEntity<String> response = http.getForEntity("/uploads/hotels/wp-login.php", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).doesNotContain("Exception").doesNotContain("wp-login");
    }

    @Test
    void versionIsPublic() {
        ResponseEntity<String> response = http.getForEntity("/version", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        // No APP_VERSION outside an image built by CI.
        assertThat(response.getBody()).contains("\"version\":\"dev\"");
    }
}
