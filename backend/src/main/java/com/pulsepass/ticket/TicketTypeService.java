package com.pulsepass.ticket;

import com.pulsepass.activity.ActivityService;
import com.pulsepass.common.ApiException;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TicketTypeService {
    private final ActivityService activities;
    private final TicketTypeRepository tickets;
    private final InventoryRepository inventories;
    public TicketTypeService(ActivityService activities, TicketTypeRepository tickets, InventoryRepository inventories) {
        this.activities=activities; this.tickets=tickets; this.inventories=inventories;
    }
    @Transactional
    public TicketDto.View create(long activityId, TicketDto.Create input) {
        var activity=activities.get(activityId);
        if (activity.status().equals("CLOSED")) throw ApiException.conflict("Closed activity cannot accept ticket types");
        long id;
        try { id=tickets.insert(activityId,input); }
        catch (DuplicateKeyException e) {
            if (e.getMostSpecificCause().getMessage().contains("uq_ticket_activity_name")) throw ApiException.conflict("Ticket name already exists for activity");
            throw e;
        }
        inventories.insert(id,Math.toIntExact(input.initialStock()));
        return get(id);
    }
    public TicketDto.View get(long id) {
        if (id<=0) throw ApiException.badRequest("ID must be positive");
        return tickets.find(id).orElseThrow(() -> ApiException.notFound("Ticket type not found"));
    }
    public List<TicketDto.View> list(long activityId) { activities.get(activityId); return tickets.list(activityId); }
}
