package com.vanmo.booking_app_be;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.vanmo.booking_app_be.config.SecurityConfig;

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

    // Actuator registers a second RequestMappingHandlerMapping for its own endpoints; this is the controllers' one.
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Test
    void everyPublicPathIsARealEndpoint() {
        // The allowlist opens paths by string. An entry no controller maps is harmless today and public by accident
        // the day someone adds an endpoint there - "/storage/upload" sat in the POST list with nothing behind it.
        Map<String, Set<String>> mapped = new HashMap<>(); // normalised pattern -> HTTP methods
        mappings.getHandlerMethods().keySet().forEach(info -> {
            Set<String> methods = info.getMethodsCondition().getMethods().stream()
                    .map(Enum::name)
                    .collect(Collectors.toSet());
            for (String pattern : info.getPatternValues()) {
                mapped.computeIfAbsent(normalise(pattern), k -> new HashSet<>()).addAll(methods);
            }
        });

        List<String> stale = new ArrayList<>();
        check(SecurityConfig.PUBLIC_ENDPOINT_GET, "GET", mapped, stale);
        check(SecurityConfig.PUBLIC_ENDPOINT_POST, "POST", mapped, stale);

        assertThat(stale)
                .as("public allowlist entries with no endpoint behind them")
                .isEmpty();
    }

    private static void check(String[] entries, String method, Map<String, Set<String>> mapped, List<String> out) {
        for (String entry : entries) {
            // Actuator endpoints are not controller mappings; they are covered by the probe tests above.
            if (entry.startsWith("/actuator/")) {
                continue;
            }
            Set<String> methods = mapped.get(normalise(entry));
            // An empty method set means the mapping accepts every method.
            if (methods == null || !(methods.isEmpty() || methods.contains(method))) {
                out.add(method + " " + entry);
            }
        }
    }

    /** "{hotelId}" in a controller and "*" in the allowlist are the same one-segment wildcard. */
    private static String normalise(String pattern) {
        return pattern.replaceAll("\\{[^/]+}", "*");
    }

    @LocalServerPort
    private int port;

    @Test
    @SuppressWarnings("unchecked")
    void theChatSocketOpensWithAOneUseTicketInsteadOfAToken() throws Exception {
        // A real customer, signed in the ordinary way.
        String username = "ws_ticket_" + System.nanoTime();
        http.postForEntity(
                "/accounts",
                Map.of("username", username, "password", "ticket-test-pass", "role", "CUSTOMER"),
                Map.class);
        Map<String, Object> login = http.postForObject(
                "/auth/login", Map.of("username", username, "password", "ticket-test-pass"), Map.class);
        String accessToken = (String) ((Map<String, Object>) login.get("data")).get("accessToken");

        // The ticket comes over REST with the Authorization header - the token never enters a URL.
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        Map<String, Object> issued = http.exchange("/ws/ticket", HttpMethod.POST, new HttpEntity<>(headers), Map.class)
                .getBody();
        String ticket = (String) ((Map<String, Object>) issued.get("data")).get("ticket");
        assertThat(ticket).hasSize(43);

        String url = "ws://localhost:" + port + "/booking-app/api/v1/ws/chat?ticket=" + ticket;
        StandardWebSocketClient client = new StandardWebSocketClient();

        WebSocketSession session =
                client.execute(new TextWebSocketHandler(), url).get(10, TimeUnit.SECONDS);
        assertThat(session.isOpen()).isTrue();
        session.close();

        // The same URL again - what anyone reading a proxy log would try - is refused.
        assertThatThrownBy(() -> client.execute(new TextWebSocketHandler(), url).get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void aTicketNeedsASignedInCaller() {
        assertThat(http.postForEntity("/ws/ticket", null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void versionIsPublic() {
        ResponseEntity<String> response = http.getForEntity("/version", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        // No APP_VERSION outside an image built by CI.
        assertThat(response.getBody()).contains("\"version\":\"dev\"");
    }
}
