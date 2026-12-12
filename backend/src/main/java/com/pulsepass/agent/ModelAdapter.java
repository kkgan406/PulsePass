package com.pulsepass.agent;

import java.time.Duration;
import java.util.List;

public interface ModelAdapter {
  enum Mode {
    REAL,
    MOCK
  }

  record ToolCall(String id, String name, String arguments) {}

  record Message(String role, String content, List<ToolCall> toolCalls, String toolCallId) {
    public Message {
      toolCalls = List.copyOf(toolCalls);
    }

    public static Message user(String text) {
      return new Message("user", text, List.of(), null);
    }

    public static Message assistant(Turn turn) {
      return new Message("assistant", turn.content(), turn.toolCalls(), null);
    }

    public static Message tool(String id, String result) {
      return new Message("tool", result, List.of(), id);
    }
  }

  record Turn(String content, List<ToolCall> toolCalls) {
    public Turn {
      toolCalls = List.copyOf(toolCalls);
    }
  }

  Mode mode();

  Turn complete(List<Message> messages, Duration budget);
}
