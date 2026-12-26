package learning.gen.ai.services;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

@Service
public class CosineSimilarityService {
    private final EmbeddingModel embeddingModel;

    public CosineSimilarityService(EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    public double findCosineSimilarity(String text1, String text2){
        float[] embedText1 = embeddingModel.embed(text1);
        float[] embedText2 = embeddingModel.embed(text2);

        return getCosineSimilarity(embedText1, embedText2);

    }

    public double getCosineSimilarity(float[] a, float[] b) {

        double dotProduct = 0;
        double normA = 0;
        double normB = 0;

        for (int i = 0; i < a.length; i++) {

            dotProduct += a[i] * b[i];

            normA += a[i] * a[i];

            normB += b[i] * b[i];
        }

        if (normA == 0 || normB == 0) {
            return 0;
        }

        return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
