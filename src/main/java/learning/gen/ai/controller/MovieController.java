package learning.gen.ai.controller;

import learning.gen.ai.model.ChatRequest;
import learning.gen.ai.services.QdrantFilterService;
import learning.gen.ai.services.QdrantFilterService.MovieAskResponse;
import learning.gen.ai.services.QdrantFilterService.MovieSearchResult;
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
@RequestMapping("/api/movies")
public class MovieController {

    private final QdrantFilterService qdrantFilterService;

    public MovieController(QdrantFilterService qdrantFilterService) {
        this.qdrantFilterService = qdrantFilterService;
    }

    @PostMapping("/ingest")
    public String ingest() throws IOException, ExecutionException, InterruptedException {
        int count = qdrantFilterService.ingest();
        return "Uploaded " + count + " movies to Qdrant!";
    }

    @GetMapping("/search")
    public List<MovieSearchResult> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "3") int topK,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String country,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) Integer minYear,
            @RequestParam(required = false) Double minRating) {
        return qdrantFilterService.searchWithFilter(
                query, topK, genre, country, language, minYear, minRating);
    }

    @PostMapping("/ask")
    public MovieAskResponse ask(
            @RequestBody ChatRequest request,
            @RequestParam(defaultValue = "3") int topK,
            @RequestParam(required = false) String genre,
            @RequestParam(required = false) String country,
            @RequestParam(required = false) String language,
            @RequestParam(required = false) Integer minYear,
            @RequestParam(required = false) Double minRating) {
        return qdrantFilterService.askWithFilter(
                request.message(), topK, genre, country, language, minYear, minRating);
    }
}
