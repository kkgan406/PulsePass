package com.pulsepass.agent;

public final class ToolCallException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final String code;

  public ToolCallException(String code) {
    super("工具名称或参数不合法");
    this.code = code;
  }

  public String code() {
    return code;
  }
}
