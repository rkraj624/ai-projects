package learning.gen.ai.services;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ChatService {

    private static final Map<String, String> KNOWLEDGE_BASE = new LinkedHashMap<>();

    static {
        KNOWLEDGE_BASE.put("age", "The age of Ravi is 25 years");
        KNOWLEDGE_BASE.put("net worth", "The net worth of Ravi is 1000000");
        KNOWLEDGE_BASE.put("income", "The income of Ravi is 50000");
    }

    private final ChatClient chatClient;

    public ChatService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    private String retrieveContext(String prompt) {
        if (prompt == null || prompt.isBlank()) {
            return "no context found";
        }
        String lowerPrompt = prompt.toLowerCase(Locale.ROOT);
        String matched = KNOWLEDGE_BASE.entrySet().stream()
                .filter(entry -> lowerPrompt.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .collect(Collectors.joining("\n"));
        return matched.isEmpty() ? "no context found" : matched;
    }

    public String chat(String message) {
        String context = retrieveContext(message);

        String systemPrompt = """
                Answer in one line only. Answer only on the basis of this context. Don't hallucinate.
                context: %s
                """.formatted(context);

        return chatClient.prompt()
                .system(systemPrompt)
                .user(message)
                .call()
                .content();
    }

    public String askLLM(String userPrompt, String context){

        String systemPrompt = """
                Answer in one line only. Answer only on the basis of this context. Don't hallucinate.
                context: %s
                """.formatted(context);

        return chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .call()
                .content();
    }
}
