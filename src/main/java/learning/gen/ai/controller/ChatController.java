package learning.gen.ai.controller;

import learning.gen.ai.model.ChatRequest;
import learning.gen.ai.services.ChatService;
import learning.gen.ai.services.RagImplementation;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;
    private final RagImplementation ragImplementation;

    public ChatController(ChatService chatService, RagImplementation ragImplementation) {
        this.chatService = chatService;
        this.ragImplementation = ragImplementation;
    }

    @GetMapping
    public void getSize(){
        ragImplementation.getSizeOfEmbeddedList();
    }

    @PostMapping
    public String chat(@RequestBody ChatRequest request) {
        return chatService.chat(request.message());
    }
}
