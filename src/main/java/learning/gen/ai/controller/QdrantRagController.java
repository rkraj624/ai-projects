package learning.gen.ai.controller;

import learning.gen.ai.model.ChatRequest;
import learning.gen.ai.services.QdrantRagService;
import learning.gen.ai.services.QdrantRagService.SearchResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;

@RestController
@RequestMapping("/api/rag")
public class QdrantRagController {

    private final QdrantRagService qdrantRagService;

    public QdrantRagController(QdrantRagService qdrantRagService) {
        this.qdrantRagService = qdrantRagService;
    }

    @PostMapping("/ingest")
    public String ingest() throws IOException, ExecutionException, InterruptedException {
        int count = qdrantRagService.ingest();
        return "Uploaded " + count + " documents to Qdrant!";
    }

    @GetMapping("/search")
    public List<SearchResult> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "3") int topK) {
        return qdrantRagService.search(query, topK);
    }

    @PostMapping("/ask")
    public String ask(
            @RequestBody ChatRequest request,
            @RequestParam(defaultValue = "3") int topK) {
        return qdrantRagService.ask(request.message(), topK);
    }
}
