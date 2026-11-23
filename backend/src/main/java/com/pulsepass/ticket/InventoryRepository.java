package com.pulsepass.ticket;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryRepository {
    private final JdbcTemplate jdbc;
    public InventoryRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public void insert(long ticketId, int stock) {
        jdbc.update("INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)",ticketId,stock,stock);
    }
}
