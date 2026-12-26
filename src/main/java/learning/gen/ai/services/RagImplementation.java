package learning.gen.ai.services;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class RagImplementation {
    /*
    *
    * */

    private final List<String> documentList = List.of("Employees receive 24 days of paid leave per year.",
            "Employees work from the office on Tuesday, Wednesday and Thursday.",
            "Monday and Friday are optional work-from-home days.",
            "Employees receive Rs 3000 per month for gym reimbursement.",
            "Employees can claim Rs 2000 per month for home internet.",
            "Employees have a 90 day notice period.");



    private final EmbeddingModel embeddingModel;
    private final CosineSimilarityService cosineSimilarityService;

    public RagImplementation(EmbeddingModel embeddingModel, CosineSimilarityService cosineSimilarityService) {
        this.embeddingModel = embeddingModel;
        this.cosineSimilarityService = cosineSimilarityService;
    }


    public String ragProcessing(String userPrompt) {

        float[] userPromptEmbed = embeddingModel.embed(userPrompt);

        double highestScore = -1;
        String bestDocument = "";

        for (String doc : documentList) {
            float[] docEmbedding = embeddingModel.embed(doc);

            double score = cosineSimilarityService
                    .getCosineSimilarity(userPromptEmbed, docEmbedding);

            if (score > highestScore) {
                highestScore = score;
                bestDocument = doc;
            }
        }
        System.out.println("Similarity Score: " + highestScore + " doc: "+ bestDocument);
        return bestDocument;
    }

    public void getSizeOfEmbeddedList() {
        List<float[]> embed = embeddingModel.embed(documentList);

        long totalBytes = embed.stream()
                .mapToLong(arr -> (long) arr.length * Float.BYTES)
                .sum();

        double totalKB = totalBytes / 1024.0;
        double totalMB = totalKB / 1024.0;

        System.out.println("Storage: " + totalMB + " MB");
    }


}
