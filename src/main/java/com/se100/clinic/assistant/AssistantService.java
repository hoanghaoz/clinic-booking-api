package com.se100.clinic.assistant;

import com.se100.clinic.assistant.AssistantDtos.ChatMessage;
import com.se100.clinic.assistant.AssistantDtos.ChatReply;
import com.se100.clinic.assistant.AssistantDtos.ChatRequest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AssistantService {
  // The rules name exactly what the tools can look up; the model must not state anything else.
  private static final String RULES = AssistantRule.generatePrompt();
  private static final String GUEST_RULE =
      "- The user is not signed in: prices are the standard ones, and tapping a card asks them to"
          + " sign in before booking.\n";

  private final ModelChain models;
  private final Object[] tools;
  private final AssistantRateLimiter limiter;
  private final ZoneId zone;

  AssistantService(
      ModelChain models,
      List<AssistantTool> tools,
      AssistantRateLimiter limiter,
      @Value("${app.timezone}") String timezone) {
    this.models = models;
    this.limiter = limiter;
    this.tools = tools.toArray();
    this.zone = ZoneId.of(timezone);
  }

  private static Message toModelMessage(ChatMessage message) {
    return switch (message.role()) {
      case USER -> new UserMessage(message.content());
      case ASSISTANT -> new AssistantMessage(message.content());
    };
  }

  // Numbers only, never the conversation. The totals cover every step of the tool loop.
  private static void logTokens(ChatResponse response) {
    var usage = response.getMetadata().getUsage();
    log.info(
        "Assistant answered: model={} promptTokens={} completionTokens={}",
        response.getMetadata().getModel(),
        usage.getPromptTokens(),
        usage.getCompletionTokens());
  }

  public ChatReply chat(Long userId, String clientAddress, ChatRequest request) {
    // A bare greeting or thanks needs no model: it costs no tokens and works when providers are
    // down.
    var shortTalk = ShortTalk.replyTo(request.messages());
    if (shortTalk.isPresent()) {
      return new ChatReply(shortTalk.get(), List.of());
    }
    limiter.acquire(userId, clientAddress);
    List<Message> conversation =
        request.messages().stream().map(AssistantService::toModelMessage).toList();
    String rules =
        RULES + (userId == null ? GUEST_RULE : "") + "- Today is " + LocalDate.now(zone) + ".\n";
    // One shelf per attempt: slots found by a provider that failed must not reach the next one.
    return models.call(client -> answer(client, rules, conversation, userId));
  }

  private ChatReply answer(
      ChatClient client, String rules, List<Message> conversation, Long userId) {
    var shelf = new SlotShelf();
    ChatResponse response =
        client
            .prompt()
            .system(rules)
            .messages(conversation)
            .tools(tools)
            .toolContext(SlotTool.context(userId, shelf))
            .call()
            .chatResponse();
    logTokens(response);
    String reply = response.getResult().getOutput().getText();
    if (reply == null || reply.isBlank()) {
      throw new IllegalStateException("The model returned no text");
    }
    return new ChatReply(reply, shelf.shown());
  }
}
