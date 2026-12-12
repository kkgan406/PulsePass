package com.pulsepass.agent;

import org.springframework.stereotype.Service;

@Service
public class AgentChat {
  private final AgentConversation conversation;
  private final TrustedAnswerAssembler answers;

  public AgentChat(AgentConversation conversation, TrustedAnswerAssembler answers) {
    this.conversation = conversation;
    this.answers = answers;
  }

  public TrustedAnswerAssembler.Answer ask(String question) {
    return answers.assemble(conversation.run(question));
  }
}
