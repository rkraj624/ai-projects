package learning.gen.ai.services;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.Collections.PayloadSchemaType;
import learning.gen.ai.model.Movie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

@Service
public class QdrantFilterService {

    public record MovieSearchResult(Double score, String text, Map<String, Object> metadata) {
    }

    public record MovieAskResponse(String answer, int matchCount, List<MovieSearchResult> matches) {
    }

    private static final Logger log = LoggerFactory.getLogger(QdrantFilterService.class);
    private static final int BATCH_SIZE = 100;

    private final QdrantClient qdrantClient;
    private final VectorStore movieVectorStore;
    private final ChatClient chatClient;
    private final String collectionName = "movie-data";
    private final int embeddingSize;

    public QdrantFilterService(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            ChatClient.Builder chatClientBuilder,
            @Value("${spring.ai.vectorstore.qdrant.dimensions:384}") int embeddingSize) {
        this.qdrantClient = qdrantClient;
        this.chatClient = chatClientBuilder.build();
        this.embeddingSize = embeddingSize;
        this.movieVectorStore = QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .dimensions(embeddingSize)
                .initializeSchema(false)
                .build();
    }

    /**
     * Parts 3–7: create collection (if missing) with payload indexes, load data.json, embed locally, and upsert.
     */
    public int ingest() throws IOException, ExecutionException, InterruptedException {
        Collections.VectorParams vectorParams = Collections.VectorParams.newBuilder()
                .setSize(embeddingSize)
                .setDistance(Collections.Distance.Cosine)
                .build();
        if (!Boolean.TRUE.equals(qdrantClient.collectionExistsAsync(collectionName).get())) {
            qdrantClient.createCollectionAsync(collectionName, vectorParams).get();
        }

        // Create/ensure payload indexes for all 5 filterable fields (idempotent in Qdrant)
        createPayloadIndex("genre", PayloadSchemaType.Keyword);
        createPayloadIndex("country", PayloadSchemaType.Keyword);
        createPayloadIndex("language", PayloadSchemaType.Keyword);
        createPayloadIndex("year", PayloadSchemaType.Integer);
        createPayloadIndex("rating", PayloadSchemaType.Float);

        List<Movie> movies = readMovies();
        if (movies.isEmpty()) {
            throw new IllegalStateException("data.json must contain a non-empty JSON array.");
        }

        List<Document> documents = new ArrayList<>(movies.size());
        for (Movie movie : movies) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("title", movie.title());
            metadata.put("genre", normalize(movie.genre()));
            metadata.put("country", normalize(movie.country()));
            metadata.put("language", normalize(movie.language()));
            metadata.put("year", movie.year());
            metadata.put("rating", movie.rating());

            String id = UUID.nameUUIDFromBytes(movie.title().getBytes(StandardCharsets.UTF_8)).toString();
            documents.add(new Document(id, movie.title() + " — " + movie.description(), metadata));
        }

        for (int i = 0; i < documents.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, documents.size());
            movieVectorStore.add(documents.subList(i, end));
        }

        return documents.size();
    }

    /**
     * Part 8: unfiltered vector similarity search.
     */
    public List<MovieSearchResult> search(String query, int topK) {
        return searchWithFilter(query, topK, null, null, null, null, null);
    }

    /**
     * Parts 8–9: vector similarity search with optional Qdrant metadata filters.
     */
    public List<MovieSearchResult> searchWithFilter(
            String query,
            int topK,
            String genre,
            String country,
            String language,
            Integer minYear,
            Double minRating) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op filter = null;

        if (hasText(genre)) {
            filter = combineAnd(b, filter, b.eq("genre", normalize(genre)));
        }
        if (hasText(country)) {
            filter = combineAnd(b, filter, b.eq("country", normalize(country)));
        }
        if (hasText(language)) {
            filter = combineAnd(b, filter, b.eq("language", normalize(language)));
        }
        if (minYear != null) {
            filter = combineAnd(b, filter, b.gte("year", minYear));
        }
        if (minRating != null) {
            filter = combineAnd(b, filter, b.gte("rating", minRating));
        }

        SearchRequest.Builder requestBuilder = SearchRequest.builder()
                .query(query)
                .topK(topK)
                .similarityThresholdAll();
        if (filter != null) {
            requestBuilder.filterExpression(filter.build());
        }

        List<MovieSearchResult> results = movieVectorStore.similaritySearch(requestBuilder.build()).stream()
                .map(doc -> new MovieSearchResult(doc.getScore(), doc.getText(), doc.getMetadata()))
                .toList();

        log.info("Movie search query='{}' filters=[genre='{}', country='{}', language='{}', minYear={}, minRating={}] -> {} matches",
                query, genre, country, language, minYear, minRating, results.size());

        return results;
    }

    /**
     * Parts 10–12: unfiltered RAG pipeline (retrieve top-K movies and ask Groq LLM).
     */
    public String ask(String question, int topK) {
        return askWithFilter(question, topK, null, null, null, null, null).answer();
    }

    /**
     * Parts 10–12: filtered RAG pipeline (retrieve filtered movies and ask Groq LLM).
     */
    public MovieAskResponse askWithFilter(
            String question,
            int topK,
            String genre,
            String country,
            String language,
            Integer minYear,
            Double minRating) {
        List<MovieSearchResult> results = searchWithFilter(
                question, topK, genre, country, language, minYear, minRating);

        if (results.isEmpty()) {
            return new MovieAskResponse(
                    "No matching movies found in Qdrant collection '" + collectionName + "' for the given query/filters.",
                    0,
                    List.of());
        }

        String context = results.stream()
                .map(this::formatMovieContext)
                .collect(Collectors.joining("\n"));

        String answer = askLlm(question, context);
        return new MovieAskResponse(answer, results.size(), results);
    }

    private String askLlm(String question, String context) {
        String prompt = """
                Answer the question using only the movie information provided below.
                Format your answer clearly in plain readable English.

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

    private String formatMovieContext(MovieSearchResult result) {
        Map<String, Object> m = result.metadata();
        return "%s (genre=%s, country=%s, language=%s, year=%s, rating=%s)".formatted(
                result.text(),
                m.get("genre"),
                m.get("country"),
                m.get("language"),
                m.get("year"),
                m.get("rating"));
    }

    private void createPayloadIndex(String fieldName, PayloadSchemaType schemaType)
            throws ExecutionException, InterruptedException {
        qdrantClient.createPayloadIndexAsync(collectionName, fieldName, schemaType, null, true, null, null).get();
    }

    private FilterExpressionBuilder.Op combineAnd(
            FilterExpressionBuilder b,
            FilterExpressionBuilder.Op current,
            FilterExpressionBuilder.Op next) {
        return current == null ? next : b.and(current, next);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private List<Movie> readMovies() throws IOException {
        ObjectMapper objectMapper = new ObjectMapper();
        try (InputStream inputStream = new ClassPathResource("data.json").getInputStream()) {
            Movie[] movies = objectMapper.readValue(inputStream, Movie[].class);
            return movies == null ? List.of() : List.of(movies);
        }
    }
}
