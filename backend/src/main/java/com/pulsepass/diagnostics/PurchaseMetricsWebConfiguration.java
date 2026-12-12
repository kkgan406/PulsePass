package com.pulsepass.diagnostics;

import com.pulsepass.order.PurchaseController;
import com.pulsepass.order.PurchaseExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class PurchaseMetricsWebConfiguration implements WebMvcConfigurer, HandlerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(PurchaseMetricsWebConfiguration.class);
  private static final String MEASUREMENT =
      PurchaseMetricsWebConfiguration.class.getName() + ".measurement";
  private final PurchaseMetrics metrics;

  public PurchaseMetricsWebConfiguration(PurchaseMetrics metrics) {
    this.metrics = metrics;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(this);
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    // Security filters have already authorized USER and checked CSRF; argument parsing is next.
    if (handler instanceof HandlerMethod method
        && PurchaseController.class.isAssignableFrom(method.getBeanType())
        && "POST".equals(request.getMethod())) {
      request.setAttribute(MEASUREMENT, metrics.start());
      var requestId = UUID.randomUUID().toString();
      request.setAttribute(PurchaseExceptionHandler.REQUEST_ID_ATTRIBUTE, requestId);
      response.setHeader("X-Request-Id", requestId);
    }
    return true;
  }

  @Override
  public void afterCompletion(
      HttpServletRequest request, HttpServletResponse response, Object handler, Exception failure) {
    if (!(request.getAttribute(MEASUREMENT) instanceof PurchaseMetrics.Measurement measurement))
      return;
    request.removeAttribute(MEASUREMENT);
    var outcome = PurchaseMetrics.Outcome.SYSTEM_FAILURE;
    if (failure == null) {
      int status = response.getStatus();
      if (status == 201) outcome = PurchaseMetrics.Outcome.NEW_ORDER;
      else if (status == 200 && "true".equals(response.getHeader("Idempotency-Replayed")))
        outcome = PurchaseMetrics.Outcome.REPLAY;
      else if (status == 409
          && "REQUEST_IN_PROGRESS"
              .equals(request.getAttribute(PurchaseExceptionHandler.ERROR_CODE_ATTRIBUTE)))
        outcome = PurchaseMetrics.Outcome.IN_PROGRESS;
      else if (status >= 400 && status < 500) outcome = PurchaseMetrics.Outcome.BUSINESS_REJECTION;
    }
    measurement.complete(
        outcome, (String) request.getAttribute(PurchaseExceptionHandler.ERROR_CODE_ATTRIBUTE));
    LOG.info(
        "event=purchase_completed requestId={} outcome={} httpStatus={}",
        response.getHeader("X-Request-Id"),
        outcome,
        response.getStatus());
  }
}
