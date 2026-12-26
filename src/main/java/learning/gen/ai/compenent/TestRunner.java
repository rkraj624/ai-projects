package learning.gen.ai.compenent;

import learning.gen.ai.services.ChatService;
import learning.gen.ai.services.CosineSimilarityService;
import learning.gen.ai.services.RagImplementation;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

public class TestRunner  {
    private final CosineSimilarityService cosineSimilarityService;
    private final RagImplementation ragImplementation;
    private final ChatService chatService;

    public TestRunner(CosineSimilarityService cosineSimilarityService, RagImplementation ragImplementation, ChatService chatService) {
        this.cosineSimilarityService = cosineSimilarityService;
        this.ragImplementation = ragImplementation;
        this.chatService = chatService;
    }

    public void run(String... args) throws Exception {
        String userPrompt = "How many paid vacation I will get";

        String context = ragImplementation.ragProcessing(userPrompt);

        String answer = chatService.askLLM(userPrompt, context);
        System.out.println(answer);
    }


//    @Override
//    public void run(String... args) throws Exception {
//        String text1 = "Cricket is a funny game";
//        String text2 = "Ram is a great player";
//
//        double similarity =
//                cosineSimilarityService.findCosineSimilarity(text1, text2);
//
//        System.out.println("Cosine similarity: " + similarity);
//    }


}
