package com.pulsepass.order;

import com.pulsepass.common.ApiException;
import com.pulsepass.purchase.PurchaseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CancellationService {
    private static final Logger log=LoggerFactory.getLogger(CancellationService.class);
    private final OrderRepository orders;
    private final PurchaseRepository purchases;
    private final CancellationRepository cancellations;
    public CancellationService(OrderRepository orders, PurchaseRepository purchases, CancellationRepository cancellations) {
        this.orders=orders; this.purchases=purchases; this.cancellations=cancellations;
    }

    @Transactional(rollbackFor=Exception.class)
    public OrderResponse cancel(long orderId, long userId) {
        if (orderId<=0 || userId<=0) throw ApiException.badRequest("ID must be positive");
        // The initial snapshot only locates rows. All mutable fields are checked again under locks.
        var reference=orders.find(orderId).orElseThrow(() -> ApiException.notFound("Order not found"));
        if (reference.userId()!=userId) throw new ApiException(HttpStatus.FORBIDDEN,"ORDER_FORBIDDEN");
        var startsAt=cancellations.lockActivityStart(reference.activityId()).orElseThrow(() -> new IllegalStateException("Order activity missing"));
        var ticket=purchases.lockTicket(reference.ticketTypeId()).orElseThrow(() -> new IllegalStateException("Order ticket missing"));
        var inventory=cancellations.lockInventory(reference.ticketTypeId());
        var order=cancellations.lockOrder(orderId).orElseThrow(() -> ApiException.notFound("Order not found"));
        if (order.userId()!=userId) throw new ApiException(HttpStatus.FORBIDDEN,"ORDER_FORBIDDEN");
        if (order.activityId()!=reference.activityId() || order.ticketTypeId()!=reference.ticketTypeId() || ticket.activityId()!=order.activityId())
            throw ApiException.conflict("ORDER_STATE_CONFLICT");
        if (order.status().equals("CANCELLED")) throw ApiException.conflict("ORDER_ALREADY_CANCELLED");
        if (!order.status().equals("CONFIRMED")) throw ApiException.conflict("ORDER_STATE_CONFLICT");
        if (!cancellations.databaseUtcNow().isBefore(startsAt)) throw ApiException.conflict("CANCELLATION_DEADLINE_PASSED");
        if (cancellations.cancelConfirmed(orderId)!=1) throw ApiException.conflict("ORDER_STATE_CONFLICT");
        if (inventory.isEmpty()) { log.error("Inventory missing during cancellation, ticket {}",order.ticketTypeId()); throw new IllegalStateException("Inventory missing"); }
        int updated=cancellations.restoreInventory(order.ticketTypeId());
        if (updated!=1) {
            if (updated==0 && inventory.get().available()>=inventory.get().total()) {
                log.error("Inventory already at capacity during cancellation, ticket {}",order.ticketTypeId());
                throw new IllegalStateException("Inventory already at capacity");
            }
            log.error("Inconsistent inventory restoration for ticket {}, locked total={}, available={}, affected={}",order.ticketTypeId(),inventory.get().total(),inventory.get().available(),updated);
            throw new IllegalStateException("Inconsistent inventory restoration");
        }
        return orders.find(orderId).orElseThrow(() -> new IllegalStateException("Order missing after cancellation"));
    }
}
