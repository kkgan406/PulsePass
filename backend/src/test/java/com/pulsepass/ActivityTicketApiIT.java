package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.ticket.InventoryRepository;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc(addFilters=false)
@Transactional
class ActivityTicketApiIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws Exception {
        String url=System.getenv("TEST_DB_URL"), user=System.getenv("TEST_DB_USERNAME"), password=System.getenv("TEST_DB_PASSWORD");
        if (url == null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?") || user == null || password == null)
            throw new IllegalStateException("Set TEST_DB_URL/USERNAME/PASSWORD for isolated local pulsepass_test");
        try (var c=DriverManager.getConnection(url,user,password); var s=c.createStatement(); var r=s.executeQuery("SELECT DATABASE(),VERSION()")) {
            if (!r.next() || !"pulsepass_test".equals(r.getString(1)) || !r.getString(2).startsWith("8.4.7")) throw new IllegalStateException("Unexpected test database");
        }
        properties.add("spring.datasource.url",()->url); properties.add("spring.datasource.username",()->user); properties.add("spring.datasource.password",()->password);
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @SpyBean InventoryRepository inventories;
    @AfterEach void resetSpy() { reset(inventories); }

    private static final String ACTIVITY="""
        {"name":"Festival","startsAt":"2030-02-01T08:00:00.123+08:00","saleStartsAt":"2030-01-01T08:00:00+08:00","saleEndsAt":"2030-01-31T08:00:00+08:00","status":"DRAFT"}
        """;
    private static final String TICKET="""
        {"name":"Regular","price":199.50,"initialStock":10,"status":"ON_SALE"}
        """;
    private long activity(String body) throws Exception {
        var r=mvc.perform(post("/api/v1/activities").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("id").asLong();
    }
    private long ticket(long activity, String body) throws Exception {
        var r=mvc.perform(post("/api/v1/activities/{id}/ticket-types",activity).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test void activityCreateGetAndUtcStorage() throws Exception {
        long id=activity(ACTIVITY);
        mvc.perform(get("/api/v1/activities/{id}",id)).andExpect(status().isOk()).andExpect(jsonPath("$.startsAt").value("2030-02-01T00:00:00.123Z"));
        assertEquals(LocalDateTime.parse("2030-02-01T00:00:00.123"),jdbc.queryForObject("SELECT starts_at FROM activities WHERE id=?",LocalDateTime.class,id));
        mvc.perform(get("/api/v1/activities/{id}",Long.MAX_VALUE)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/activities/0")).andExpect(status().isBadRequest());
    }
    @Test void activityValidation() throws Exception {
        for(String body : new String[]{ACTIVITY.replace("Festival","  "),ACTIVITY.replace("2030-01-31T08:00:00+08:00","2029-12-31T08:00:00+08:00"),ACTIVITY.replace("DRAFT","BAD"),ACTIVITY.replace(".123+08:00",".1234+08:00")})
            mvc.perform(post("/api/v1/activities").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
    }
    @Test void paginationAndBounds() throws Exception {
        int existing=jdbc.queryForObject("SELECT COUNT(*) FROM activities",Integer.class);
        long first=activity(ACTIVITY), second=activity(ACTIVITY.replace("Festival","Another"));
        mvc.perform(get("/api/v1/activities").param("page",Integer.toString(existing)).param("pageSize","1")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(first));
        mvc.perform(get("/api/v1/activities").param("page",Integer.toString(existing+1)).param("pageSize","1")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(second));
        for(String size : new String[]{"0","101","-1"}) mvc.perform(get("/api/v1/activities").param("pageSize",size)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/activities").param("page","-1")).andExpect(status().isBadRequest());
    }
    @Test void ticketCreateReadListAndDuplicate() throws Exception {
        long a=activity(ACTIVITY), t=ticket(a,TICKET);
        assertEquals(10,jdbc.queryForObject("SELECT total FROM inventories WHERE ticket_type_id=?",Integer.class,t));
        assertEquals(10,jdbc.queryForObject("SELECT available FROM inventories WHERE ticket_type_id=?",Integer.class,t));
        mvc.perform(get("/api/v1/ticket-types/{id}",t)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(10));
        mvc.perform(get("/api/v1/activities/{id}/ticket-types",a)).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(t));
        mvc.perform(post("/api/v1/activities/{id}/ticket-types",a).contentType(MediaType.APPLICATION_JSON).content(TICKET)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/ticket-types/{id}",Long.MAX_VALUE)).andExpect(status().isNotFound());
    }
    @Test void ticketValidationAndActivityState() throws Exception {
        long a=activity(ACTIVITY), closed=activity(ACTIVITY.replace("DRAFT","CLOSED"));
        for(String body : new String[]{TICKET.replace("199.50","-0.01"),TICKET.replace("199.50","100000000.00"),TICKET.replace("199.50","1.001"),TICKET.replace("\"initialStock\":10","\"initialStock\":-1"),TICKET.replace("\"initialStock\":10","\"initialStock\":2147483648"),TICKET.replace("\"initialStock\":10","\"initialStock\":1.5"),TICKET.replace("Regular","   ")})
            mvc.perform(post("/api/v1/activities/{id}/ticket-types",a).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/activities/{id}/ticket-types",Long.MAX_VALUE).contentType(MediaType.APPLICATION_JSON).content(TICKET)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/activities/{id}/ticket-types",Long.MAX_VALUE)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/activities/{id}/ticket-types",closed).contentType(MediaType.APPLICATION_JSON).content(TICKET)).andExpect(status().isConflict());
    }
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void inventoryFailureRollsBackActualTicketInsert() throws Exception {
        long a=activity(ACTIVITY.replace("Festival","RollbackFixture"));
        try {
            long existing=ticket(a,TICKET);
            doAnswer(invocation -> {
                long id=invocation.getArgument(0);
                assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ticket_types WHERE id=?",Integer.class,id));
                jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,1,2)",id);
                return null;
            }).when(inventories).insert(anyLong(),anyInt());
            mvc.perform(post("/api/v1/activities/{id}/ticket-types",a).contentType(MediaType.APPLICATION_JSON).content(TICKET.replace("Regular","Failing")))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.error").value("Internal server error"));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM ticket_types WHERE activity_id=? AND name='Failing'",Integer.class,a));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ticket_types WHERE activity_id=?",Integer.class,a));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM inventories WHERE ticket_type_id=? AND total=10 AND available=10",Integer.class,existing));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM ticket_types t LEFT JOIN inventories i ON i.ticket_type_id=t.id WHERE t.activity_id=? AND i.id IS NULL",Integer.class,a));
        } finally {
            jdbc.update("DELETE i FROM inventories i JOIN ticket_types t ON i.ticket_type_id=t.id WHERE t.activity_id=?",a);
            jdbc.update("DELETE FROM ticket_types WHERE activity_id=?",a);
            jdbc.update("DELETE FROM activities WHERE id=?",a);
        }
    }
}
