package com.pulsepass.agent;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AgentExecutionGate implements AutoCloseable {
  public enum Reason {
    TIMEOUT,
    BUSY,
    INTERRUPTED
  }

  public static final class Stopped extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final Reason reason;

    Stopped(Reason reason) {
      super("Agent execution stopped");
      this.reason = reason;
    }

    public Reason reason() {
      return reason;
    }
  }

  private final ThreadPoolExecutor executor;
  private final Semaphore slots;

  public AgentExecutionGate() {
    this(4);
  }

  AgentExecutionGate(int workers) {
    if (workers < 1 || workers > 16) throw new IllegalArgumentException("INVALID_AGENT_WORKERS");
    slots = new Semaphore(workers);
    executor =
        new ThreadPoolExecutor(
            workers,
            workers,
            30,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(workers),
            Thread.ofVirtual().name("pulsepass-agent-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());
    executor.allowCoreThreadTimeOut(true);
  }

  public <T> T call(Callable<T> action, Duration budget) {
    if (Thread.currentThread().isInterrupted()) throw new Stopped(Reason.INTERRUPTED);
    if (budget == null || budget.isZero() || budget.isNegative()) throw new Stopped(Reason.TIMEOUT);
    long nanos = budget.toNanos();
    long start = System.nanoTime();
    if (!slots.tryAcquire()) throw new Stopped(Reason.BUSY);
    var released = new AtomicBoolean();
    Runnable release =
        () -> {
          if (released.compareAndSet(false, true)) slots.release();
        };
    var identity = SecurityContextHolder.getContext().getAuthentication();
    var task =
        new FutureTask<T>(
            () -> {
              var context = SecurityContextHolder.createEmptyContext();
              context.setAuthentication(identity);
              SecurityContextHolder.setContext(context);
              try {
                return action.call();
              } finally {
                SecurityContextHolder.clearContext();
                release.run();
              }
            }) {
          @Override
          public void run() {
            try {
              super.run();
            } finally {
              release.run();
            }
          }
        };
    try {
      executor.execute(task);
      long remaining = nanos - (System.nanoTime() - start);
      if (remaining <= 0) throw new TimeoutException();
      T result = task.get(remaining, TimeUnit.NANOSECONDS);
      if (System.nanoTime() - start >= nanos) throw new TimeoutException();
      return result;
    } catch (RejectedExecutionException full) {
      release.run();
      throw new Stopped(Reason.BUSY);
    } catch (TimeoutException timeout) {
      throw new Stopped(Reason.TIMEOUT);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new Stopped(Reason.INTERRUPTED);
    } catch (ExecutionException failure) {
      if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
      if (failure.getCause() instanceof Error error) throw error;
      throw new IllegalStateException("AGENT_TASK_FAILED");
    } finally {
      if (!task.isDone()) task.cancel(true);
      if (executor.remove(task)) release.run();
    }
  }

  @Override
  public void close() {
    for (var task : executor.shutdownNow()) {
      if (task instanceof FutureTask<?> future) {
        future.cancel(true);
        future.run();
      }
    }
  }
}
