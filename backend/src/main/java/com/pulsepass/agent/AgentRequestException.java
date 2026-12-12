package com.pulsepass.agent;

final class AgentRequestException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  private final int status;
  private final String code;

  AgentRequestException(int status, String code) {
    super("Agent 请求不合法");
    this.status = status;
    this.code = code;
  }

  int status() {
    return status;
  }

  String code() {
    return code;
  }
}
