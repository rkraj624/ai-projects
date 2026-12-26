package learning.gen.ai.controller;

import learning.gen.ai.model.ChatRequest;
import learning.gen.ai.model.TranscriptChunk;
import learning.gen.ai.services.TranscriptionService;
import learning.gen.ai.services.TranscriptionService.VideoAskResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

@RestController
@RequestMapping("/api/audio")
public class TranscriptionController {
    private final TranscriptionService service;

    public TranscriptionController(TranscriptionService service) {
        this.service = service;
    }

    @GetMapping("/config")
    public Map<String, String> config() {
        return Map.of(
                "videoId", service.getVideoId(),
                "activeSource", service.getActiveSource()
        );
    }

    @PostMapping("/transcribe")
    public String transcribe() throws IOException {
        return service.transcribeAudio();
    }

    @GetMapping
    public List<TranscriptChunk> doChunk(@RequestParam(required = false) String source) throws IOException {
        return service.doChunk(source);
    }

    @PostMapping("/ingest")
    public Map<String, Object> ingestTranscript(@RequestParam(required = false) String source)
            throws IOException, ExecutionException, InterruptedException {
        int count = service.embedAndIngest(source);
        return Map.of(
                "message", "Uploaded " + count + " chunks into Qdrant collection 'ai-revision'.",
                "chunks", count,
                "activeSource", service.getActiveSource()
        );
    }

    @PostMapping("/ask")
    public VideoAskResponse ask(
            @RequestBody ChatRequest request,
            @RequestParam(defaultValue = "4") int topK) {
        return service.ask(request.message(), topK);
    }
}
