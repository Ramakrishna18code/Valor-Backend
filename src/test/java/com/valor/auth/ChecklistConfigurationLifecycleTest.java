package com.valor.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:checklist_lifecycle;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChecklistConfigurationLifecycleTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepo users;
    @Autowired CustomerRepo customers;
    @Autowired TechRepo technicians;
    @Autowired JwtService jwt;
    @Autowired AuthService auth;
    @Autowired JdbcTemplate db;

    record Fixture(User admin, User customer, User technician, long requestId, long technicianProfileId) {}

    private User user(Role role) {
        User u = new User();
        u.setEmail(UUID.randomUUID() + "@example.test");
        u.setRole(role);
        return users.saveAndFlush(u);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, User actor, Object body, int expected) throws Exception {
        if (actor != null) {
            String token = actor.getRole() == Role.SUPER_ADMIN ? auth.session(actor)[0] : jwt.issue(actor);
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        var result = mvc.perform(request).andReturn();
        String text = result.getResponse().getContentAsString();
        assertEquals(expected, result.getResponse().getStatus(), text);
        return json.readTree(text).path("data");
    }

    private Fixture fixture() throws Exception {
        User admin = user(Role.ADMIN), customer = user(Role.CUSTOMER), technician = user(Role.TECHNICIAN);
        CustomerProfile profile = new CustomerProfile();
        profile.setUser(customer);
        profile.setFullName("Checklist lifecycle customer");
        customers.saveAndFlush(profile);
        TechnicianProfile tech = new TechnicianProfile();
        tech.user = technician;
        technicians.saveAndFlush(tech);
        long building = call(post("/api/v1/buildings"), admin,
                Map.of("customerProfileId", profile.getId(), "buildingName", "Lifecycle Tower", "latitude", 17.385044, "longitude", 78.486671), 200).get("id").asLong();
        long lift = call(post("/api/v1/lifts"), admin, Map.of("buildingId", building, "name", "Lifecycle Lift"), 200).get("id").asLong();
        long request = call(post("/api/v1/service-requests"), customer,
                Map.of("liftId", lift, "title", "Checklist issue", "description", "Lifecycle test", "serviceType", "BREAKDOWN"), 200)
                .at("/request/id").asLong();
        return new Fixture(admin, customer, technician, request, tech.id);
    }

    private long template(Fixture f, String name) throws Exception {
        return call(post("/api/v1/admin/checklist-templates"), f.admin,
                Map.of("name", name, "active", true, "serviceTypes", List.of("BREAKDOWN")), 200).get("id").asLong();
    }

    private long item(Fixture f, long template, String label, boolean required) throws Exception {
        return call(post("/api/v1/admin/checklist-templates/" + template + "/items"), f.admin,
                Map.of("label", label, "required", required, "inputType", "CHECKBOX"), 200).get("id").asLong();
    }

    private void assign(Fixture f) throws Exception {
        call(post("/api/v1/service-requests/" + f.requestId + "/assignments"), f.admin,
                Map.of("technicianProfileId", f.technicianProfileId), 200);
    }

    @Test void newRequestStartsNotConfiguredAndAdminCanSelectItems() throws Exception {
        Fixture f = fixture();
        JsonNode configuration = call(get("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.admin, null, 200);
        assertEquals(f.requestId, configuration.get("serviceRequestId").asLong());
        assertEquals("NOT_CONFIGURED", configuration.get("state").asText());
        assertFalse(configuration.get("locked").asBoolean());
        assertEquals(0, db.queryForObject("select count(*) from service_request_checklist_configurations where service_request_id=?", Integer.class, f.requestId));
        JsonNode initial = call(get("/api/v1/admin/checklists/" + f.requestId), f.admin, null, 200);
        assertEquals("NOT_CONFIGURED", initial.get("configurationState").asText());
        long t = template(f, "Lifecycle catalogue");
        long i = item(f, t, "Safety check", true);
        JsonNode saved = call(put("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.admin, Map.of("itemIds", List.of(i)), 200);
        assertEquals("CONFIGURED", saved.get("state").asText());
        assertEquals(1, db.queryForObject("select count(*) from service_request_checklist_configurations where service_request_id=?", Integer.class, f.requestId));
    }

    @Test void configuredItemsInitializeOnlySelectedAndThenLock() throws Exception {
        Fixture f = fixture(); assign(f);
        long t = template(f, "Selected catalogue");
        long selected = item(f, t, "Selected", true);
        item(f, t, "Not selected", false);
        call(put("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.admin, Map.of("itemIds", List.of(selected)), 200);
        JsonNode checklist = call(get("/api/v1/technician/me/jobs/" + f.requestId + "/checklist"), f.technician, null, 200);
        assertEquals("INITIALIZED", checklist.get("configurationState").asText());
        assertEquals(1, checklist.get("items").size());
        assertEquals(selected, checklist.get("items").get(0).get("id").asLong());
        call(put("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.admin, Map.of("itemIds", List.of()), 409);
        assertEquals(1, db.queryForObject("select count(*) from job_checklists where service_request_id=?", Integer.class, f.requestId));
    }

    @Test void emptySelectionIsExplicitAndDoesNotFallback() throws Exception {
        Fixture f = fixture(); assign(f);
        long t = template(f, "Empty catalogue test"); item(f, t, "Default item", true);
        JsonNode saved = call(put("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.admin, Map.of("itemIds", List.of()), 200);
        assertEquals("CONFIGURED_EMPTY", saved.get("state").asText());
        JsonNode checklist = call(get("/api/v1/technician/me/jobs/" + f.requestId + "/checklist"), f.technician, null, 200);
        assertEquals("INITIALIZED", checklist.get("configurationState").asText());
        assertEquals(0, checklist.get("items").size());
    }

    @Test void independentRequestsAndNewestTemplateResolutionRemainScoped() throws Exception {
        Fixture first = fixture(), second = fixture();
        long firstTemplate = template(first, "First catalogue");
        long secondTemplate = template(second, "Second catalogue");
        long firstItem = item(first, firstTemplate, "First item", false);
        long secondItem = item(second, secondTemplate, "Second item", false);
        call(put("/api/v1/admin/service-requests/" + first.requestId + "/checklist-configuration"), first.admin, Map.of("itemIds", List.of(firstItem)), 200);
        call(put("/api/v1/admin/service-requests/" + second.requestId + "/checklist-configuration"), second.admin, Map.of("itemIds", List.of(secondItem)), 200);
        assertEquals(String.valueOf(firstItem), db.queryForObject("select selected_item_ids from service_request_checklist_configurations where service_request_id=?", String.class, first.requestId));
        assertEquals(String.valueOf(secondItem), db.queryForObject("select selected_item_ids from service_request_checklist_configurations where service_request_id=?", String.class, second.requestId));
    }

    @Test void historicalRequestWithoutConfigurationRetainsLegacyFallback() throws Exception {
        Fixture f = fixture(); assign(f);
        db.update("delete from service_request_checklist_configurations where service_request_id=?", f.requestId);
        long t = template(f, "Historical catalogue");
        long i = item(f, t, "Historical item", true);
        JsonNode checklist = call(get("/api/v1/technician/me/jobs/" + f.requestId + "/checklist"), f.technician, null, 200);
        assertEquals(1, checklist.get("items").size());
        assertEquals(i, checklist.get("items").get(0).get("id").asLong());
    }

    @Test void checklistConfigurationIsAdminOnlyAndSuperAdminIsAllowed() throws Exception {
        Fixture f = fixture();
        long t = template(f, "Authorization catalogue");
        long i = item(f, t, "Authorization item", false);
        call(put("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), user(Role.SUPER_ADMIN), Map.of("itemIds", List.of(i)), 200);
        call(get("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.customer, null, 403);
        call(get("/api/v1/admin/service-requests/" + f.requestId + "/checklist-configuration"), f.technician, null, 403);
    }
}
