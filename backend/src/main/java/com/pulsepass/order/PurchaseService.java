package com.pulsepass.order;

import com.pulsepass.order.domain.IdempotencyKey;
import com.pulsepass.order.domain.PurchaseRequest;
import com.pulsepass.order.domain.PurchaseRuleViolation;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;

@Service
public class PurchaseService {
  private final IdempotencyBindingService bindings;
  private final PurchaseTransaction transactions;

  public PurchaseService(IdempotencyBindingService bindings, PurchaseTransaction transactions) {
    this.bindings = bindings;
    this.transactions = transactions;
  }

  public PurchaseTransaction.Outcome purchase(
      long userId, IdempotencyKey key, PurchaseRequest request) {
    // No encompassing transaction: a business rejection must not erase the parameter binding.
    try {
      bindings.bind(userId, key, request);
      return transactions.execute(userId, key, request);
    } catch (CannotAcquireLockException
        | QueryTimeoutException
        | TransactionTimedOutException busy) {
      throw new PurchaseRuleViolation("REQUEST_IN_PROGRESS", "请求暂时繁忙，请保留原 Key 重试");
    }
  }
}
