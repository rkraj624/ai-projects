package learning.gen.ai.services;

import io.qdrant.client.QdrantClient;
import io.qdrant.client.grpc.Collections;
import learning.gen.ai.model.TranscriptChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

@Service
public class TranscriptionService {  

    public record VideoMatch(Double score, double startTime, double endTime, String timestampLabel, String text) {
    }

    public record VideoAskResponse(
            String answer,
            String videoId,
            Double startTime,
            Double endTime,
            String timestampLabel,
            String activeSource,
            int matchCount,
            List<VideoMatch> matches) {
    }

    private static final Logger log = LoggerFactory.getLogger(TranscriptionService.class);
    private static final Set<String> ALLOWED_SOURCES = Set.of("transcription.json", "hinglish_transcription.json");

    private final String apiKey;
    private final String apiUrl;
    private final RestClient restClient;
    private final QdrantClient qdrantClient;
    private final VectorStore dataVectorStore;
    private final ChatClient chatClient;
    private final String collectionName = "ai-revision";
    private final int embeddingSize;
    private final String videoId;
    private final String defaultTranscriptFile;
    private final AudioTranscriptChunkingService audioTranscriptChunkingService;
    private volatile String activeSource;

    public TranscriptionService(
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${groq.api.url}") String apiUrl,
            RestClient.Builder restClient,
            QdrantClient qdrantClient,
            ChatClient.Builder chatClient,
            EmbeddingModel embeddingModel,
            @Value("${spring.ai.vectorstore.qdrant.dimensions:384}") int embeddingSize,
            @Value("${video.youtube.id:sPounA3bkJk}") String videoId,
            @Value("${video.transcript.file:transcription.json}") String defaultTranscriptFile,
            AudioTranscriptChunkingService audioTranscriptChunkingService) {
        this.apiKey = apiKey;
        this.apiUrl = apiUrl;
        this.restClient = restClient.build();
        this.qdrantClient = qdrantClient;
        this.dataVectorStore = QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .dimensions(embeddingSize)
                .initializeSchema(false)
                .build();
        this.chatClient = chatClient.build();
        this.embeddingSize = embeddingSize;
        this.videoId = videoId;
        this.defaultTranscriptFile = defaultTranscriptFile;
        this.activeSource = defaultTranscriptFile;
        this.audioTranscriptChunkingService = audioTranscriptChunkingService;
    }

    public String getVideoId() {
        return videoId;
    }

    public String getActiveSource() {
        return activeSource;
    }

    public String transcribeAudio() throws IOException {
        // 1. Read audio file
        File audioFile = new File("/Users/rkraj/Desktop/gen/audio1.mp3");
        Resource audioResource = new FileSystemResource(audioFile);

        // 2. Prepare multipart request
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("language", "hi");
        body.add("prompt",
                "Transcribe Hindi speech using Roman English script (Hinglish), " +
                        "not Devanagari. Keep English technical terms in English. " +
                        "Example: 'Aaj hum Java ke baare mein samjhenge.'");
        body.add("file", audioResource);
        body.add("model", "whisper-large-v3");
        body.add("response_format", "verbose_json");
        body.add("timestamp_granularities[]", "segment");

        // 3. Call Groq API
        String response = restClient.post()
                .uri(apiUrl)
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body)
                .retrieve()
                .body(String.class);

        // 4. Save response as JSON
        Path outputPath = Paths.get("src/main/resources/hinglish_transcription.json");
        Files.createDirectories(outputPath.getParent());
        Files.writeString(outputPath, response, StandardCharsets.UTF_8);

