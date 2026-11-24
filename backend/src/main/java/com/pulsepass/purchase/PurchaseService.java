package com.pulsepass.purchase;

import com.pulsepass.common.ApiException;
import com.pulsepass.order.OrderRepository;
import com.pulsepass.order.OrderResponse;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseService {
    private static final Logger log=LoggerFactory.getLogger(PurchaseService.class);
    private final PurchaseRepository purchases;
    private final OrderRepository orders;
    public PurchaseService(PurchaseRepository purchases, OrderRepository orders) { this.purchases=purchases; this.orders=orders; }

    @Transactional(rollbackFor=Exception.class)
    public OrderResponse purchase(PurchaseRequest request) { return purchaseInTransaction(request); }

    /** Caller must already hold the transaction; used by the idempotency coordinator. */
    public OrderResponse purchaseInTransaction(PurchaseRequest request) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Active transaction required");
        long userId=request.userId(), ticketId=request.ticketTypeId();
        if (userId<=0 || ticketId<=0) throw ApiException.badRequest("IDs must be positive");
        if (!purchases.userExists(userId)) throw ApiException.notFound("User not found");
        long activityId=purchases.activityIdForTicket(ticketId).orElseThrow(() -> ApiException.notFound("Ticket type not found"));
        var activity=purchases.lockActivity(activityId).orElseThrow(() -> ApiException.notFound("Activity not found"));
        var ticket=purchases.lockTicket(ticketId).orElseThrow(() -> ApiException.notFound("Ticket type not found"));
        if (ticket.activityId()!=activity.id()) throw ApiException.conflict("Ticket activity changed; retry after checking the result");
        var now=purchases.databaseUtcNow();
        if (!activity.status().equals("ON_SALE") || !ticket.status().equals("ON_SALE")) throw ApiException.conflict("Not on sale");
        if (now.isBefore(activity.saleStartsAt()) || !now.isBefore(activity.saleEndsAt())) throw ApiException.conflict("Outside sale window");
        if (orders.hasConfirmed(userId,activityId)) throw ApiException.conflict("Active order already exists");
        int changed=purchases.decrement(ticketId);
        if (changed==0) {
            if (!purchases.inventoryExists(ticketId)) { log.error("Inventory missing for ticket {}",ticketId); throw new IllegalStateException("Inventory missing"); }
            throw ApiException.conflict("Sold out");
        }
        if (changed!=1) throw new IllegalStateException("Unexpected inventory update count");
        long orderId;
        try { orderId=orders.insert(userId,activityId,ticketId,ticket.price()); }
        catch (DuplicateKeyException e) {
            if (Objects.toString(e.getMostSpecificCause().getMessage(),"").contains("uq_order_active")) throw ApiException.conflict("Active order already exists");
            throw e;
        }
        return orders.find(orderId).orElseThrow(() -> new IllegalStateException("Inserted order missing"));
    }
}
