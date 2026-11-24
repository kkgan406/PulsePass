package com.pulsepass;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SchemaConstraintsIT {
    private static String url;
    private static String user;
    private static String password;
    private Connection db;
    private long user1, user2, activity1, activity2, ticket1, ticket2;

    @BeforeAll
    static void migrateIsolatedDatabase() throws SQLException {
        url = System.getenv("TEST_DB_URL");
        user = System.getenv("TEST_DB_USERNAME");
        password = System.getenv("TEST_DB_PASSWORD");
        assertNotNull(url, "Set TEST_DB_URL to the isolated pulsepass_test database");
        assertTrue(url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?"), "Only a local pulsepass_test database is permitted");
        assertNotNull(user, "Set TEST_DB_USERNAME");
        assertNotNull(password, "Set TEST_DB_PASSWORD");
        try (Connection check = DriverManager.getConnection(url, user, password);
             Statement statement = check.createStatement();
             ResultSet result = statement.executeQuery("SELECT DATABASE(), VERSION()")) {
            assertTrue(result.next());
            assertEquals("pulsepass_test", result.getString(1));
            assertTrue(result.getString(2).startsWith("8.4.7"), "Tests require MySQL 8.4.7");
        }
        Flyway.configure().dataSource(url, user, password).load().migrate();
        Flyway.configure().dataSource(url, user, password).load().validate();
    }

    @BeforeEach
    void setUp() throws SQLException {
        db = DriverManager.getConnection(url, user, password);
        db.setAutoCommit(false);
        user1 = insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))");
        user2 = insert("INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))");
        activity1 = activity("A");
        activity2 = activity("B");
        ticket1 = ticket(activity1, "A1");
        ticket2 = ticket(activity2, "B1");
    }

    @AfterEach
    void rollback() throws SQLException {
        if (db != null) {
            try { db.rollback(); } finally { db.close(); }
        }
    }

    private long insert(String sql, Object... args) throws SQLException {
        try (PreparedStatement s = db.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            assertEquals(1, s.executeUpdate());
            try (ResultSet keys = s.getGeneratedKeys()) { assertTrue(keys.next()); return keys.getLong(1); }
        }
    }

    private int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement s = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            return s.executeUpdate();
        }
    }

    private long scalar(String sql, Object... args) throws SQLException {
        try (PreparedStatement s = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
            try (ResultSet rs = s.executeQuery()) { assertTrue(rs.next()); return rs.getLong(1); }
        }
    }

    private void rejects(int code, String constraint, SqlOperation action) {
        SQLException error = assertThrows(SQLException.class, action::run);
        assertEquals(code, error.getErrorCode(), error.getMessage());
        if (constraint != null) assertTrue(error.getMessage().contains(constraint), error.getMessage());
    }

    @FunctionalInterface interface SqlOperation { void run() throws SQLException; }
    private long activity(String name) throws SQLException {
        return insert("INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?, '2030-02-01','2030-01-01','2030-01-31','ON_SALE')", name);
    }
    private long ticket(long activity, String name) throws SQLException {
        return insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,?,10.00,'ON_SALE')", activity, name);
    }
    private long inventory(long ticket, int total, int available) throws SQLException {
        return insert("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)", ticket, total, available);
    }
    private long order(long userId, long activityId, long ticketId, String status) throws SQLException {
        return insert("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,10.00,?,UTC_TIMESTAMP(3))", userId, activityId, ticketId, status);
    }

    @Test void migrationAndSchemaMetadata() throws SQLException {
        assertEquals(1, scalar("SELECT COUNT(*) FROM flyway_schema_history WHERE version='1' AND success=1"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM flyway_schema_history WHERE version='2' AND success=1"));
        assertEquals(5, scalar("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name IN ('users','activities','ticket_types','inventories','orders') AND engine='InnoDB'"));
        assertEquals(1, scalar("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='orders' AND column_name='active_order_marker' AND extra LIKE '%STORED GENERATED%'"));
        assertEquals(2, scalar("SELECT COUNT(*) FROM information_schema.key_column_usage WHERE constraint_schema=DATABASE() AND constraint_name='fk_order_ticket_activity'"));
        assertEquals(3, scalar("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='orders' AND index_name='uq_order_active' AND non_unique=0"));
        assertEquals(13, scalar("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND constraint_type='CHECK'"));
    }

    @Test void inventoryBoundsAndConditionalDecrement() throws SQLException {
        inventory(ticket1, 1, 1);
        assertEquals(1, update("UPDATE inventories SET available=available-1 WHERE ticket_type_id=? AND available>0", ticket1));
        assertEquals(0, update("UPDATE inventories SET available=available-1 WHERE ticket_type_id=? AND available>0", ticket1));
        assertEquals(0, scalar("SELECT available FROM inventories WHERE ticket_type_id=?", ticket1));
        inventory(ticket2, 0, 0);
    }

    @Test void inventoryRejectsBadValuesAndDuplicate() throws SQLException {
        // Negative total also makes available <= total impossible; either CHECK may fire first.
        rejects(3819, null, () -> inventory(ticket1, -1, 0));
        rejects(3819, "ck_inventory_available", () -> inventory(ticket1, 1, -1));
        rejects(3819, "ck_inventory_available", () -> inventory(ticket1, 1, 2));
        rejects(1452, "fk_inventory_ticket", () -> inventory(999999999, 1, 1));
        inventory(ticket1, 1, 1);
        rejects(1062, "uq_inventory_ticket", () -> inventory(ticket1, 1, 1));
    }

    @Test void confirmedUniquenessAndCancellationHistory() throws SQLException {
        long first = order(user1, activity1, ticket1, "CONFIRMED");
        assertEquals(1, scalar("SELECT active_order_marker FROM orders WHERE id=?", first));
        rejects(1062, "uq_order_active", () -> order(user1, activity1, ticket1, "CONFIRMED"));
        assertEquals(1, update("UPDATE orders SET status='CANCELLED' WHERE id=?", first));
        order(user1, activity1, ticket1, "CANCELLED");
        order(user1, activity1, ticket1, "CONFIRMED");
        order(user1, activity2, ticket2, "CONFIRMED");
        order(user2, activity1, ticket1, "CONFIRMED");
        assertEquals(2, scalar("SELECT COUNT(*) FROM orders WHERE user_id=? AND activity_id=? AND active_order_marker IS NULL", user1, activity1));
    }

    @Test void invalidStatusAndGeneratedColumnRejected() {
        rejects(3819, "ck_order_status", () -> order(user1, activity1, ticket1, "PENDING"));
        rejects(3819, "ck_order_status", () -> order(user1, activity1, ticket1, "confirmed"));
        rejects(3819, "ck_order_status", () -> order(user1, activity1, ticket1, "CONFIRMED "));
        rejects(3105, "active_order_marker", () -> update("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,active_order_marker,created_at) VALUES (?,?,?,10,'CONFIRMED',1,UTC_TIMESTAMP(3))", user1, activity1, ticket1));
    }

    @Test void orderForeignKeysAndRestrictDeletes() throws SQLException {
        order(user1, activity1, ticket1, "CONFIRMED");
        rejects(1452, "fk_order_ticket_activity", () -> order(user2, activity1, ticket2, "CONFIRMED"));
        rejects(1452, "fk_order_user", () -> order(999999999, activity1, ticket1, "CONFIRMED"));
        rejects(1452, "fk_order_ticket_activity", () -> order(user2, activity1, 999999999, "CONFIRMED"));
        rejects(1451, "fk_order_user", () -> update("DELETE FROM users WHERE id=?", user1));
        rejects(1451, null, () -> update("DELETE FROM activities WHERE id=?", activity1));
        rejects(1451, "fk_order_ticket_activity", () -> update("DELETE FROM ticket_types WHERE id=?", ticket1));
    }

    @Test void priceStatusAndSaleWindowChecks() throws SQLException {
        rejects(3819, "ck_ticket_price", () -> insert("INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'bad',-1,'ON_SALE')", activity1));
        rejects(3819, "ck_ticket_status", () -> update("UPDATE ticket_types SET status='BAD' WHERE id=?", ticket1));
        rejects(3819, "ck_activity_status", () -> update("UPDATE activities SET status='BAD' WHERE id=?", activity1));
        rejects(3819, "ck_activity_sale_window", () -> update("UPDATE activities SET sale_ends_at=sale_starts_at WHERE id=?", activity1));
        rejects(3819, "ck_order_price", () -> insert("INSERT INTO orders(user_id,activity_id,ticket_type_id,price_snapshot,status,created_at) VALUES (?,?,?,-1,'CONFIRMED',UTC_TIMESTAMP(3))", user1, activity1, ticket1));
    }
}