        return response;
    }

    public List<TranscriptChunk> doChunk() throws IOException {
        return doChunk(defaultTranscriptFile);
    }

    public List<TranscriptChunk> doChunk(String sourceFile) throws IOException {
        String resolvedSource = resolveSourceFile(sourceFile);
        return audioTranscriptChunkingService.doChunk(videoId, resolvedSource);
    }

    public int embedAndIngest() throws IOException, ExecutionException, InterruptedException {
        return embedAndIngest(defaultTranscriptFile);
    }

    public int embedAndIngest(String sourceFile) throws IOException, ExecutionException, InterruptedException {
        String resolvedSource = resolveSourceFile(sourceFile);

        Collections.VectorParams vectorParams = Collections.VectorParams.newBuilder()
                .setSize(embeddingSize)
                .setDistance(Collections.Distance.Cosine)
                .build();

        // Replace collection contents so Devanagari and Hinglish chunks never get mixed
        if (Boolean.TRUE.equals(qdrantClient.collectionExistsAsync(collectionName).get())) {
            qdrantClient.deleteCollectionAsync(collectionName).get();
        }
        qdrantClient.createCollectionAsync(collectionName, vectorParams).get();

        List<TranscriptChunk> transcriptChunks = audioTranscriptChunkingService.doChunk(videoId, resolvedSource);
        List<Document> documents = transcriptChunks.stream()
                .map(chunk -> {
                    String deterministicKey = chunk.getVideoId() + ":" + chunk.getStartTime() + ":" + resolvedSource;
                    String id = UUID.nameUUIDFromBytes(deterministicKey.getBytes(StandardCharsets.UTF_8)).toString();
                    return Document.builder()
                            .id(id)
                            .text(chunk.getTranscript())
                            .metadata(Map.of(
                                    "videoId", chunk.getVideoId(),
                                    "startTime", chunk.getStartTime(),
                                    "endTime", chunk.getEndTime(),
                                    "source", resolvedSource
                            ))
                            .build();
                })
                .toList();

        dataVectorStore.add(documents);
        this.activeSource = resolvedSource;

        log.info("Ingested {} chunks from '{}' into Qdrant collection '{}'",
                documents.size(), resolvedSource, collectionName);
        return documents.size();
    }

    public VideoAskResponse ask(String question, int topK) {
        SearchRequest request = SearchRequest.builder()
                .query(question)
                .topK(topK)
                .similarityThresholdAll()
                .build();

        List<VideoMatch> matches = dataVectorStore.similaritySearch(request).stream()
                .map(doc -> {
                    double start = toDouble(doc.getMetadata().get("startTime"));
                    double end = toDouble(doc.getMetadata().get("endTime"));
                    return new VideoMatch(doc.getScore(), start, end, formatTimestamp(start), doc.getText());
                })
                .toList();

        log.info("Video RAG query='{}' source='{}' -> {} matches", question, activeSource, matches.size());

        if (matches.isEmpty()) {
            return new VideoAskResponse(
                    "No transcript chunks found in Qdrant collection '" + collectionName
                            + "'. Click 'Ingest Transcript' (or call POST /api/audio/ingest) first.",
                    videoId,
                    null,
                    null,
                    null,
                    activeSource,
                    0,
                    List.of());
        }

        String context = matches.stream()
                .map(m -> "[%s - %s] %s".formatted(formatTimestamp(m.startTime()), formatTimestamp(m.endTime()), m.text()))
                .collect(Collectors.joining("\n\n"));

        String prompt = """
                You are a helpful lecture assistant answering questions about a Hindi/Hinglish AI revision YouTube video.
                Answer the question using ONLY the transcript excerpts below.
                Mention the most relevant timestamp (MM:SS) in your explanation and keep the answer clear and concise in plain English.

                Transcript excerpts:
                %s

                Question:
                %s

                If the answer is not present in the excerpts, say:
                "I couldn't find this topic in the provided transcript."
                """.formatted(context, question);

        String answer = chatClient.prompt()
                .user(prompt)
                .call()
                .content();

        VideoMatch topMatch = matches.getFirst();
        return new VideoAskResponse(
                answer,
                videoId,
                topMatch.startTime(),
                topMatch.endTime(),
                topMatch.timestampLabel(),
                activeSource,
                matches.size(),
                matches);
    }

    private String resolveSourceFile(String sourceFile) {
        if (sourceFile == null || sourceFile.isBlank()) {
            return defaultTranscriptFile;
        }
        String trimmed = sourceFile.trim();
        if (!ALLOWED_SOURCES.contains(trimmed)) {
            throw new IllegalArgumentException(
                    "Unsupported transcript file '" + trimmed + "'. Allowed: " + ALLOWED_SOURCES);
        }
        return trimmed;
    }

    private double toDouble(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        if (value instanceof String s) {
            return Double.parseDouble(s);
        }
        return 0.0;
    }

    private String formatTimestamp(double seconds) {
        int totalSeconds = Math.max(0, (int) Math.floor(seconds));
        int mins = totalSeconds / 60;
        int secs = totalSeconds % 60;
        return "%02d:%02d".formatted(mins, secs);
    }
}