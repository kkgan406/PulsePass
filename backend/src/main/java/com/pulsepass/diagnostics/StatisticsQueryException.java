package com.pulsepass.diagnostics;

public final class StatisticsQueryException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public StatisticsQueryException() {
    super("统计筛选或分页参数不合法");
  }
}
