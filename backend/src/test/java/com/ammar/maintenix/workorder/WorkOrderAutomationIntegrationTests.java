package com.ammar.maintenix.workorder;

import com.ammar.maintenix.auth.JwtService;
import com.ammar.maintenix.property.Property;
import com.ammar.maintenix.property.PropertyRepository;
import com.ammar.maintenix.user.User;
import com.ammar.maintenix.user.UserRepository;
import com.ammar.maintenix.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class WorkOrderAutomationIntegrationTests {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired UserRepository users;
    @Autowired PropertyRepository properties;
    @Autowired WorkOrderRepository orders;
    @Autowired ObjectMapper json;

    User robot, other, admin, tech;
    Property site;
    String body;

    @BeforeEach
    void setup() {
        orders.deleteAll();
        properties.deleteAll();
        users.deleteAll();
        robot = user(UserRole.AUTOMATION);
        other = user(UserRole.AUTOMATION);
        tech = user(UserRole.TECHNICIAN);
        admin = user(UserRole.ADMIN);
        site = properties.save(new Property("Demo", "Gatan 1", "12345", "Test"));
        body = json.writeValueAsString(Map.of("propertyId", site.getId(), "title", "Lamp",
                "description", "Broken", "externalReference", "CASE-1"));
    }

    private User user(UserRole role) {
        return users.save(new User(UUID.randomUUID() + "@example.invalid", "unused", "Demo", "Test", role));
    }

    private String call(User actor, MockHttpServletRequestBuilder request, int expected) throws Exception {
        var response = mvc.perform(request.contentType("application/json")
                .header("Authorization", "Bearer " + jwt.createAccessToken(actor)))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(expected);
        return response.getContentAsString();
    }

    private String create(User actor, String payload, int status) throws Exception {
        return call(actor, post("/api/work-orders").content(payload), status);
    }

    private String path() throws Exception {
        return "/api/work-orders/" + json.readTree(create(robot, body, 201)).get("id").asText();
    }

    private MockHttpServletRequestBuilder assign(String path, User target) {
        return patch(path + "/assign").content(json.writeValueAsString(Map.of("technicianId", target.getId())));
    }

    @Test
    void activePropertiesOnly() throws Exception {
        Property hidden = new Property("Hidden", "Street", "12345", "Test");
        hidden.setActive(false);
        properties.save(hidden);
        assertThat(call(robot, get("/api/properties"), 200)).contains(site.getId().toString()).doesNotContain("Hidden");
        call(robot, get("/api/properties/" + site.getId()), 200);
        call(robot, get("/api/properties/" + hidden.getId()), 403);
        create(robot, body.replace(site.getId().toString(), hidden.getId().toString()), 403);
        assertThat(orders.count()).isZero();
    }

    @Test
    void ownOrdersOnlyAndReferenceScopedToCreator() throws Exception {
        String path = path();
        call(robot, get(path), 200);
        call(other, get(path), 403);
        call(other, assign(path, tech), 403);
        assertThat(call(other, get("/api/work-orders"), 200)).isEqualTo("[]");
        create(other, body, 201);
        assertThat(json.readTree(call(robot, get("/api/work-orders"), 200)).size()).isOne();
        call(robot, assign(path, tech), 200);
        assertThat(orders.findByCreatedById(robot.getId()).getFirst().getAssignedTo().getId()).isEqualTo(tech.getId());
    }

    @Test
    void noAdministrationOrStatusChanges() throws Exception {
        String path = path();
        String props = "/api/properties";
        String members = props + "/" + site.getId() + "/members";
        call(robot, get("/api/users"), 403);
        call(robot, get("/api/users/" + admin.getId()), 403);
        call(robot, post("/api/users").content(json.writeValueAsString(Map.of("email", "new@example.invalid",
                "firstName", "Demo", "lastName", "Test", "password", UUID.randomUUID(), "role", "ADMIN"))), 403);
        call(robot, post(props).content(json.writeValueAsString(Map.of("name", "Demo", "addressLine", "Street",
                "postalCode", "12345", "city", "Demo"))), 403);
        call(robot, get(members), 403);
        call(robot, post(members).content(json.writeValueAsString(Map.of("userId", robot.getId()))), 403);
        call(robot, delete(members + "/" + robot.getId()), 403);
        for (var status : WorkOrderStatus.values()) {
            call(robot, patch(path + "/status").content(json.writeValueAsString(Map.of("status", status))), 403);
        }
    }

    @Test
    void replayAfterManualAssignmentAndStartCannotOverwrite() throws Exception {
        String path = path();
        User replacement = user(UserRole.TECHNICIAN);
        call(robot, assign(path, admin), 400);
        replacement.setActive(false);
        users.save(replacement);
        call(robot, assign(path, replacement), 400);
        replacement.setActive(true);
        users.save(replacement);
        call(admin, assign(path, tech), 200);
        call(robot, assign(path, replacement), 409);
        call(tech, patch(path + "/status").content(json.writeValueAsString(Map.of("status", "IN_PROGRESS"))), 200);
        call(robot, assign(path, replacement), 409);
        assertThat(create(robot, body, 200)).contains("IN_PROGRESS", tech.getId().toString(), "CASE-1");
        create(robot, body.replace("Lamp", "Window"), 409);
        create(robot, body.replace("Broken", "Changed"), 409);
        var changed = json.readTree(body).deepCopy();
        ((tools.jackson.databind.node.ObjectNode) changed).put("priority", "HIGH");
        create(robot, changed.toString(), 409);
        assertThat(orders.count()).isOne();
    }

    @Test
    void referenceRequiredOnlyForAutomation() throws Exception {
        var payload = (tools.jackson.databind.node.ObjectNode) json.readTree(body);
        payload.remove("externalReference");
        create(robot, payload.toString(), 400);
        create(robot, body.replace("CASE-1", "   "), 400);
        create(robot, body.replace("CASE-1", "x".repeat(129)), 400);
        create(admin, payload.toString(), 201);
        create(admin, payload.toString(), 201);
        create(admin, body, 201);
        create(admin, body, 200);
        assertThat(orders.count()).isEqualTo(3);
    }

    @Test
    void simultaneousCreatesReturnSameId() throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<org.springframework.mock.web.MockHttpServletResponse> send = () -> {
                var request = post("/api/work-orders").contentType("application/json").content(body)
                        .header("Authorization", "Bearer " + jwt.createAccessToken(robot));
                barrier.await(10, TimeUnit.SECONDS);
                return mvc.perform(request).andReturn().getResponse();
            };
            var first = pool.submit(send);
            var second = pool.submit(send);
            var a = first.get(20, TimeUnit.SECONDS);
            var b = second.get(20, TimeUnit.SECONDS);
            assertThat(java.util.List.of(a.getStatus(), b.getStatus())).containsExactlyInAnyOrder(201, 200);
            assertThat(json.readTree(a.getContentAsString()).get("id"))
                    .isEqualTo(json.readTree(b.getContentAsString()).get("id"));
            assertThat(orders.count()).isOne();
        }
    }
}
