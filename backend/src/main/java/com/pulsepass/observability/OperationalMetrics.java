package com.pulsepass.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Process-local observations, not authoritative database totals. No dynamic labels. */
@Component
public final class OperationalMetrics {
    public enum Purchase { CREATED, REPLAY, RECOVERED, SOLD_OUT, ACTIVE_ORDER, KEY_CONFLICT, UNKNOWN, OTHER_BUSINESS, SYSTEM_ERROR }
    public enum Cancellation { SUCCESS, ALREADY_CANCELLED, FORBIDDEN, NOT_FOUND, DB_ERROR, UNKNOWN, OTHER }
    public enum Security { LOGIN_SUCCESS, LOGIN_FAILURE, AUTHENTICATION_REJECTED, AUTHORIZATION_REJECTED }
    public enum Database { DEADLOCK_OBSERVED, LOCK_TIMEOUT_OBSERVED, ROLLBACK_RETRY, OUTCOME_UNCERTAIN, OTHER_ERROR }
    private final EnumMap<Purchase,Counter> purchases=new EnumMap<>(Purchase.class);
    private final EnumMap<Cancellation,Counter> cancellations=new EnumMap<>(Cancellation.class);
    private final EnumMap<Security,Counter> security=new EnumMap<>(Security.class);
    private final EnumMap<Database,Counter> database=new EnumMap<>(Database.class);
    private final Counter attempts;
    public OperationalMetrics(MeterRegistry registry) {
        attempts=registry.counter("pulsepass.purchase.attempts");
        for(var x:Purchase.values())purchases.put(x,registry.counter("pulsepass.purchase.results","result",label(x)));
        for(var x:Cancellation.values())cancellations.put(x,registry.counter("pulsepass.cancellation.results","result",label(x)));
        for(var x:Security.values())security.put(x,registry.counter("pulsepass.security.events","result",label(x)));
        for(var x:Database.values())database.put(x,registry.counter("pulsepass.database.events","kind",label(x)));
    }
    private static String label(Enum<?> x){return x.name().toLowerCase(Locale.ROOT);}
    private static void increment(Counter c){try{c.increment();}catch(RuntimeException ignored){/* Observations never decide a transaction. */}}
    public void purchaseAttempt(){increment(attempts);}
    public void purchase(Purchase result){increment(purchases.get(result));}
    public void cancellation(Cancellation result){increment(cancellations.get(result));}
    public void security(Security result){increment(security.get(result));}
    public void database(Database kind){increment(database.get(kind));}
}
