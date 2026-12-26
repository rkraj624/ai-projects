package learning.gen.ai.services;

import learning.gen.ai.model.TranscriptChunk;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@Service
public class AudioTranscriptChunkingService {

    private static final double CHUNK_DURATION_SECONDS = 75.0;

    public List<TranscriptChunk> doChunk() throws IOException {
        return doChunk(null, "transcription.json");
    }

    public List<TranscriptChunk> doChunk(String videoId) throws IOException {
        return doChunk(videoId, "transcription.json");
    }

    public List<TranscriptChunk> doChunk(String videoId, String resourceFile) throws IOException {
        JsonNode root = readTranscription(resourceFile);
        String resolvedVideoId = (videoId != null && !videoId.isBlank())
                ? videoId
                : (root.has("x_groq") && root.get("x_groq").has("id")
                        ? root.get("x_groq").get("id").asString()
                        : "unknown");
        return chunkSegments(root.get("segments"), resolvedVideoId);
    }

    private List<TranscriptChunk> chunkSegments(JsonNode segments, String videoId) {
        if (segments == null || !segments.isArray() || segments.isEmpty()) {
            return List.of();
        }

        List<TranscriptChunk> chunks = new ArrayList<>();
        double chunkStart = -1;
        double chunkEnd = 0;
        StringBuilder textBuilder = new StringBuilder();

        for (JsonNode segment : segments) {
            if (!segment.has("start") ||
                    !segment.has("end") ||
                    !segment.has("text")) {
                continue;
            }

            double segStart = segment.get("start").asDouble();
            double segEnd = segment.get("end").asDouble();
            if (segStart < 0 || segEnd <= segStart) {
                continue;
            }
            String segText = segment.get("text").asString("").trim();

            if (segText.isEmpty()) {
                continue;
            }

            if (chunkStart < 0) {
                chunkStart = segStart;
                chunkEnd = segEnd;
                textBuilder.append(segText);
            } else if (segEnd - chunkStart > CHUNK_DURATION_SECONDS) {
                chunks.add(new TranscriptChunk(videoId, chunkStart, chunkEnd, textBuilder.toString()));

                chunkStart = segStart;
                chunkEnd = segEnd;
                textBuilder.setLength(0);
                textBuilder.append(segText);
            } else {
                chunkEnd = segEnd;
                textBuilder.append(' ').append(segText);
            }
        }

        if (chunkStart >= 0 && !textBuilder.isEmpty()) {
            chunks.add(new TranscriptChunk(videoId, chunkStart, chunkEnd, textBuilder.toString()));
        }

        return chunks;
    }

    private JsonNode readTranscription(String resourceFile) throws IOException {
        ObjectMapper objectMapper = new ObjectMapper();
        try (InputStream inputStream = new ClassPathResource(resourceFile).getInputStream()) {
            return objectMapper.readTree(inputStream);
        }
    }
}
