package learning.gen.ai.services;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.VectorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

@Service
public class QdrantRagService {

    public record SearchResult(Double score, String text) {
    }

    private final QdrantClient qdrantClient;
    private final VectorStore vectorStore;
    private final ChatClient chatClient;
    private final String collectionName;
    private final int embeddingSize;

    public QdrantRagService(
            QdrantClient qdrantClient,
            VectorStore vectorStore,
            ChatClient.Builder chatClientBuilder,
            @Value("${spring.ai.vectorstore.qdrant.collection-name:knowledge}") String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.dimensions:384}") int embeddingSize) {
        this.qdrantClient = qdrantClient;
        this.vectorStore = vectorStore;
        this.chatClient = chatClientBuilder.build();
        this.collectionName = collectionName;
        this.embeddingSize = embeddingSize;
    }

    /**
     * Parts 3–7: recreate collection, read knowledge.txt, embed locally, and upsert to Qdrant.
     */
    public int ingest() throws IOException, ExecutionException, InterruptedException {
        List<String> lines = loadDocumentsFromKnowledgeFile();
        if (lines.isEmpty()) {
            throw new IllegalStateException("knowledge.txt is empty!");
        }

        VectorParams vectorParams = VectorParams.newBuilder()
                .setSize(embeddingSize)
                .setDistance(Distance.Cosine)
                .build();
        if (Boolean.TRUE.equals(qdrantClient.collectionExistsAsync(collectionName).get())) {
            qdrantClient.deleteCollectionAsync(collectionName).get();
        }
        qdrantClient.createCollectionAsync(collectionName, vectorParams).get();

        List<Document> documents = lines.stream()
                .map(Document::new)
                .toList();
        vectorStore.add(documents);

        return documents.size();
    }

    /**
     * Parts 8–9: embed the query locally and perform cosine similarity search in Qdrant.
     */
    public List<SearchResult> search(String query, int topK) {
        SearchRequest request = SearchRequest.builder()
                .query(query)
                .topK(topK)
                .build();

        return vectorStore.similaritySearch(request).stream()
                .map(doc -> new SearchResult(doc.getScore(), doc.getText()))
                .toList();
    }

    /**
     * Parts 10–12: retrieve top-K context from Qdrant and ask the configured Groq LLM.
     */
    public String ask(String question, int topK) {
        List<SearchResult> results = search(question, topK);

        String context = results.stream()
                .map(SearchResult::text)
                .collect(Collectors.joining("\n"));

        String prompt = """
                Answer the question using only the information provided below.

                Context:
                %s

                Question:
                %s

                If the answer is not present in the context, say:
                "I don't know based on the provided information."
                """.formatted(context, question);

        return chatClient.prompt()
                .user(prompt)
                .call()
                .content();
    }

    private List<String> loadDocumentsFromKnowledgeFile() throws IOException {
        ClassPathResource resource = new ClassPathResource("knowledge.txt");
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .toList();
        }
    }
}
