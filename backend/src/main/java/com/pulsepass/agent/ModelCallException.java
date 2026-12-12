package com.pulsepass.agent;

public final class ModelCallException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final String code;

  public ModelCallException(String code) {
    super("模型调用未完成");
    this.code = code;
  }

  public String code() {
    return code;
  }
}
